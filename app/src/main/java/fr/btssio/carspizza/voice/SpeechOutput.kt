package fr.btssio.carspizza.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Synthèse vocale (réponses de l'assistant à voix haute, en français). */
class SpeechOutput(context: Context) {
    @Volatile private var ready = false
    private var engine: TextToSpeech? = null

    /** Rappel de la phrase en cours de lecture ; remplacé à chaque nouvel appel de [speak]. */
    @Volatile private var pending: (() -> Unit)? = null

    init {
        engine = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = engine?.setLanguage(Locale.FRANCE)
                ready = result != null &&
                    result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = finish()

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = finish()

                    override fun onError(utteranceId: String?, errorCode: Int) = finish()
                })
            }
        }
    }

    /**
     * Lit [text]. [onDone] est appelé quand la lecture est finie (ou tout de suite si la synthèse
     * n'est pas disponible), sur un thread de la synthèse vocale.
     * En écoute permanente, il sert à ne reprendre le micro qu'une fois la voix terminée.
     */
    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val tts = engine
        if (!ready || tts == null) {
            onDone?.invoke()
            return
        }
        pending = onDone
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cars-${System.nanoTime()}")
    }

    private fun finish() {
        val callback = pending
        pending = null
        callback?.invoke()
    }

    fun stop() {
        engine?.stop()
    }

    fun shutdown() {
        pending = null
        engine?.stop()
        engine?.shutdown()
        engine = null
    }
}
