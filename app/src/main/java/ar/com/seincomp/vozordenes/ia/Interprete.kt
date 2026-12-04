package ar.com.seincomp.vozordenes.ia

import org.json.JSONObject

/** Un material tal como lo dijo el usuario. */
data class MaterialDicho(val articulo: String, val cantidad: Double?)

/**
 * Lo que la IA entendió de una frase. Todo es opcional: la frase puede traer
 * un solo dato (la respuesta a la pregunta actual) o la orden entera de una vez.
 */
data class Interpretacion(
    val cancelar: Boolean = false,
    val volver: Boolean = false,
    val ordenServicio: Boolean = false,
    val opcion: Int? = null,           // número (desde 1) de la opción de la pantalla que eligió
    val cliente: String? = null,
    val contacto: String? = null,
    val motivo: String? = null,
    val modo: String? = null,          // "remoto" o "presencial"
    val horaInicio: String? = null,    // "HH:MM" 24 h
    val horaFin: String? = null,
    val manana: Boolean = false,       // el trabajo es mañana y no hoy
    val llevaMateriales: Boolean? = null,
    val materiales: List<MaterialDicho> = emptyList(),
    val confirma: Boolean? = null,     // sí / no a "¿La creo?"
    val corregir: String? = null,      // cliente, contacto, motivo, modo, horario o materiales
    val respuesta: String? = null,     // la respuesta a la pregunta actual, en forma simple
)

/** Entiende lo que dijo el usuario. Si falla (sin clave, sin conexión), la app usa sus reglas fijas. */
interface Interprete {
    suspend fun interpretar(pregunta: String, opciones: List<String>, dicho: String): Interpretacion
}

object Instrucciones {
    val sistema = """
Sos el asistente de una app de técnicos que carga órdenes de servicio en el sistema Action Sales, en Argentina.
El técnico habla (el texto viene de un reconocedor de voz y puede tener errores) o escribe.
Te paso la pregunta que le hizo la app, las opciones que ve en pantalla y lo que respondió.
Devolvé un JSON con los datos que surgen de su respuesta. Reglas:
- Completá solo los campos que el técnico dijo de verdad. No inventes nada; dejá afuera lo que no dijo.
- Puede dar un solo dato o toda la orden de una vez ("orden para Plastimex, contacto Juan, no anda la impresora, remoto de 9 a 11").
- ordenServicio: true si quiere cargar una orden de servicio.
- cliente / contacto / materiales[].articulo: el nombre como lo dijo, corrigiendo errores obvios del reconocedor de voz, sin artículos ("al cliente", "el").
- motivo: el trabajo hecho o pedido, bien redactado, en una oración, sin agregar datos.
- modo: "remoto" o "presencial".
- horaInicio / horaFin: formato HH:MM de 24 horas. Sin aclaración, 1 a 7 son de la tarde (13:00 a 19:00). "y media" = :30, "y cuarto" = :15, "menos cuarto" = :45 de la hora anterior.
- manana: true solo si dice que el trabajo es mañana (el día siguiente), no "a la mañana".
- llevaMateriales: true/false si responde si lleva materiales. materiales: cada artículo con su cantidad si la dijo.
- opcion: si elige una de las opciones de pantalla (por número, "el segundo", o por el nombre), el número de esa opción contando desde 1.
- confirma: true/false solo si responde a "¿La creo?".
- corregir: si quiere cambiar un dato, cuál: cliente, contacto, motivo, modo, horario o materiales.
- volver: true si pide volver al paso anterior. cancelar: true si quiere cancelar todo.
- respuesta: la respuesta a la pregunta actual en forma corta y simple ("sí", "no", un nombre, "de 9:00 a 11:00").
Devolvé solo el objeto JSON, con estas claves (las que correspondan): cancelar, volver, ordenServicio, opcion, cliente, contacto, motivo, modo, horaInicio, horaFin, manana, llevaMateriales, materiales (lista de {articulo, cantidad}), confirma, corregir, respuesta.
""".trim()

    fun mensaje(pregunta: String, opciones: List<String>, dicho: String) = buildString {
        append("Pregunta de la app: ").append(pregunta).append('\n')
        if (opciones.isNotEmpty()) {
            append("Opciones en pantalla:\n")
            opciones.forEachIndexed { i, o -> append(i + 1).append(". ").append(o).append('\n') }
        }
        append("Respuesta del técnico: ").append(dicho)
    }

    /** Lee el JSON que devolvió la IA. */
    fun leer(json: String): Interpretacion {
        val o = JSONObject(json.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
        fun s(k: String) = o.optString(k, "").trim().takeIf { it.isNotEmpty() && it != "null" }
        fun b(k: String) = if (o.has(k) && !o.isNull(k)) o.optBoolean(k) else null
        val mats = o.optJSONArray("materiales")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val m = a.optJSONObject(i) ?: return@mapNotNull null
                val art = m.optString("articulo", "").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                MaterialDicho(art, if (m.has("cantidad") && !m.isNull("cantidad")) m.optDouble("cantidad").takeIf { !it.isNaN() && it > 0 } else null)
            }
        } ?: emptyList()
        return Interpretacion(
            cancelar = b("cancelar") == true,
            volver = b("volver") == true,
            ordenServicio = b("ordenServicio") == true,
            opcion = if (o.has("opcion") && !o.isNull("opcion")) o.optInt("opcion", 0).takeIf { it > 0 } else null,
            cliente = s("cliente"), contacto = s("contacto"), motivo = s("motivo"),
            modo = s("modo")?.lowercase(), horaInicio = s("horaInicio"), horaFin = s("horaFin"),
            manana = b("manana") == true,
            llevaMateriales = b("llevaMateriales"), materiales = mats,
            confirma = b("confirma"), corregir = s("corregir"), respuesta = s("respuesta"),
        )
    }
}
