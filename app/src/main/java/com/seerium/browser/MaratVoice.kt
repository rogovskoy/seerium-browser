package com.seerium.browser

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale

/** Слух и голос Марата: нативное распознавание русской речи + синтез речи (TTS). */
class MaratVoice(private val context: Context) {

    var onListeningStart: ((manual: Boolean) -> Unit)? = null
    var onPartialText: ((String) -> Unit)? = null
    var onFinalText: ((text: String, manual: Boolean) -> Unit)? = null
    var onFailure: ((String) -> Unit)? = null
    var onSpeechFinished: (() -> Unit)? = null

    /** Режим постоянного прослушивания: после каждой фразы слушаем снова, реагируем только на «Марат …». */
    var continuous = false

    var listening = false
        private set
    var speaking = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsFailed = false
    private var manual = true
    private var counter = 0
    private var lastUtteranceId = ""
    private var pendingSpeech: String? = null

    private val restart = Runnable {
        if (continuous && !speaking && !listening && hasPermission()) startListening(false)
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                engine.setLanguage(Locale.forLanguageTag("ru-RU"))
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { finished(utteranceId) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { finished(utteranceId) }
                    override fun onError(utteranceId: String?, errorCode: Int) { finished(utteranceId) }
                })
                ttsReady = true
                val p = pendingSpeech
                pendingSpeech = null
                if (p != null) speak(p)
            } else {
                ttsFailed = true
                if (pendingSpeech != null) {
                    pendingSpeech = null
                    main.post { onSpeechFinished?.invoke() }
                }
            }
        }
    }

    private fun finished(id: String?) {
        main.post {
            if (id != null && id == lastUtteranceId) {
                speaking = false
                onSpeechFinished?.invoke()
            }
        }
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------- Озвучка ----------

    fun speak(text: String) {
        stopListening()
        if (text.isBlank()) {
            main.post { onSpeechFinished?.invoke() }
            return
        }
        if (ttsFailed) {
            main.post { onSpeechFinished?.invoke() }
            return
        }
        val engine = tts
        if (engine == null || !ttsReady) {
            pendingSpeech = text
            return
        }
        val chunks = chunk(text)
        speaking = true
        chunks.forEachIndexed { i, part ->
            val id = "u${++counter}"
            lastUtteranceId = id
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val r = engine.speak(part, mode, null, id)
            if (r != TextToSpeech.SUCCESS) {
                speaking = false
                lastUtteranceId = ""
                main.post { onSpeechFinished?.invoke() }
                return
            }
        }
    }

    fun stopSpeaking() {
        pendingSpeech = null
        lastUtteranceId = ""
        speaking = false
        tts?.stop()
    }

    private fun chunk(text: String): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim().take(12000)
        if (clean.length <= 3000) return listOf(clean)
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (s in clean.split(Regex("(?<=[.!?…])\\s+"))) {
            if (sb.isNotEmpty() && sb.length + s.length + 1 > 3000) {
                out.add(sb.toString())
                sb.setLength(0)
            }
            if (s.length > 3000) {
                s.chunked(3000).forEach { out.add(it) }
            } else {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(s)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    // ---------- Распознавание ----------

    fun startListening(manualTrigger: Boolean = true) {
        if (!hasPermission()) {
            onFailure?.invoke("Мне нужен доступ к микрофону.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onFailure?.invoke("На этом устройстве нет службы распознавания речи.")
            return
        }
        stopSpeaking()
        main.removeCallbacks(restart)
        destroyRecognizer()
        manual = manualTrigger
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        r.setRecognitionListener(listener)
        recognizer = r
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        listening = true
        r.startListening(intent)
        onListeningStart?.invoke(manualTrigger)
    }

    fun stopListening() {
        main.removeCallbacks(restart)
        listening = false
        destroyRecognizer()
    }

    fun resumeIfContinuous() {
        if (continuous && hasPermission()) schedule(700)
    }

    private fun schedule(delayMs: Long) {
        main.removeCallbacks(restart)
        main.postDelayed(restart, delayMs)
    }

    private fun destroyRecognizer() {
        recognizer?.let {
            it.setRecognitionListener(null)
            it.cancel()
            it.destroy()
        }
        recognizer = null
    }

    private fun handleEmpty() {
        if (manual) onFailure?.invoke("Не расслышал. Нажми на Марата и повтори.")
        else schedule(500)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!t.isNullOrBlank() && manual) onPartialText?.invoke(t)
        }

        override fun onResults(results: Bundle?) {
            listening = false
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (t.isNullOrBlank()) handleEmpty() else onFinalText?.invoke(t, manual)
        }

        override fun onError(error: Int) {
            listening = false
            when (error) {
                SpeechRecognizer.ERROR_CLIENT -> {}
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> handleEmpty()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    destroyRecognizer()
                    if (continuous) schedule(1500)
                    else onFailure?.invoke("Служба распознавания занята. Попробуй ещё раз.")
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    onFailure?.invoke("Мне нужен доступ к микрофону.")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    if (manual) onFailure?.invoke("Нет связи со службой распознавания речи.") else schedule(3000)
                else ->
                    if (manual) onFailure?.invoke("Не получилось распознать речь.") else schedule(2000)
            }
        }
    }

    fun destroy() {
        main.removeCallbacksAndMessages(null)
        destroyRecognizer()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
