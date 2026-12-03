package ar.com.seincomp.vozordenes

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Guarda usuario y clave de Action Sales (y la clave de la IA) cifrados en el teléfono. */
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

    /** Al cerrar sesión se borra el login de Action Sales; la clave de la IA queda. */
    fun borrar() = prefs.edit().remove("usuario").remove("clave").apply()

    /** Clave de Gemini (Google AI Studio) para que la IA entienda lo que decís. */
    var claveIA: String?
        get() = prefs.getString("clave_ia", null)?.takeIf { it.isNotBlank() }
        set(v) { prefs.edit().putString("clave_ia", v?.trim()).apply() }
}
