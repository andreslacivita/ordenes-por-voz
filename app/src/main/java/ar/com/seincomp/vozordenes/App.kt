package ar.com.seincomp.vozordenes

import android.content.Context
import ar.com.seincomp.vozordenes.actionsales.ActionSalesClient
import ar.com.seincomp.vozordenes.actionsales.ActionSalesFalso
import ar.com.seincomp.vozordenes.actionsales.ActionSalesWeb

object App {
    @Volatile private var instancia: ActionSalesClient? = null

    fun actionSales(context: Context): ActionSalesClient = instancia ?: synchronized(this) {
        instancia ?: run {
            val cred = Credenciales(context.applicationContext)
            if (BuildConfig.USAR_DATOS_DE_PRUEBA) ActionSalesFalso()
            else ActionSalesWeb({ cred.usuario?.let { u -> cred.clave?.let { c -> u to c } } })
        }.also { instancia = it }
    }
}
