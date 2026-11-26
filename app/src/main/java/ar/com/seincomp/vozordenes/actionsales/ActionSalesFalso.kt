package ar.com.seincomp.vozordenes.actionsales

import ar.com.seincomp.vozordenes.voz.Horarios
import kotlinx.coroutines.delay

/** Datos de prueba para probar el diálogo por voz sin conectarse a Action Sales. */
class ActionSalesFalso(private val areaUsuario: Area = Area(3, "Técnica", true)) : ActionSalesClient {
    private val clientes = listOf(
        Cliente(1, "FER001", "Ferretería El Tornillo"),
        Cliente(2, "PAN001", "Panadería San Martín"),
        Cliente(3, "EST001", "Estudio Contable Gómez"),
        Cliente(4, "GOM001", "Gómez Hermanos SRL"),
    )
    private var proximaOrden = 1000

    override suspend fun login(usuario: String, clave: String) {
        delay(300)
        if (usuario.isBlank() || clave.isBlank()) throw ErrorActionSales("Completá mail y contraseña")
    }

    override suspend fun buscarClientes(texto: String): List<Cliente> {
        val palabras = Horarios.normalizar(texto).split(" ").filter { it.isNotBlank() }
        return clientes.filter { c -> palabras.all { Horarios.normalizar(c.nombre).contains(it) } }
    }

    override suspend fun area() = areaUsuario

    override suspend fun contactos(cliente: Cliente) = listOf(Contacto(1, "María López"), Contacto(2, "Juan Pérez"))

    private val articulos = listOf(Articulo("HIMVA005", "CABLE USB PARA IMPRESORA"), Articulo("HIMVA001", "CABLE DE IMPRESORA"), Articulo("TON001", "TONER HP 85A"))

    override suspend fun buscarArticulos(texto: String): List<Articulo> {
        val palabras = Horarios.normalizar(texto).split(" ").filter { it.isNotBlank() }
        return articulos.filter { a -> palabras.all { Horarios.normalizar(a.descripcion).contains(it) } }
    }

    override suspend fun crearOrdenServicio(orden: OrdenServicio): String = "${proximaOrden++} (prueba)"
}
