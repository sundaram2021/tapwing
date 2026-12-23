package io.github.sundaram2021.tapwing

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Releasing the button, leaving the app or pressing Stop never falls back to cloud dictation. */
class Voice(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var generation = 0L
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onFail: (String) -> Unit) {
        stop()
        val ticket = generation
        val unavailable = "On-device dictation needs Android 12+ and a downloaded language. You can still type."
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onFail(unavailable)
            return
        }
        try {
            val mic = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = mic
            mic.setRecognitionListener(object : RecognitionListener {
                private fun result(data: Bundle?) =
                    data?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                override fun onPartialResults(partialResults: Bundle?) {
                    if (generation == ticket) result(partialResults).takeIf { it.isNotBlank() }?.let(onPartial)
                }
                override fun onResults(results: Bundle?) {
                    if (generation != ticket) return
                    stop()
                    val value = result(results)
                    if (value.isBlank()) onFail("No speech detected. Try again or type.") else onFinal(value)
                }
                override fun onError(error: Int) {
                    if (generation != ticket) return
                    stop()
                    onFail(when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                            "I didn’t catch that. Tap the mic and try again."
                        else -> unavailable
                    })
                }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onEndOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            mic.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        } catch (_: RuntimeException) { stop(); onFail(unavailable) }
    }

    fun read(text: String, failed: () -> Unit) {
        stop()
        val ticket = generation
        fun speakIfReady() {
            val engine = tts ?: return failed()
            val local = engine.voices?.firstOrNull {
                it.locale.language == Locale.getDefault().language && !it.isNetworkConnectionRequired
            }
            if (!ttsReady || local == null || engine.setVoice(local) == TextToSpeech.ERROR ||
                engine.speak(text.take(3500), TextToSpeech.QUEUE_FLUSH, null, "guidance") == TextToSpeech.ERROR) failed()
        }
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { result ->
                ttsReady = result == TextToSpeech.SUCCESS
                if (generation == ticket) speakIfReady()
            }
        } else speakIfReady()
    }

    fun stop() {
        ++generation
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
    }

    fun close() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
