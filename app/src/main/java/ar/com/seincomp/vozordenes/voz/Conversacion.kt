package ar.com.seincomp.vozordenes.voz

import ar.com.seincomp.vozordenes.actionsales.ActionSalesClient
import ar.com.seincomp.vozordenes.actionsales.Articulo
import ar.com.seincomp.vozordenes.actionsales.Material
import ar.com.seincomp.vozordenes.actionsales.Cliente
import ar.com.seincomp.vozordenes.actionsales.Contacto
import ar.com.seincomp.vozordenes.actionsales.Modo
import ar.com.seincomp.vozordenes.actionsales.OrdenServicio
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Lo que la app tiene que decir, y si después tiene que seguir escuchando. */
/** opciones: lo que la pantalla muestra como botones para tocar (clientes, contactos, sí/no…). */
data class Respuesta(val texto: String, val escuchar: Boolean = true, val opciones: List<String> = emptyList())

/**
 * Diálogo por voz para crear una orden de servicio (sin ticket):
 * qué querés hacer → cliente → contacto (sugerido) → motivo → remoto/presencial → hora de inicio y fin → confirmación.
 * Tarea "Soporte IT" y área Técnica las pone el cliente de Action Sales.
 * No depende de Android, así se puede probar con tests comunes.
 */
class Conversacion(
    private val actionSales: ActionSalesClient,
    private val hoy: () -> LocalDate = { LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires")) },
) {
    private enum class Paso { ACCION, CLIENTE, ELEGIR_CLIENTE, CONTACTO, MOTIVO, MODO, HORARIO, HORA_FIN, MATERIALES, MATERIAL, ELEGIR_MATERIAL, CANTIDAD, OTRO_MATERIAL, CONFIRMAR, CORREGIR, TERMINADO }

    private var paso = Paso.ACCION
    private var candidatos: List<Cliente> = emptyList()
    private var cliente: Cliente? = null
    private var contactos: List<Contacto> = emptyList()
    private var sugerido: Contacto? = null
    private var opcionesContacto: List<Contacto> = emptyList()
    private var contacto: Contacto? = null
    private var motivo: String? = null
    private var modo: Modo? = null
    private var inicio: LocalTime? = null
    private var fin: LocalTime? = null
    private var dia: LocalDate = LocalDate.MIN
    private var corrigiendo = false
    private val materiales = mutableListOf<Material>()
    private var candidatosMat: List<Articulo> = emptyList()
    private var articulo: Articulo? = null
    private var opcionesActuales: List<String> = emptyList()
    private var camposCorregir: List<String> = emptyList()

    /** true mientras hay una orden a medio cargar. */
    val enCurso: Boolean get() = paso != Paso.ACCION && paso != Paso.TERMINADO
    val terminado: Boolean get() = paso == Paso.TERMINADO

    private val siNo = listOf("Sí", "No")
    private val fmt = DateTimeFormatter.ofPattern("H:mm")
    private val ordinales = listOf("primero|primera|uno|una|1", "segundo|segunda|dos|2", "tercero|tercera|tres|3", "cuarto|cuarta|cuatro|4", "quinto|quinta|cinco|5")

    fun iniciar(): Respuesta {
        paso = Paso.ACCION
        candidatos = emptyList(); cliente = null; contactos = emptyList(); sugerido = null; opcionesContacto = emptyList()
        contacto = null; motivo = null; modo = null; inicio = null; fin = null; corrigiendo = false
        materiales.clear(); candidatosMat = emptyList(); articulo = null
        dia = hoy()
        return recordar(Respuesta("¿Qué querés hacer?", opciones = listOf("Orden de servicio")))
    }

    private fun recordar(r: Respuesta): Respuesta { opcionesActuales = r.opciones; return r }

    suspend fun procesar(dicho: String): Respuesta = recordar(procesarTexto(dicho))

    /** El usuario tocó la opción número [i] de la pantalla. */
    suspend fun elegir(i: Int): Respuesta = recordar(
        when (paso) {
            Paso.ELEGIR_CLIENTE -> candidatos.getOrNull(i)?.let { clienteElegido(it) }
            Paso.CONTACTO -> opcionesContacto.getOrNull(i)?.let { contactoElegido(it) }
            Paso.ELEGIR_MATERIAL -> candidatosMat.getOrNull(i)?.let { materialElegido(it) }
            else -> null
        } ?: procesarTexto(opcionesActuales.getOrElse(i) { "" })
    )

    private suspend fun procesarTexto(dicho: String): Respuesta {
        val t = Horarios.normalizar(dicho).replace(Regex("[^a-z0-9: ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (Regex("\\bcancelar\\b").containsMatchIn(t) || t == "salir") {
            paso = Paso.TERMINADO
            return Respuesta("Listo, cancelé.", escuchar = false)
        }
        // "volver": solo frases cortas, para no confundir un motivo como "volver a instalar la impresora"
        if (t.split(" ").size <= 3 && Regex("\\b(volver|volve|volvamos|atras|anterior|me equivoque)\\b").containsMatchIn(t)) return volver()
        return when (paso) {
            Paso.ACCION -> accion(t)
            Paso.CLIENTE -> buscarCliente(dicho)
            Paso.ELEGIR_CLIENTE -> elegirCliente(t, dicho)
            Paso.CONTACTO -> contacto(t)
            Paso.MOTIVO -> motivo(dicho)
            Paso.MODO -> modo(t)
            Paso.HORARIO -> horario(t)
            Paso.HORA_FIN -> horaFin(t)
            Paso.MATERIALES -> when {
                esNo(t) || Regex("\\bninguno\\b|sin material").containsMatchIn(t) -> { materiales.clear(); pedirConfirmacion() }
                esSi(t) && t.split(" ").size <= 2 -> { paso = Paso.MATERIAL; Respuesta("¿Qué material?") }
                else -> buscarMaterial(dicho)
            }
            Paso.MATERIAL -> buscarMaterial(dicho)
            Paso.ELEGIR_MATERIAL -> {
                val el = porNumero(t, candidatosMat) ?: candidatosMat.firstOrNull { Horarios.normalizar(it.descripcion).contains(t) }
                if (el != null) materialElegido(el) else buscarMaterial(dicho)
            }
            Paso.CANTIDAD -> cantidad(t)
            Paso.OTRO_MATERIAL -> when {
                esNo(t) || Regex("\\bninguno\\b|nada mas|eso es todo").containsMatchIn(t) -> pedirConfirmacion()
                esSi(t) && t.split(" ").size <= 2 -> { paso = Paso.MATERIAL; Respuesta("¿Qué material?") }
                else -> buscarMaterial(dicho)
            }
            Paso.CONFIRMAR -> confirmar(t)
            Paso.CORREGIR -> corregir(t)
            Paso.TERMINADO -> iniciar()
        }
    }

    private fun accion(t: String): Respuesta =
        if (t.contains("orden") || t.contains("servicio")) {
            paso = Paso.CLIENTE
            Respuesta("Ok, ¿a qué cliente? Si algo sale mal, decí \"volver\".")
        } else {
            Respuesta("Por ahora sé crear órdenes de servicio. Decime \"orden de servicio\" o \"cancelar\".", opciones = listOf("Orden de servicio"))
        }

    private fun <T> porNumero(t: String, lista: List<T>): T? =
        ordinales.indexOfFirst { Regex("\\b($it)\\b").containsMatchIn(t) }.takeIf { it in lista.indices }?.let { lista[it] }

    private fun lista(nombres: List<String>) = nombres.mapIndexed { i, n -> "${i + 1}, ${n.trimEnd('.')}" }.joinToString(". ")

    private suspend fun buscarCliente(dicho: String): Respuesta {
        val texto = dicho.trim().replace(Regex("^(al cliente|el cliente|a|al|para)\\s+", RegexOption.IGNORE_CASE), "").trimEnd('.', '?', '!')
        val encontrados = buscarConTolerancia(texto)
        return when {
            encontrados.isEmpty() -> Respuesta("No encontré ningún cliente \"$texto\". Decime el nombre de nuevo.")
            encontrados.size == 1 -> clienteElegido(encontrados[0])
            else -> {
                candidatos = encontrados.take(15)
                paso = Paso.ELEGIR_CLIENTE
                val muchos = encontrados.size > 5
                Respuesta("Encontré ${if (muchos) "muchos, te digo los primeros" else "varios"}: ${lista(candidatos.take(5).map { it.nombre })}. " +
                    "¿Cuál es? Decime el número o tocalo abajo${if (muchos) ", o decime un nombre más completo" else ""}.",
                    opciones = candidatos.map { it.nombre.trimEnd('.') })
            }
        }
    }

    /** Si el reconocimiento entendió mal ("plastimex con semifinal"), prueba palabra por palabra y sin la última letra. */
    private suspend fun buscarConTolerancia(q: String): List<Cliente> {
        actionSales.buscarClientes(q).takeIf { it.isNotEmpty() }?.let { return it }
        val palabras = Horarios.normalizar(q).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.sortedByDescending { it.length }.take(3)
        for (p in palabras) for (v in listOf(p, p.dropLast(1), p.dropLast(2))) {
            if (v.length < 4) continue
            actionSales.buscarClientes(v).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    private suspend fun elegirCliente(t: String, dicho: String): Respuesta {
        val elegido = porNumero(t, candidatos) ?: candidatos.firstOrNull { Horarios.normalizar(it.nombre).contains(t) }
        if (elegido != null) return clienteElegido(elegido)
        paso = Paso.CLIENTE
        return buscarCliente(dicho) // dijo otro nombre: buscar de nuevo
    }

    private suspend fun clienteElegido(c: Cliente): Respuesta {
        cliente = c
        contactos = actionSales.contactos(c)
        if (contactos.isEmpty()) {
            contacto = null
            return siguiente(Paso.MOTIVO, "Cliente ${c.nombre.trimEnd('.')}, no tiene contactos cargados. ")
        }
        paso = Paso.CONTACTO
        return preguntar(Paso.CONTACTO).let { it.copy(texto = "Cliente ${c.nombre.trimEnd('.')}. " + it.texto) }
    }

    private fun esSi(t: String) = Regex("\\b(si|dale|ok|okey|confirmo|correcto|perfecto|exacto|ese|esa|crear|creala)\\b").containsMatchIn(t) &&
        !Regex("\\bno\\b").containsMatchIn(t)
    private fun esNo(t: String) = Regex("\\b(no|cambiar|corregir|otro|otra)\\b").containsMatchIn(t)

    private suspend fun contacto(t: String): Respuesta {
        sugerido?.let { if (esSi(t)) return contactoElegido(it) }
        porNumero(t, opcionesContacto)?.let { return contactoElegido(it) }
        val palabras = t.replace(Regex("\\b(no|es|el|la|con|contacto)\\b"), " ").trim().split(" ").filter { it.length > 1 }
        if (palabras.isEmpty()) return Respuesta("Decime el nombre del contacto.")
        val enc = contactos.filter { c -> palabras.all { Horarios.normalizar(c.nombre).contains(it) } }
        sugerido = null
        return when {
            enc.size == 1 -> contactoElegido(enc[0])
            enc.isEmpty() -> {
                opcionesContacto = contactos.take(5)
                opcionesContacto = contactos.take(30)
                Respuesta("No encontré ese contacto. Algunos son: ${lista(opcionesContacto.take(5).map { it.nombre })}. Decime el número o el nombre.",
                    opciones = opcionesContacto.map { it.nombre })
            }
            else -> {
                opcionesContacto = enc.take(5)
                Respuesta("Hay varios: ${lista(opcionesContacto.map { it.nombre })}. ¿Cuál?", opciones = opcionesContacto.map { it.nombre })
            }
        }
    }

    private suspend fun contactoElegido(c: Contacto): Respuesta {
        contacto = c
        return siguiente(Paso.MOTIVO, "Contacto ${c.nombre}. ")
    }

    private suspend fun motivo(dicho: String): Respuesta {
        if (dicho.isBlank()) return Respuesta("No escuché el motivo. Decímelo de nuevo.")
        motivo = dicho.trim().replaceFirstChar { it.uppercase() }
        return siguiente(Paso.MODO)
    }

    private suspend fun modo(t: String): Respuesta {
        modo = when {
            Regex("remot|conexion|a distancia").containsMatchIn(t) -> Modo.REMOTO
            Regex("presencial|en el cliente|fui|voy|visita").containsMatchIn(t) -> Modo.PRESENCIAL
            else -> return Respuesta("No entendí. ¿Remoto o presencial?", opciones = listOf("Remoto", "Presencial"))
        }
        return siguiente(Paso.HORARIO)
    }

    private suspend fun horario(t: String): Respuesta {
        if (Regex("\\bmanana\\b").containsMatchIn(t) && !t.contains("de la manana")) dia = hoy().plusDays(1)
        val horas = Horarios.extraer(t)
        return when (horas.size) {
            0 -> Respuesta("No entendí el horario. Por ejemplo: de 9 a 11.")
            1 -> { inicio = horas[0]; paso = Paso.HORA_FIN; Respuesta("Empieza a las ${fmt.format(horas[0])}. ¿Y a qué hora termina?") }
            else -> { inicio = horas[0]; fin = horas[1]; despuesDeHorario() }
        }
    }

    private suspend fun horaFin(t: String): Respuesta {
        fin = Horarios.extraer(t).firstOrNull() ?: return Respuesta("No entendí la hora de fin. Decímela de nuevo.")
        return despuesDeHorario()
    }

    private suspend fun despuesDeHorario(): Respuesta {
        if (!fin!!.isAfter(inicio!!)) {
            paso = Paso.HORARIO
            return Respuesta("La hora de fin tiene que ser después de la de inicio. Decime el horario de nuevo.")
        }
        if (corrigiendo || !actionSales.area().usaMateriales) { corrigiendo = false; return pedirConfirmacion() }   // materiales solo si el área los usa
        paso = Paso.MATERIALES
        return Respuesta("¿Lleva materiales?", opciones = siNo)
    }

    private suspend fun buscarMaterial(dicho: String): Respuesta {
        val q = dicho.trim().replace(Regex("^(un|una|unos|unas|el|la|los|las)\\s+", RegexOption.IGNORE_CASE), "").trimEnd('.', '?', '!')
        var enc = actionSales.buscarArticulos(q)
        if (enc.isEmpty()) {
            val palabras = Horarios.normalizar(q).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.sortedByDescending { it.length }.take(3)
            loop@ for (p in palabras) for (v in listOf(p, p.dropLast(1))) {
                enc = actionSales.buscarArticulos(v)
                if (enc.isNotEmpty()) break@loop
            }
        }
        return when {
            enc.isEmpty() -> { paso = Paso.MATERIAL; Respuesta("No encontré el material \"$q\". Decímelo de otra forma, o decí \"ninguno\".") }
            enc.size == 1 -> materialElegido(enc[0])
            else -> {
                candidatosMat = enc.take(15); paso = Paso.ELEGIR_MATERIAL
                Respuesta("Encontré: ${lista(candidatosMat.take(5).map { it.descripcion })}. ¿Cuál? Decime el número o tocalo abajo.",
                    opciones = candidatosMat.map { it.descripcion })
            }
        }
    }

    private fun materialElegido(a: Articulo): Respuesta {
        articulo = a; paso = Paso.CANTIDAD
        return Respuesta("${a.descripcion}. ¿Cuántos?")
    }

    private val numerosEnLetras = mapOf("un" to 1, "una" to 1, "uno" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6,
        "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10, "once" to 11, "doce" to 12, "quince" to 15, "veinte" to 20)

    private fun cantidad(t: String): Respuesta {
        val n = Regex("\\b(\\d+(?:[.,]\\d+)?)\\b").find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            ?: t.split(" ").firstNotNullOfOrNull { numerosEnLetras[it] }?.toDouble()
        if (n == null || n <= 0) return Respuesta("No entendí la cantidad. Decime un número.")
        materiales.add(Material(articulo!!, n)); articulo = null; paso = Paso.OTRO_MATERIAL
        return Respuesta("Anotado: ${cantidadTexto(n)} ${materiales.last().articulo.descripcion}. ¿Algún otro material?", opciones = siNo)
    }

    private fun cantidadTexto(n: Double) = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString().replace('.', ',')

    private suspend fun pedirConfirmacion(): Respuesta {
        if (!fin!!.isAfter(inicio!!)) {
            paso = Paso.HORARIO
            return Respuesta("La hora de fin tiene que ser después de la de inicio. Decime el horario de nuevo.")
        }
        paso = Paso.CONFIRMAR
        val cuando = if (dia == hoy()) "hoy" else "mañana"
        val conContacto = contacto?.let { ", contacto ${it.nombre}" } ?: ""
        val mats = if (!actionSales.area().usaMateriales) "" else if (materiales.isEmpty()) ", sin materiales" else ", materiales: " + materiales.joinToString(", ") { "${cantidadTexto(it.cantidad)} ${it.articulo.descripcion}" }
        return Respuesta(
            "Orden de servicio para ${cliente!!.nombre.trimEnd('.')}$conContacto, motivo: $motivo, ${modo!!.texto}, $cuando de ${fmt.format(inicio)} a ${fmt.format(fin)}$mats. ¿La creo?",
            opciones = listOf("Sí, creala", "No, cambiar algo")
        )
    }

    private suspend fun confirmar(t: String): Respuesta = when {
        esSi(t) -> {
            val numero = actionSales.crearOrdenServicio(OrdenServicio(cliente!!, contacto, motivo!!, modo!!, dia, inicio!!, fin!!, materiales.toList()))
            paso = Paso.TERMINADO
            Respuesta("Listo, creé la orden de servicio número $numero.", escuchar = false)
        }
        esNo(t) -> {
            paso = Paso.CORREGIR
            camposCorregir = listOfNotNull("Cliente", "Contacto".takeIf { contactos.isNotEmpty() }, "Motivo", "Modo", "Horario",
                "Materiales".takeIf { actionSales.area().usaMateriales }, "Cancelar")
            Respuesta("¿Qué querés cambiar? Cliente, contacto, motivo, modo, horario o materiales. O decí \"cancelar\".", opciones = camposCorregir)
        }
        else -> Respuesta("¿La creo? Decime sí o no.", opciones = listOf("Sí, creala", "No, cambiar algo"))
    }

    private fun corregir(t: String): Respuesta {
        val campo = when {
            t.contains("material") -> Paso.MATERIALES
            t.contains("client") -> Paso.CLIENTE
            t.contains("contact") -> Paso.CONTACTO
            Regex("motivo|descrip|trabajo").containsMatchIn(t) -> Paso.MOTIVO
            Regex("modo|remot|presencial").containsMatchIn(t) -> Paso.MODO
            Regex("hora|horario|inicio|fin|tiempo").containsMatchIn(t) -> Paso.HORARIO
            else -> return Respuesta("No entendí. ¿Cliente, contacto, motivo, modo, horario o materiales?", opciones = camposCorregir)
        }
        if (campo == Paso.MATERIALES) { materiales.clear(); paso = Paso.MATERIALES; return Respuesta("Borré los materiales. ¿Lleva materiales?", opciones = siNo) }
        if (campo == Paso.CONTACTO && contactos.isEmpty()) return Respuesta("Ese cliente no tiene contactos. ¿Qué otra cosa querés cambiar?", opciones = camposCorregir)
        corrigiendo = true
        if (campo == Paso.CLIENTE) contacto = null
        return preguntar(campo)
    }

    private fun preguntar(p: Paso): Respuesta {
        paso = p
        return when (p) {
            Paso.CONTACTO -> {
                sugerido = contacto ?: contactos[0]
                opcionesContacto = (listOf(sugerido!!) + contactos.filter { it.id != sugerido!!.id }).take(30)
                Respuesta("¿El contacto es ${sugerido!!.nombre}? Decime sí, el nombre de otro, o tocalo abajo.", opciones = opcionesContacto.map { it.nombre })
            }
            Paso.MOTIVO -> Respuesta(motivo?.let { "El motivo era: $it. Decime el nuevo motivo." } ?: "Decime el motivo de la orden.")
            Paso.MODO -> Respuesta("¿Es remoto o presencial?", opciones = listOf("Remoto", "Presencial"))
            Paso.HORARIO -> { dia = hoy(); Respuesta("¿Hora de inicio y de fin?") }
            Paso.MATERIALES -> { materiales.clear(); Respuesta("¿Lleva materiales?", opciones = siNo) }
            Paso.MATERIAL -> Respuesta("¿Qué material?")
            else -> { paso = Paso.CLIENTE; Respuesta("¿A qué cliente?") }
        }
    }

    private suspend fun volver(): Respuesta {
        corrigiendo = false
        var anterior = when (paso) {
            Paso.ELEGIR_CLIENTE, Paso.CONTACTO -> Paso.CLIENTE
            Paso.MOTIVO -> Paso.CONTACTO
            Paso.MODO -> Paso.MOTIVO
            Paso.HORARIO -> Paso.MODO
            Paso.HORA_FIN, Paso.MATERIALES -> Paso.HORARIO
            Paso.MATERIAL, Paso.OTRO_MATERIAL, Paso.CONFIRMAR, Paso.CORREGIR -> Paso.MATERIALES
            Paso.ELEGIR_MATERIAL, Paso.CANTIDAD -> Paso.MATERIAL
            else -> { paso = Paso.CLIENTE; return Respuesta("Estamos al principio. ¿A qué cliente?") }
        }
        if (anterior == Paso.CONTACTO && contactos.isEmpty()) anterior = Paso.CLIENTE
        if (anterior == Paso.MATERIALES && !actionSales.area().usaMateriales) anterior = Paso.HORARIO
        return preguntar(anterior).let { it.copy(texto = "Volvemos. " + it.texto) }
    }

    /** Pasa al paso siguiente; si se estaba corrigiendo algo y ya está todo, vuelve directo a la confirmación. */
    private suspend fun siguiente(p: Paso, prefijo: String = ""): Respuesta {
        val completo = cliente != null && (contacto != null || contactos.isEmpty()) && motivo != null && modo != null && inicio != null && fin != null
        if (corrigiendo && completo) { corrigiendo = false; return pedirConfirmacion() }
        return preguntar(p).let { it.copy(texto = prefijo + it.texto) }
    }
}
