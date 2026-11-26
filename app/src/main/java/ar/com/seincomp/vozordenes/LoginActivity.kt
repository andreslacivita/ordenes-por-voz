package ar.com.seincomp.vozordenes

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ar.com.seincomp.vozordenes.databinding.ActivityLoginBinding
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {
    private lateinit var b: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.ingresar.setOnClickListener {
            val usuario = b.usuario.text.toString().trim()
            val clave = b.clave.text.toString()
            b.error.text = ""
            b.cargando.visibility = View.VISIBLE
            b.ingresar.isEnabled = false
            lifecycleScope.launch {
                try {
                    App.actionSales(this@LoginActivity).login(usuario, clave)
                    Credenciales(this@LoginActivity).guardar(usuario, clave)
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                    finish()
                } catch (e: Exception) {
                    b.error.text = e.message ?: "No se pudo ingresar"
                } finally {
                    b.cargando.visibility = View.GONE
                    b.ingresar.isEnabled = true
                }
            }
        }
    }
}
