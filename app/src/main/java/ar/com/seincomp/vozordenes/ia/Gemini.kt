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

    override suspend fun interpretar(pregunta: String, opciones: List<String>, dicho: String): Interpretacion =
        withContext(Dispatchers.IO) {
            val m = modelo ?: elegirModelo().also { modelo = it }
            try {
                pedir(m, pregunta, opciones, dicho)
            } catch (e: ErrorGemini) {
                when {
                    // algunos modelos no aceptan el esquema: se pide JSON sin esquema
                    e.codigo == 400 && pensarPoco -> { pensarPoco = false; interpretar(pregunta, opciones, dicho) }
                    e.codigo == 400 && conEsquema -> { conEsquema = false; pedir(m, pregunta, opciones, dicho) }
                    // el modelo ya no existe: elegir otro de la lista
                    e.codigo == 404 -> { val otro = elegirModelo(evitar = m); modelo = otro; pedir(otro, pregunta, opciones, dicho) }
                    else -> throw e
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
            else -> msj
        }
        return ErrorGemini(codigo, "error $codigo: $claro")
    }

    /** Pide la lista de modelos de la clave y elige un Flash actual que sirva para generar texto. */
    private fun elegirModelo(evitar: String? = null): String {
        val req = Request.Builder().url("$base/models?pageSize=1000").header("x-goog-api-key", clave).build()
        val nombres = http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw leerError(r.code, txt)
            val a = JSONObject(txt).optJSONArray("models") ?: JSONArray()
            (0 until a.length()).map { a.getJSONObject(it) }
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { g -> (0 until g.length()).any { g.getString(it) == "generateContent" } } == true }
                .map { it.getString("name").removePrefix("models/") }
        }.filter { it != evitar }
        if (modeloPreferido in nombres) return modeloPreferido
        val raros = Regex("lite|tts|image|audio|live|embedding|thinking|exp|preview|learnlm|robotics|computer")
        fun version(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        return nombres.filter { it.startsWith("gemini") && it.contains("flash") && !raros.containsMatchIn(it) }.maxByOrNull { version(it) }
            ?: nombres.filter { it.startsWith("gemini") && it.contains("flash") }.maxByOrNull { version(it) }
            ?: throw ErrorGemini(404, "tu clave no tiene ningún modelo Gemini Flash disponible")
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
