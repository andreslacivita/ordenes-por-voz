package ar.com.seincomp.vozordenes.voz

import ar.com.seincomp.vozordenes.actionsales.ActionSalesClient
import ar.com.seincomp.vozordenes.actionsales.ActionSalesFalso
import ar.com.seincomp.vozordenes.actionsales.Area
import ar.com.seincomp.vozordenes.actionsales.Modo
import ar.com.seincomp.vozordenes.actionsales.OrdenServicio
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class ConversacionTest {
    @Test fun horarios() {
        assertEquals(listOf(LocalTime.of(9, 0), LocalTime.of(11, 0)), Horarios.extraer("de 9 a 11"))
        assertEquals(listOf(LocalTime.of(9, 30), LocalTime.of(12, 15)), Horarios.extraer("desde las 9:30 hasta las 12 y cuarto"))
        assertEquals(listOf(LocalTime.of(14, 0), LocalTime.of(15, 30)), Horarios.extraer("de dos a tres y media de la tarde"))
        assertEquals(listOf(LocalTime.of(10, 45)), Horarios.extraer("once menos cuarto"))
        assertEquals(listOf(LocalTime.of(16, 0)), Horarios.extraer("a las 16 hs"))
        assertEquals(emptyList<LocalTime>(), Horarios.extraer("todos"))
    }

    @Test fun dialogoCompleto() = runBlocking {
        var creada: OrdenServicio? = null
        val falso = ActionSalesFalso()
        val espia = object : ActionSalesClient by falso {
            override suspend fun crearOrdenServicio(orden: OrdenServicio): String { creada = orden; return "458783" }
        }
        val c = Conversacion(espia)
        assertEquals("¿Qué querés hacer?", c.iniciar().texto)
        assertTrue(c.procesar("cargar una orden de servicio").texto.contains("cliente"))
        assertTrue(c.procesar("gómez").texto.contains("varios"))
        assertTrue(c.procesar("el segundo").texto.contains("¿El contacto es María López?"))
        assertTrue(c.procesar("no, Juan").texto.contains("Contacto Juan Pérez"))
        assertTrue(c.procesar("no anda la impresora").texto.contains("remoto o presencial"))
        assertTrue(c.procesar("presencial").texto.contains("inicio"))
        assertTrue(c.procesar("de 9 a 11 y media").texto.contains("¿Lleva materiales?"))
        assertTrue(c.procesar("sí").texto.contains("¿Qué material?"))
        assertTrue(c.procesar("cable").texto.contains("1, CABLE USB PARA IMPRESORA"))
        assertTrue(c.procesar("el primero").texto.contains("¿Cuántos?"))
        assertTrue(c.procesar("dos").texto.contains("¿Algún otro material?"))
        val conf = c.procesar("no").texto
        assertTrue(conf, conf.contains("Gómez Hermanos SRL, contacto Juan Pérez, motivo: No anda la impresora, presencial, hoy de 9:00 a 11:30, materiales: 2 CABLE USB PARA IMPRESORA"))
        val fin = c.procesar("sí")
        assertEquals("Listo, creé la orden de servicio número 458783.", fin.texto)
        assertEquals(false, fin.escuchar)
        assertEquals(Modo.PRESENCIAL, creada!!.modo)
        assertEquals(2L, creada!!.contacto!!.id)
        assertEquals(2.0, creada!!.materiales.single().cantidad, 0.0)
    }

    @Test fun tocandoOpciones() = runBlocking {
        var creada: OrdenServicio? = null
        val falso = ActionSalesFalso()
        val espia = object : ActionSalesClient by falso {
            override suspend fun crearOrdenServicio(orden: OrdenServicio): String { creada = orden; return "1" }
        }
        val c = Conversacion(espia)
        assertEquals(listOf("Orden de servicio"), c.iniciar().opciones)
        c.elegir(0)
        val clientes = c.procesar("gómez")
        assertTrue(clientes.opciones.toString(), clientes.opciones.contains("Gómez Hermanos SRL"))
        val contacto = c.elegir(clientes.opciones.indexOf("Gómez Hermanos SRL"))
        assertEquals(listOf("María López", "Juan Pérez"), contacto.opciones)
        assertTrue(c.elegir(1).texto.contains("Contacto Juan Pérez"))
        assertEquals(listOf("Remoto", "Presencial"), c.procesar("revisar la red").opciones)
        c.elegir(0)
        assertEquals(listOf("Sí", "No"), c.procesar("de 9 a 10").opciones)
        c.elegir(0)
        val mats = c.procesar("cable")
        assertTrue(mats.opciones.size >= 2)
        assertTrue(c.elegir(1).texto.contains("¿Cuántos?"))
        c.procesar("1")
        val conf = c.elegir(1)
        assertEquals(listOf("Sí, creala", "No, cambiar algo"), conf.opciones)
        val campos = c.elegir(1).opciones
        assertTrue(campos.contains("Materiales"))
        c.elegir(campos.indexOf("Modo"))
        assertTrue(c.elegir(1).texto.contains("presencial"))
        c.elegir(0)
        assertEquals(Modo.PRESENCIAL, creada!!.modo)
        assertEquals("CABLE DE IMPRESORA", creada!!.materiales.single().articulo.descripcion)
    }

    @Test fun clienteMalEntendido() = runBlocking {
        val c = Conversacion(ActionSalesFalso())
        c.iniciar(); c.procesar("orden de servicio")
        assertTrue(c.procesar("panaderias san martinez").texto.contains("Cliente Panadería San Martín"))
    }

    @Test fun volverYCorregir() = runBlocking {
        val c = Conversacion(ActionSalesFalso())
        c.iniciar(); c.procesar("orden de servicio"); c.procesar("panaderia"); c.procesar("sí")
        c.procesar("volver a instalar la impresora")
        assertTrue(c.procesar("volver").texto.startsWith("Volvemos. El motivo era: Volver a instalar la impresora"))
        c.procesar("no anda la impresora"); c.procesar("remoto")
        c.procesar("de 9 a 10")
        assertTrue(c.procesar("no lleva").texto.contains("sin materiales. ¿La creo?"))
        assertTrue(c.procesar("no").texto.contains("¿Qué querés cambiar?"))
        assertTrue(c.procesar("el horario").texto.contains("inicio"))
        val conf = c.procesar("de 14 a 15").texto
        assertTrue(conf, conf.contains("Panadería San Martín, contacto María López, motivo: No anda la impresora, remoto, hoy de 14:00 a 15:00, sin materiales. ¿La creo?"))
    }

    @Test fun areaSinMateriales() = runBlocking {
        val c = Conversacion(ActionSalesFalso(Area(2, "Tango", false)))
        c.iniciar()
        for (t in listOf("orden de servicio", "panaderia", "sí", "no factura", "remoto")) c.procesar(t)
        val conf = c.procesar("de 9 a 10").texto
        assertTrue(conf, conf.endsWith("remoto, hoy de 9:00 a 10:00. ¿La creo?"))
    }
}
