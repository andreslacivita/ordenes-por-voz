package ar.com.seincomp.vozordenes.actionsales

import java.time.LocalDate
import java.time.LocalTime

data class Cliente(val id: Long, val codigo: String, val nombre: String)

data class Contacto(val id: Long, val nombre: String)

data class Area(val id: Int, val nombre: String, val usaMateriales: Boolean)

data class Articulo(val codigo: String, val descripcion: String)

data class Material(val articulo: Articulo, val cantidad: Double)

enum class Modo(val idActionSales: Int, val texto: String) { REMOTO(2, "remoto"), PRESENCIAL(1, "presencial") }

data class OrdenServicio(
    val cliente: Cliente,
    val contacto: Contacto?,
    val motivo: String,
    val modo: Modo,
    val fecha: LocalDate,
    val inicio: LocalTime,
    val fin: LocalTime,
    val materiales: List<Material> = emptyList(),
)

class ErrorActionSales(mensaje: String, causa: Throwable? = null) : Exception(mensaje, causa)

/** Todo lo que la app necesita de Action Sales. */
interface ActionSalesClient {
    /** Inicia sesión con mail y clave de Action Sales. Lanza [ErrorActionSales] si no son correctos. */
    suspend fun login(usuario: String, clave: String)

    /** Clientes cuyo nombre contiene todas las palabras dictadas, sin repetidos. */
    suspend fun buscarClientes(texto: String): List<Cliente>

    suspend fun contactos(cliente: Cliente): List<Contacto>

    /** Área del usuario que inició sesión (la O/S se crea en esa área; materiales solo si el área los usa). */
    suspend fun area(): Area

    /** Artículos (materiales) cuya descripción coincide con lo dictado. */
    suspend fun buscarArticulos(texto: String): List<Articulo>

    /** Crea la orden de servicio (sin ticket) y devuelve su número. */
    suspend fun crearOrdenServicio(orden: OrdenServicio): String
}
