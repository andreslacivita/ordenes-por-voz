package ar.com.seincomp.vozordenes.voz

import java.text.Normalizer
import java.time.LocalTime

/**
 * Interpreta horarios dictados en castellano, por ejemplo:
 * "9", "9:30", "nueve y media", "las 2 de la tarde", "14 hs", "de 9 a 11 y cuarto",
 * "desde las 10 hasta las 12 y media".
 */
object Horarios {
    private val numeros = mapOf(
        "una" to 1, "uno" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5,
        "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11,
        "doce" to 12, "trece" to 13, "catorce" to 14, "quince" to 15, "dieciseis" to 16,
        "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20,
        "veintiuno" to 21, "veintidos" to 22, "veintitres" to 23, "veinticuatro" to 0,
        "treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "mediodia" to 12,
    )

    private const val NUM = "\\d{1,2}|" +
        "veinticuatro|veintitres|veintidos|veintiuno|veinte|diecinueve|dieciocho|diecisiete|dieciseis|" +
        "quince|catorce|trece|doce|once|diez|nueve|ocho|siete|seis|cinco|cuatro|tres|dos|una|uno|mediodia"

    private val patronHora = Regex(
        "\\b(?<h>$NUM)\\b" +
            "(?:\\s*[:.]\\s*(?<m>\\d{2})" +
            "|\\s+y\\s+(?<frac>media|cuarto|(?:$NUM|treinta|cuarenta|cincuenta)(?:\\s+y\\s+(?:$NUM))?)" +
            "|\\s+menos\\s+(?<menos>cuarto|\\d{1,2}|diez|cinco|veinte))?" +
            "(?:\\s*(?:hs|horas|h)\\b)?" +
            "(?:\\s+(?:de\\s+la\\s+)?(?<parte>manana|tarde|noche))?"
    )

    /** Devuelve todas las horas que aparecen en el texto, en orden. */
    fun extraer(texto: String): List<LocalTime> {
        val t = normalizar(texto)
        return patronHora.findAll(t).mapNotNull { m -> convertir(m) }.toList()
    }

    private fun valor(s: String): Int? = s.toIntOrNull() ?: numeros[s]

    private fun convertir(m: MatchResult): LocalTime? {
        var h = valor(m.groups["h"]!!.value) ?: return null
        var min = 0
        m.groups["m"]?.let { min = it.value.toInt() }
        m.groups["frac"]?.value?.let { f ->
            min = when (f) {
                "media" -> 30
                "cuarto" -> 15
                else -> f.split(Regex("\\s+y\\s+")).sumOf { valor(it) ?: 0 }
            }
        }
        m.groups["menos"]?.value?.let { f ->
            val resta = if (f == "cuarto") 15 else valor(f) ?: 0
            h = (h + 23) % 24
            min = 60 - resta
        }
        when (m.groups["parte"]?.value) {
            "tarde", "noche" -> if (h in 1..11) h += 12
            "manana" -> if (h == 12) h = 0
            null -> if (h in 1..6) h += 12 // "a las 3" en horario laboral se entiende 15 hs
        }
        if (h !in 0..23 || min !in 0..59) return null
        return LocalTime.of(h, min)
    }

    fun normalizar(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
}
