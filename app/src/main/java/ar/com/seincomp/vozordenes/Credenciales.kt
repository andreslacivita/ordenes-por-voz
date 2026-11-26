package ar.com.seincomp.vozordenes

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Guarda usuario y clave de Action Sales cifrados en el teléfono. */
class Credenciales(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "credenciales_action_sales",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    val usuario: String? get() = prefs.getString("usuario", null)
    val clave: String? get() = prefs.getString("clave", null)
    val guardadas: Boolean get() = usuario != null && clave != null

    fun guardar(usuario: String, clave: String) =
        prefs.edit().putString("usuario", usuario).putString("clave", clave).apply()

    fun borrar() = prefs.edit().clear().apply()
}
