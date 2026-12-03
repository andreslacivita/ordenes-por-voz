package ar.com.seincomp.vozordenes.voz

import ar.com.seincomp.vozordenes.actionsales.ActionSalesClient
import ar.com.seincomp.vozordenes.actionsales.ActionSalesFalso
import ar.com.seincomp.vozordenes.actionsales.Modo
import ar.com.seincomp.vozordenes.actionsales.OrdenServicio
import ar.com.seincomp.vozordenes.ia.Instrucciones
import ar.com.seincomp.vozordenes.ia.Interpretacion
import ar.com.seincomp.vozordenes.ia.Interprete
import ar.com.seincomp.vozordenes.ia.MaterialDicho
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** IA de mentira: devuelve lo que le digamos para cada frase. */
private class IAFalsa(val respuestas: Map<String, Interpretacion>) : Interprete {
    var preguntas = mutableListOf<String>()
    override suspend fun interpretar(pregunta: String, opciones: List<String>, dicho: String): Interpretacion {
        preguntas += pregunta
        return respuestas[dicho] ?: throw IllegalStateException("sin conexión")
    }
}

class ConversacionIATest {
    private fun espia(): Pair<ActionSalesClient, () -> OrdenServicio?> {
        var creada: OrdenServicio? = null
        val falso = ActionSalesFalso()
        return object : ActionSalesClient by falso {
            override suspend fun crearOrdenServicio(orden: OrdenServicio): String { creada = orden; return "77" }
        } to { creada }
    }

    @Test fun todoDeUnaVez() = runBlocking {
        val (as_, creada) = espia()
        val ia = IAFalsa(mapOf(
            "hacé una orden para panadería san martín, contacto juan, cambié el tóner, presencial de nueve a once y media, llevó dos toner hp" to
                Interpretacion(ordenServicio = true, cliente = "Panadería San Martín", contacto = "Juan", motivo = "Cambio de tóner",
                    modo = "presencial", horaInicio = "09:00", horaFin = "11:30", materiales = listOf(MaterialDicho("toner hp", 2.0))),
            "dale" to Interpretacion(confirma = true, respuesta = "sí"),
        ))
        val c = Conversacion(as_, interprete = { ia })
        c.iniciar()
        val conf = c.procesar("hacé una orden para panadería san martín, contacto juan, cambié el tóner, presencial de nueve a once y media, llevó dos toner hp")
        assertTrue(conf.texto, conf.texto.contains("Panadería San Martín, contacto Juan Pérez, motivo: Cambio de tóner, presencial, hoy de 9:00 a 11:30, materiales: 2 TONER HP 85A. ¿La creo?"))
        assertTrue(c.usoIA)
        assertEquals("Listo, creé la orden de servicio número 77.", c.procesar("dale").texto)
        assertEquals(Modo.PRESENCIAL, creada()!!.modo)
        assertEquals(LocalTime.of(11, 30), creada()!!.fin)
    }

    @Test fun eligeClienteYSigueConLoQueDijo() = runBlocking {
        val (as_, _) = espia()
        val ia = IAFalsa(mapOf(
            "orden para gómez, remoto, se reinstaló windows" to
                Interpretacion(ordenServicio = true, cliente = "Gómez", modo = "remoto", motivo = "Reinstalación de Windows"),
            "el segundo" to Interpretacion(opcion = 2, respuesta = "2"),
            "sí" to Interpretacion(respuesta = "sí"),
        ))
        val c = Conversacion(as_, interprete = { ia })
        c.iniciar()
        assertTrue(c.procesar("orden para gómez, remoto, se reinstaló windows").texto.contains("varios"))
        assertTrue(c.procesar("el segundo").texto.contains("¿El contacto es María López?"))
        // al confirmar el contacto ya tiene motivo y modo: salta directo al horario
        assertEquals("¿Hora de inicio y de fin?", c.procesar("sí").texto)
    }

    @Test fun noCreaSinPreguntar() = runBlocking {
        val (as_, creada) = espia()
        val ia = IAFalsa(mapOf(
            "orden para el tornillo, contacto maría, revisé la red, remoto de 10 a 11, sin materiales, creala" to
                Interpretacion(ordenServicio = true, cliente = "Ferretería El Tornillo", contacto = "María", motivo = "Revisión de la red",
                    modo = "remoto", horaInicio = "10:00", horaFin = "11:00", llevaMateriales = false, confirma = true),
        ))
        val c = Conversacion(as_, interprete = { ia })
        c.iniciar()
        val r = c.procesar("orden para el tornillo, contacto maría, revisé la red, remoto de 10 a 11, sin materiales, creala")
        assertTrue(r.texto, r.texto.endsWith("¿La creo?"))
        assertEquals(null, creada())
    }

    @Test fun sinConexionUsaReglas() = runBlocking {
        val c = Conversacion(ActionSalesFalso(), interprete = { IAFalsa(emptyMap()) })
        c.iniciar()
        assertTrue(c.procesar("orden de servicio").texto.contains("cliente"))
        assertEquals(false, c.usoIA)
        assertEquals("sin conexión", c.errorIA)
    }

    @Test fun leeJsonDeLaIA() {
        val i = Instrucciones.leer("""{"ordenServicio":true,"cliente":"Plastimex","horaInicio":"09:00","materiales":[{"articulo":"cable usb","cantidad":2}],"opcion":null}""")
        assertEquals(true, i.ordenServicio)
        assertEquals("Plastimex", i.cliente)
        assertEquals(null, i.opcion)
        assertEquals(listOf(MaterialDicho("cable usb", 2.0)), i.materiales)
        assertEquals(null, i.confirma)
    }
}
