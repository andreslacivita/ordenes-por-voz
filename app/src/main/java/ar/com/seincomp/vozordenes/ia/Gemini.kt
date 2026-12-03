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
    private val modelo: String = "gemini-flash-latest",
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build(),
    private val base: String = "https://generativelanguage.googleapis.com/v1beta",
) : Interprete {

    override suspend fun interpretar(pregunta: String, opciones: List<String>, dicho: String): Interpretacion =
        withContext(Dispatchers.IO) {
            val cuerpo = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Instrucciones.sistema))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", Instrucciones.mensaje(pregunta, opciones, dicho))))))
                .put("generationConfig", JSONObject()
                    .put("temperature", 0)
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", esquema()))
            val req = Request.Builder()
                .url("$base/models/$modelo:generateContent")
                .header("x-goog-api-key", clave)
                .post(cuerpo.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IllegalStateException("Gemini respondió ${r.code}: ${txt.take(200)}")
                val texto = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .let { p -> (0 until p.length()).joinToString("") { p.getJSONObject(it).optString("text") } }
                Instrucciones.leer(texto)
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
