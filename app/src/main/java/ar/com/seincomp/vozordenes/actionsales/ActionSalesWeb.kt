package ar.com.seincomp.vozordenes.actionsales

import ar.com.seincomp.vozordenes.voz.Horarios
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Action Sales por el mismo camino que la web (app.actionsales.com.ar):
 * login con mail y clave en auth.actionsales.com.ar, que deja la cookie AccessToken (JWT, ~24 h),
 * y con ese token la API interna api.actionsales.com.ar/api/v2 (la pública no permite crear O/S).
 * Si el token vence, vuelve a iniciar sesión con las credenciales guardadas.
 */
class ActionSalesWeb(
    private val credenciales: () -> Pair<String, String>?,
    private val urlAuth: String = "https://auth.actionsales.com.ar/?app=crm",
    private val urlApi: String = "https://api.actionsales.com.ar/api/v2",
) : ActionSalesClient {

    private class Frasco : CookieJar {
        val cookies = mutableListOf<Cookie>()
        @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) { this.cookies.removeAll { it.name == c.name && it.domain == c.domain }; this.cookies.add(c) }
        }
        @Synchronized override fun loadForRequest(url: HttpUrl) = cookies.filter { it.matches(url) }
    }

    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private var token: String? = null
    private var idUsuario: String = ""
    private var vence: Long = 0
    private var areaUsuario: Area? = null
    private var tareaArea: Pair<Int, String?>? = null

    override suspend fun login(usuario: String, clave: String) = withContext(Dispatchers.IO) {
        val frasco = Frasco()
        val cliente = http.newBuilder().cookieJar(frasco).followRedirects(true).followSslRedirects(true).build()
        val pagina = cliente.newCall(Request.Builder().url(urlAuth).build()).execute().use { it.body!!.string() }
        val antiforgery = Regex("name=\"__RequestVerificationToken\"[^>]*value=\"([^\"]+)\"").find(pagina)?.groupValues?.get(1)
            ?: Regex("value=\"([^\"]+)\"[^>]*name=\"__RequestVerificationToken\"").find(pagina)?.groupValues?.get(1)
            ?: throw ErrorActionSales("No encontré el formulario de login de Action Sales")
        val form = FormBody.Builder().add("Mail", usuario).add("Clave", clave).add("__RequestVerificationToken", antiforgery).build()
        var (url, html) = cliente.newCall(Request.Builder().url(urlAuth).post(form).build()).execute()
            .use { it.request.url to it.body?.string().orEmpty() }
        val buscarToken = { frasco.cookies.firstOrNull { it.name == "AccessToken" && it.value.isNotBlank() }?.value?.let { java.net.URLDecoder.decode(it, "UTF-8") } }
        // Después del login, Action Sales pasa por páginas "de paso" (/Entrar) que el navegador sigue con
        // JavaScript o con un formulario que se envía solo; se siguen hasta 5.
        repeat(5) {
            if (buscarToken() != null) return@repeat
            val sig = siguientePaso(html, url) ?: return@repeat
            val req = Request.Builder().url(sig.first).apply { sig.second?.let { post(it) } }.build()
            cliente.newCall(req).execute().use { url = it.request.url; html = it.body?.string().orEmpty() }
        }
        val jwt = buscarToken() ?: run {
            val error = Regex("class=\"[^\"]*(?:error|validation|alert)[^\"]*\"[^>]*>([^<]{3,200})<", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            throw ErrorActionSales(error?.let { entidades(it.trim()) } ?: "Usuario o contraseña incorrectos")
        }
        val claims = JSONObject(String(Base64.getUrlDecoder().decode(jwt.split(".")[1].padEnd((jwt.split(".")[1].length + 3) / 4 * 4, '='))))
        token = jwt
        idUsuario = claims.optString("IdCRMEmpresa")
        areaUsuario = null; tareaArea = null
        vence = claims.optLong("exp") * 1000
    }

    private fun entidades(t: String) = t
        .replace(Regex("&#x([0-9a-fA-F]+);")) { String(Character.toChars(it.groupValues[1].toInt(16))) }
        .replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** A dónde navega una página de paso: formulario autoenviado, location.href/replace/assign o meta refresh. */
    private fun siguientePaso(html: String, base: HttpUrl): Pair<HttpUrl, FormBody?>? {
        val dec = { u: String -> base.resolve(entidades(u).replace("\\/", "/")) }
        Regex("<form[^>]*action=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</form>", RegexOption.IGNORE_CASE).find(html)
            ?.takeIf { html.contains("submit()") }?.let { f ->
                val datos = FormBody.Builder()
                Regex("<input[^>]*>", RegexOption.IGNORE_CASE).findAll(f.groupValues[2]).forEach { i ->
                    val n = Regex("name=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(i.value)?.groupValues?.get(1)
                    val v = Regex("value=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(i.value)?.groupValues?.get(1).orEmpty()
                    if (n != null) datos.add(entidades(n), entidades(v))
                }
                return dec(f.groupValues[1])?.let { it to datos.build() }
            }
        Regex("location(?:\\.href)?\\s*=\\s*[\"'`]([^\"'`]+)[\"'`]|location\\.(?:replace|assign)\\(\\s*[\"'`]([^\"'`]+)[\"'`]").find(html)?.let { m ->
            return dec(m.groupValues[1].ifEmpty { m.groupValues[2] })?.let { it to null }
        }
        Regex("http-equiv=[\"']refresh[\"'][^>]*url=([^\"'>]+)", RegexOption.IGNORE_CASE).find(html)?.let { m ->
            return dec(m.groupValues[1])?.let { it to null }
        }
        return null
    }

    private suspend fun asegurarSesion() {
        if (token != null && System.currentTimeMillis() < vence - 60_000) return
        val (u, c) = credenciales() ?: throw ErrorActionSales("No hay usuario guardado")
        login(u, c)
    }

    private suspend fun api(ruta: String, cuerpo: JSONObject? = null, reintentar: Boolean = true): String = withContext(Dispatchers.IO) {
        asegurarSesion()
        val req = Request.Builder().url(urlApi + ruta).header("Authorization", "Bearer $token").apply {
            if (cuerpo != null) post(cuerpo.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        }.build()
        http.newCall(req).execute().use { r ->
            val texto = r.body?.string().orEmpty()
            if (r.code == 401 && reintentar) { token = null; return@withContext api(ruta, cuerpo, false) }
            if (!r.isSuccessful) throw ErrorActionSales("Action Sales respondió ${r.code}")
            texto
        }
    }

    override suspend fun buscarClientes(texto: String): List<Cliente> {
        val url = "$urlApi/Clientes/Buscador".toHttpUrl().newBuilder()
            .addQueryParameter("prefixText", texto).addQueryParameter("resultadosCliente", "2000")
            .addQueryParameter("ClientesPropios", "False").addQueryParameter("Vendedor", "-1")
            .addQueryParameter("Sincronizado", "false").addQueryParameter("incluyeClientesPotenciales", "true")
            .addQueryParameter("GeneraPresupuestoInhabilitado", "false").build()
        val lista = JSONArray(api(url.toString().removePrefix(urlApi)))
        val palabras = Horarios.normalizar(texto).split(" ").filter { it.isNotBlank() }
        val q = Horarios.normalizar(texto)
        return (0 until lista.length()).map { lista.getJSONObject(it) }
            .map { Cliente(it.optLong("ID"), it.optString("CodigoCliente").trim(), it.optString("NombreCliente").trim()) }
            .filter { c -> palabras.all { Horarios.normalizar(c.nombre).contains(it) } }
            .distinctBy { it.id }
            .sortedWith(compareBy({ !Horarios.normalizar(it.nombre).startsWith(q) }, { it.nombre.length }))
    }

    override suspend fun contactos(cliente: Cliente): List<Contacto> {
        val lista = JSONArray(api("/Contactos?IdCliente=${cliente.id}&IdSucursal=-1"))
        return (0 until lista.length()).map { lista.getJSONObject(it) }
            .map { Contacto(it.optLong("ID"), it.optString("NombreCompleto").ifBlank { "${it.optString("Nombre")} ${it.optString("Apellido")}" }.trim()) }
            .filter { it.nombre.isNotBlank() }
    }

    override suspend fun buscarArticulos(texto: String): List<Articulo> {
        val url = "$urlApi/Articulos/GetBuscadorTodos".toHttpUrl().newBuilder()
            .addQueryParameter("prefixText", texto).addQueryParameter("pantalla", "MaterialesDesdeOrdenes")
            .addQueryParameter("filtraBases", "false").addQueryParameter("cantidadResultados", "30").build()
        val lista = JSONArray(api(url.toString().removePrefix(urlApi)))
        return (0 until lista.length()).map { lista.getJSONObject(it) }
            .filter { it.optInt("Habilitado", 1) != 0 }
            .map { Articulo(it.optString("CodigoArticulo").trim(), it.optString("Descripcion").ifBlank { it.optString("Articulo") }.trim()) }
            .distinctBy { it.codigo }
    }

    override suspend fun area(): Area {
        areaUsuario?.let { return it }
        asegurarSesion()
        val usuarios = JSONArray(api("/Usuarios"))
        val idArea = (0 until usuarios.length()).map { usuarios.getJSONObject(it) }
            .firstOrNull { it.optString("ID") == idUsuario }?.optInt("IdArea")
            ?: throw ErrorActionSales("No encontré tu usuario en Action Sales para saber tu área")
        val areas = JSONArray(api("/Areas"))
        val a = (0 until areas.length()).map { areas.getJSONObject(it) }.firstOrNull { it.optInt("Id") == idArea }
        return Area(idArea, a?.optString("Nombre") ?: "área $idArea", a?.optBoolean("UsaMateriales") ?: false).also { areaUsuario = it }
    }

    /** "Soporte IT" si el área la tiene (Técnica), si no "Consultoría", si no ninguna (-1). */
    private suspend fun tarea(idArea: Int): Pair<Int, String?> {
        tareaArea?.let { return it }
        val lista = JSONArray(api("/TiposTareaOS?idArea=$idArea"))
        val tareas = (0 until lista.length()).map { lista.getJSONObject(it) }
        val preferidas = listOf<(String) -> Boolean>({ it.contains("soporte it") }, { it == "consultoria" }, { it.contains("consultor") })
        val t = preferidas.firstNotNullOfOrNull { cond -> tareas.firstOrNull { cond(Horarios.normalizar(it.optString("Nombre")).trim()) } }
        return (if (t != null) t.optInt("ID") to t.optString("Nombre") else -1 to null).also { tareaArea = it }
    }

    override suspend fun crearOrdenServicio(orden: OrdenServicio): String {
        val area = area()
        val (idTarea, nombreTarea) = tarea(area.id)
        val hoy = LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires")).toString()
        val hh = { t: java.time.LocalTime -> "%02d:%02d".format(t.hour, t.minute) }
        val detalle = JSONObject().put("ID", 0).put("Index", 0).put("IdOrden", 0).put("Renglon", 1)
            .put("HoraInicio", hh(orden.inicio)).put("HoraFin", hh(orden.fin)).put("IdProyecto", -1)
            .put("IdTarea", idTarea).put("Tarea", nombreTarea ?: JSONObject.NULL).put("Descripcion", orden.motivo).put("SinCargo", false)
        val os = JSONObject()
            .put("ID", 0).put("Fecha", orden.fecha.toString()).put("IdCliente", orden.cliente.id).put("IdUsuario", idUsuario)
            .put("IdArea", area.id.toString()).put("FechaGrabado", hoy).put("IdSucursal", -1)
            .put("IdContacto", orden.contacto?.id ?: -1).put("IdTipo", "2").put("IdModo", orden.modo.idActionSales.toString())
            .put("IdProyecto", -1).put("IdTicketGenerado", -1).put("Hilo", 0).put("Contador", 0)
            .put("Motivo", orden.motivo).put("Paquete", false).put("Cerrada", true).put("Pendiente", "NO")
            .put("CampoAdicional", JSONArray(listOf("-1", "0", "0", "", "", "", "", "", "", "")))
            .put("LstDetallesHoras", JSONArray().put(detalle))
            .put("LstDetallesMateriales", JSONArray(orden.materiales.mapIndexed { i, m ->
                JSONObject().put("ID", 0).put("Index", i).put("IdOrden", 0).put("CodigoArticulo", m.articulo.codigo)
                    .put("Descripcion", m.articulo.descripcion).put("Cantidad", m.cantidad)
            })).put("LstDetallesTickets", JSONArray())
            .put("Ticket", JSONObject.NULL).put("OrdenSerie", JSONArray()).put("Adjuntos", JSONArray())
        val r = JSONObject(api("/OS/GuardarOSCRM", os))
        if (!r.optBoolean("valido")) throw ErrorActionSales(r.optString("mensaje", "Action Sales no guardó la orden"))
        val id = r.optLong("IdOrden")
        return runCatching { JSONObject(api("/OS/$id")).optLong("Numero").takeIf { it > 0 }?.toString() }.getOrNull() ?: id.toString()
    }

}
