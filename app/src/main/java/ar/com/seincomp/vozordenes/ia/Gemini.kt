package ar.com.seincomp.vozordenes.ia

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Interpreta con Gemini (Google AI Studio, tiene nivel gratuito). La clave se carga en la app. */
class Gemini(
    val clave: String,
    private val modeloPreferido: String = "gemini-flash-latest",
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(),
    private val base: String = "https://generativelanguage.googleapis.com/v1beta",
) : Interprete {

    /** Modelo que se está usando (se elige solo con la lista de modelos de la clave). */
    @Volatile var modelo: String? = null
        private set
    @Volatile private var conEsquema = true
    @Volatile private var pensarPoco = true   // que no "piense" de más: responde mucho más rápido

    @Volatile private var candidatos: List<String>? = null

    override suspend fun interpretar(pregunta: String, opciones: List<String>, dicho: String): Interpretacion =
        withContext(Dispatchers.IO) {
            val lista = candidatos ?: listarModelos().also { candidatos = it }
            // primero el que anduvo la última vez, después los demás
            val orden = (listOfNotNull(modelo) + lista).distinct().take(4)
            var ultimo: Exception? = null
            for (m in orden) {
                try {
                    return@withContext pedirAjustando(m, pregunta, opciones, dicho).also { modelo = m }
                } catch (e: ErrorGemini) {
                    ultimo = e
                    // saturado, límite, error del servidor o modelo inexistente: probar el siguiente modelo
                    if (e.codigo !in listOf(404, 429, 500, 503, 504)) throw e
                } catch (e: java.io.IOException) {
                    ultimo = e   // timeout o corte: probar el siguiente modelo
                }
            }
            throw ultimo ?: ErrorGemini(0, "no hay modelos disponibles")
        }

    /** Si el modelo rechaza el pedido (400), reintenta sin "pensar poco" y después sin esquema. */
    private fun pedirAjustando(m: String, pregunta: String, opciones: List<String>, dicho: String): Interpretacion {
        while (true) {
            try {
                return pedir(m, pregunta, opciones, dicho)
            } catch (e: ErrorGemini) {
                when {
                    e.codigo == 400 && pensarPoco -> pensarPoco = false
                    e.codigo == 400 && conEsquema -> conEsquema = false
                    else -> throw e
                }
            }
        }
    }

    class ErrorGemini(val codigo: Int, mensaje: String) : Exception(mensaje)

    private fun leerError(codigo: Int, txt: String): ErrorGemini {
        val msj = runCatching { JSONObject(txt).getJSONObject("error").getString("message") }.getOrNull() ?: txt.take(300)
        val claro = when (codigo) {
            400 -> if (msj.contains("API key", true)) "la clave no es válida" else msj
            403 -> "la clave no tiene permiso ($msj)"
            429 -> "se pasó el límite gratis por ahora, probá en un rato ($msj)"
            503 -> "los modelos de Google están saturados en este momento, probá en un rato"
            else -> msj
        }
        return ErrorGemini(codigo, "error $codigo: $claro")
    }

    /** Pide la lista de modelos de la clave y los ordena: Flash más nuevo primero, después Flash-Lite y el resto. */
    private fun listarModelos(): List<String> {
        val req = Request.Builder().url("$base/models?pageSize=1000").header("x-goog-api-key", clave).build()
        val nombres = http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw leerError(r.code, txt)
            val a = JSONObject(txt).optJSONArray("models") ?: JSONArray()
            (0 until a.length()).map { a.getJSONObject(it) }
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { g -> (0 until g.length()).any { g.getString(it) == "generateContent" } } == true }
                .map { it.getString("name").removePrefix("models/") }
        }.filter { it.startsWith("gemini") && it.contains("flash") && !Regex("tts|image|audio|live|embedding|learnlm|robotics|computer").containsMatchIn(it) }
        fun version(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        fun grupo(n: String) = when {
            n == modeloPreferido -> 0
            Regex("preview|exp").containsMatchIn(n) -> 3
            n.contains("lite") -> 2
            else -> 1
        }
        val orden = nombres.sortedWith(compareBy<String> { grupo(it) }.thenByDescending { version(it) })
        if (orden.isEmpty()) throw ErrorGemini(404, "tu clave no tiene ningún modelo Gemini Flash disponible")
        return orden
    }

    private fun pedir(modelo: String, pregunta: String, opciones: List<String>, dicho: String): Interpretacion {
            val config = JSONObject().put("temperature", 0).put("responseMimeType", "application/json")
            if (conEsquema) config.put("responseSchema", esquema())
            if (pensarPoco) config.put("thinkingConfig",
                if (Regex("gemini-2\\.").containsMatchIn(modelo)) JSONObject().put("thinkingBudget", 0)   // Gemini 2.x
                else JSONObject().put("thinkingLevel", "minimal"))                                          // Gemini 3.x
            val cuerpo = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Instrucciones.sistema))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", Instrucciones.mensaje(pregunta, opciones, dicho))))))
                .put("generationConfig", config)
            val req = Request.Builder()
                .url("$base/models/$modelo:generateContent")
                .header("x-goog-api-key", clave)
                .post(cuerpo.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw leerError(r.code, txt)
                val texto = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .let { p -> (0 until p.length()).joinToString("") { p.getJSONObject(it).optString("text") } }
                return Instrucciones.leer(texto)
            }
    }

    private fun esquema(): JSONObject {
        fun t(tipo: String) = JSONObject().put("type", tipo)
        val props = JSONObject()
        listOf("cancelar", "volver", "ordenServicio", "manana", "llevaMateriales", "confirma").forEach { props.put(it, t("BOOLEAN")) }
        props.put("opcion", t("INTEGER"))
        listOf("cliente", "contacto", "motivo", "horaInicio", "horaFin", "respuesta").forEach { props.put(it, t("STRING")) }
        props.put("modo", t("STRING").put("enum", JSONArray(listOf("remoto", "presencial"))))
        props.put("corregir", t("STRING").put("enum", JSONArray(listOf("cliente", "contacto", "motivo", "modo", "horario", "materiales"))))
        props.put("materiales", t("ARRAY").put("items", t("OBJECT")
            .put("properties", JSONObject().put("articulo", t("STRING")).put("cantidad", t("NUMBER")))
            .put("required", JSONArray(listOf("articulo")))))
        return t("OBJECT").put("properties", props)
    }
}
