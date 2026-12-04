package ar.com.seincomp.vozordenes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import ar.com.seincomp.vozordenes.databinding.ActivityMainBinding
import ar.com.seincomp.vozordenes.ia.Gemini
import ar.com.seincomp.vozordenes.voz.Conversacion
import ar.com.seincomp.vozordenes.voz.Respuesta
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var tts: TextToSpeech
    private lateinit var reconocedor: SpeechRecognizer
    private val credencialesIA by lazy { Credenciales(this) }
    private var gemini: Gemini? = null
    private val conversacion by lazy {
        Conversacion(App.actionSales(this), interprete = {
            val clave = credencialesIA.claveIA
            if (clave == null) null else gemini?.takeIf { it.clave == clave } ?: Gemini(clave).also { gemini = it }
        })
    }
    private var avisoErrorIA = false
    private val español = Locale("es", "AR")
    private var escucharAlTerminar = false

    private val pedirMicrofono =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) empezar() else agregar("App", "Necesito permiso de micrófono para escucharte.")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val credenciales = Credenciales(this)
        if (!credenciales.guardadas) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 dibuja la app debajo de las barras y del teclado: dejamos lugar
        // para que el campo de texto quede arriba del teclado y se pueda escribir
        val pad = b.root.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val teclado = insets.getInsets(WindowInsetsCompat.Type.ime())
            val tecladoAbierto = insets.isVisible(WindowInsetsCompat.Type.ime())
            v.setPadding(pad + barras.left, pad + barras.top, pad + barras.right,
                pad + maxOf(barras.bottom, teclado.bottom))
            // con el teclado abierto achicamos el botón Hablar para que entre todo
            b.hablar.layoutParams = b.hablar.layoutParams.apply {
                height = ((if (tecladoAbierto) 56 else 120) * resources.displayMetrics.density).toInt()
            }
            if (tecladoAbierto) b.scroll.post { b.scroll.fullScroll(android.view.View.FOCUS_DOWN) }
            insets
        }
        b.texto.setOnFocusChangeListener { _, conFoco ->
            if (conFoco) { reconocedor.cancel(); tts.stop(); escucharAlTerminar = false }
        }
        b.saludo.text = credenciales.usuario.orEmpty().substringBefore("@")
        mostrarEstadoIA()
        b.ia.setOnClickListener { pedirClaveIA() }

        tts = TextToSpeech(this) { estado ->
            if (estado == TextToSpeech.SUCCESS) { tts.language = español; tts.setSpeechRate(1.15f) }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            @Deprecated("Deprecated in Java") override fun onError(id: String?) {}
            override fun onDone(id: String?) {
                if (escucharAlTerminar) runOnUiThread { escuchar() }
            }
        })

        reconocedor = SpeechRecognizer.createSpeechRecognizer(this)
        reconocedor.setRecognitionListener(object : RecognitionListener {
            override fun onResults(r: Bundle) {
                val dicho = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                b.hablar.isEnabled = true
                if (dicho.isBlank()) { decir(Respuesta("No te escuché. ¿Me lo repetís?")); return }
                responder(dicho)
            }
            override fun onError(error: Int) {
                b.hablar.isEnabled = true
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    decir(Respuesta("No te escuché. ¿Me lo repetís?"))
                else agregar("App", "Error del reconocimiento de voz ($error). Apretá Hablar de nuevo.")
            }
            override fun onReadyForSpeech(p: Bundle?) { b.hablar.text = "Escuchando…" }
            override fun onEndOfSpeech() { b.hablar.text = getString(R.string.hablar) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(p: ByteArray?) {}
            override fun onPartialResults(p: Bundle?) {
                // muestra lo que va entendiendo mientras hablás
                p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?.let { b.hablar.text = "$it …" }
            }
            override fun onEvent(t: Int, p: Bundle?) {}
        })

        b.hablar.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) empezar()
            else pedirMicrofono.launch(Manifest.permission.RECORD_AUDIO)
        }
        // escribir en vez de hablar, por si no entiende lo que decís
        val enviarTexto = {
            val t = b.texto.text.toString().trim()
            if (t.isNotEmpty()) {
                b.texto.setText("")
                reconocedor.cancel(); tts.stop(); escucharAlTerminar = false
                b.hablar.isEnabled = true; b.hablar.text = getString(R.string.hablar)
                if (b.conversacion.text.isEmpty() || conversacion.terminado) { b.conversacion.text = ""; agregar("App", conversacion.iniciar().texto) }
                responder(t)
            }
        }
        b.enviar.setOnClickListener { enviarTexto() }
        b.texto.setOnEditorActionListener { _, accion, _ ->
            if (accion == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { enviarTexto(); true } else false
        }
        b.volver.setOnClickListener {
            reconocedor.cancel(); tts.stop(); b.hablar.isEnabled = true; b.hablar.text = getString(R.string.hablar)
            if (b.conversacion.text.isNotEmpty()) responder("volver")
        }
        b.cerrarSesion.setOnClickListener {
            credenciales.borrar()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
    }

    private fun responder(dicho: String, opcion: Int? = null) {
        mostrarOpciones(emptyList())
        agregar("Vos", dicho)
        lifecycleScope.launch {
            val respuesta = try {
                if (opcion != null) conversacion.elegir(opcion) else conversacion.procesar(dicho)
            } catch (e: Exception) {
                Respuesta("Hubo un problema con Action Sales: ${e.message}. Probá de nuevo.")
            }
            decir(respuesta)
            // si la IA no anduvo (sin conexión, clave mala) se usaron las reglas: avisar una vez
            val error = conversacion.errorIA
            if (credencialesIA.claveIA != null && !conversacion.usoIA && error != null && !avisoErrorIA) {
                avisoErrorIA = true
                agregar("App", "(No pude usar la IA: $error. Sigo con las reglas de siempre.)")
            }
            if (conversacion.usoIA) avisoErrorIA = false
        }
    }

    private fun avisar(texto: String) {
        agregar("App", texto)
        android.widget.Toast.makeText(this, texto, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun mostrarEstadoIA() {
        b.ia.text = if (credencialesIA.claveIA != null) "IA activa" else "Activar IA"
    }

    /** Un solo paso: pegar la clave de Google AI Studio. */
    private fun pedirClaveIA() {
        val d = resources.displayMetrics.density
        val campo = android.widget.EditText(this).apply {
            hint = "Pegá la clave acá"
            setText(credencialesIA.claveIA.orEmpty())
            isSingleLine = true
        }
        val explicacion = android.widget.TextView(this).apply {
            text = "Es gratis. Tocá \"Sacar clave\", después \"Create API key\", copiala y pegala acá abajo."
            textSize = 15f
        }
        // todo dentro de un scroll, así en pantallas chicas se ven el cuadro y los botones
        val marco = android.widget.ScrollView(this).apply {
            addView(android.widget.LinearLayout(this@MainActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val m = (20 * d).toInt()
                setPadding(m, (8 * d).toInt(), m, 0)
                addView(explicacion); addView(campo)
            })
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Activar IA")
            .setView(marco)
            .setPositiveButton("Guardar") { _, _ ->
                credencialesIA.claveIA = campo.text.toString().trim().ifEmpty { null }
                avisoErrorIA = false; mostrarEstadoIA()
                val clave = credencialesIA.claveIA
                if (clave == null) { avisar("IA desactivada."); return@setPositiveButton }
                // probamos la clave en el momento para que se vea si anda
                b.ia.text = "Probando IA…"; b.ia.isEnabled = false
                lifecycleScope.launch {
                    val g = Gemini(clave)
                    val error = try {
                        g.interpretar("¿Qué querés hacer?", listOf("Orden de servicio"), "cargar una orden de servicio"); null
                    } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
                    b.ia.isEnabled = true; mostrarEstadoIA()
                    if (error == null) { gemini = g; avisar("✅ IA activada y funcionando (${g.modelo}). Ahora podés decir la orden entera de una vez.") }
                    else {
                        agregar("App", "❌ La IA no respondió: $error")
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle("La IA no respondió")
                            .setMessage(error)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            .setNeutralButton("Sacar clave") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey")))
            }
            .setNegativeButton("Quitar") { _, _ ->
                credencialesIA.claveIA = null; mostrarEstadoIA(); avisar("IA desactivada.")
            }
            .show()
    }

    private fun empezar() {
        if (conversacion.enCurso) { tts.stop(); escuchar(); return }   // en medio del diálogo, el botón vuelve a escuchar
        b.conversacion.text = ""
        decir(conversacion.iniciar())
    }

    /** Muestra abajo del botón Hablar las opciones para tocar. */
    private fun mostrarOpciones(opciones: List<String>) {
        b.opciones.removeAllViews()
        b.opcionesScroll.visibility = if (opciones.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        opciones.forEachIndexed { i, texto ->
            val boton = com.google.android.material.button.MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = texto
                isAllCaps = false
                textSize = 16f
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setOnClickListener {
                    reconocedor.cancel(); tts.stop(); escucharAlTerminar = false
                    b.hablar.isEnabled = true; b.hablar.text = getString(R.string.hablar)
                    responder(texto, i)
                }
            }
            b.opciones.addView(boton, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        b.opcionesScroll.scrollTo(0, 0)
    }

    private fun decir(r: Respuesta) {
        agregar("App", r.texto)
        mostrarOpciones(r.opciones)
        escucharAlTerminar = r.escuchar
        tts.speak(r.texto, TextToSpeech.QUEUE_FLUSH, null, "r${System.nanoTime()}")
    }

    private fun escuchar() {
        b.hablar.isEnabled = false
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-AR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // cortar rápido cuando dejás de hablar
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
        }
        reconocedor.startListening(intent)
    }

    private fun agregar(quien: String, texto: String) {
        b.conversacion.append("$quien: $texto\n\n")
        b.scroll.post { b.scroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    override fun onDestroy() {
        if (::tts.isInitialized) tts.shutdown()
        if (::reconocedor.isInitialized) reconocedor.destroy()
        super.onDestroy()
    }
}
