package io.github.sundaram2021.tapwing

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.sundaram2021.tapwing.core.Speech
import kotlinx.coroutines.CompletableDeferred
import java.util.Locale

internal fun supportsCommandLocale(installed: List<String>, locale: Locale) =
    installed.any { it.equals(locale.toLanguageTag(), ignoreCase = true) }

interface StartupSpeech : Speech {
    var onReady: () -> Unit
    var onSpeech: () -> Unit
}

internal interface DirectTurn : StartupSpeech, AutoCloseable {
    suspend fun languageInstalled(): Boolean?
}

/** Each turn requires the platform's on-device speech recognizer. */
class Voice(private val context: Context, private val readLocale: Locale = Locale.getDefault()) : StartupSpeech {
    companion object {
        val commandLocale: Locale
            get() = Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US

        fun language(context: Context): Locale = when (context.getSharedPreferences("voice-setup",0).getInt("speechLanguage",0)) {
            1 -> Locale.forLanguageTag("hi-IN")
            2 -> Locale.forLanguageTag("en-IN")
            else -> commandLocale
        }

        const val MUTED = "Media was muted during readback."
        const val SILENCE = "No speech detected. Try again or type."
        const val LANGUAGE = "Offline speech pack is missing. Open Speech setup."
        const val UNAVAILABLE = "On-device speech unavailable. Open Speech setup."
        const val PERMISSION = "Microphone access required"
    }
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var generation = 0L
    // Only an orderly terminal result can leave a recognizer available for the next turn.
    private var reusable = false
    override var onSpeech: () -> Unit = {}
    override var onReady: () -> Unit = {}
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    override var readbackMuted = false
        private set

    private fun mediaMuted(): Boolean {
        val audio = context.getSystemService(AudioManager::class.java)
        return audio.isStreamMute(AudioManager.STREAM_MUSIC) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }

    private fun recognitionIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language(context).toLanguageTag())
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 420L)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .apply {
            if (Build.VERSION.SDK_INT >= 34 && context.getSharedPreferences("voice-setup",0)
                    .getInt("speechLanguage",0) == 2) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    arrayListOf("en-IN","hi-IN"))
            }
        }

    internal fun directTurn(): DirectTurn = Turn(this)

    override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
        Turn(this).listen(partial, final, failed)
    }

    // The activity owns the probe until listen transfers it to Voice. No shared probe
    // cache: a canceled check can never destroy a later turn's recognizer.
    private class Turn(private val owner: Voice) : DirectTurn, StartupSpeech by owner, RecognitionListener {
        private var probe: SpeechRecognizer? = null
        private val support = CompletableDeferred<Boolean?>()
        private var ticket: Long? = null
        private var closed = false
        private var disconnected = false
        private lateinit var partial: (String) -> Unit
        private lateinit var final: (String) -> Unit
        private lateinit var failed: (String) -> Unit
        private val active get() = ticket == owner.generation

        @androidx.annotation.RequiresApi(31)
        private fun create(): SpeechRecognizer {
            val mic = SpeechRecognizer.createOnDeviceSpeechRecognizer(owner.context)
            probe = mic
            mic.setRecognitionListener(this)
            return mic
        }

        override suspend fun languageInstalled(): Boolean? {
            // Android 12 exposes provider availability only.
            if (Build.VERSION.SDK_INT < 33) return true
            create().checkRecognitionSupport(owner.recognitionIntent(), owner.context.mainExecutor,
                object : android.speech.RecognitionSupportCallback {
                    override fun onSupportResult(result: android.speech.RecognitionSupport) {
                        support.complete(supportsCommandLocale(result.installedOnDeviceLanguages, language(owner.context)))
                    }
                    override fun onError(error: Int) { support.complete(null) }
                })
            return support.await()
        }

        override fun close() {
            closed = true
            val unused = probe ?: return
            probe = null
            runCatching { unused.destroy() }
        }

        override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
            if (closed || disconnected || ticket != null || Build.VERSION.SDK_INT < 31 ||
                !SpeechRecognizer.isOnDeviceRecognitionAvailable(owner.context)) {
                failed(UNAVAILABLE)
                return
            }
            val warm = if (probe == null && owner.reusable) owner.recognizer else null
            if (warm != null) owner.recognizer = null
            owner.stop()
            try {
                val mic = warm ?: probe ?: create()
                if (warm != null) {
                    probe = warm
                    mic.setRecognitionListener(this)
                }
                this.partial = partial
                this.final = final
                this.failed = failed
                owner.recognizer = mic
                probe = null
                ticket = owner.generation
                mic.startListening(owner.recognitionIntent())
            } catch (_: RuntimeException) {
                close()
                if (ticket == null || active) {
                    owner.stop()
                    failed(UNAVAILABLE)
                }
            }
        }

        private fun result(data: Bundle?) =
            data?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        override fun onPartialResults(partialResults: Bundle?) {
            if (active) result(partialResults).takeIf { it.isNotBlank() }?.let(partial)
        }

        override fun onResults(results: Bundle?) {
            if (!active) return
            owner.generation++
            owner.reusable = true
            val value = result(results)
            if (value.isBlank()) failed(SILENCE) else final(value)
        }

        override fun onError(error: Int) {
            if (ticket == null) {
                disconnected = true
                support.complete(null)
                return
            }
            if (!active) return
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                owner.generation++
                owner.reusable = true
            } else owner.stop()
            failed(when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SILENCE
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> LANGUAGE
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> PERMISSION
                SpeechRecognizer.ERROR_AUDIO -> "Microphone error. Type or retry."
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service busy. Type or retry."
                else -> UNAVAILABLE
            })
        }

        override fun onReadyForSpeech(params: Bundle?) { if (active) onReady() }
        override fun onBeginningOfSpeech() { if (active) onSpeech() }
        override fun onEndOfSpeech() { if (active) onSpeech() }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun read(text: String, done: () -> Unit, failed: () -> Unit) =
        readIn(readLocale, text, done, failed)

    fun readIn(locale: Locale, text: String, done: () -> Unit, failed: () -> Unit) {
        stop()
        val ticket = generation
        readbackMuted = false
        fun complete(success: Boolean) {
            if (generation != ticket) return
            ++generation
            tts?.setOnUtteranceProgressListener(null)
            if (success && !readbackMuted) done() else failed()
        }
        fun checkMute(): Boolean {
            if (generation != ticket) return true
            try {
                readbackMuted = mediaMuted()
            } catch (_: RuntimeException) {
                complete(false)
                return true
            }
            if (readbackMuted) complete(false)
            return readbackMuted
        }
        if (checkMute()) return
        fun speakIfReady() {
            if (generation != ticket) return
            val engine = tts ?: return complete(false)
            try {
                val local = engine.voices?.firstOrNull {
                    it.locale.language == locale.language &&
                        !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }
                if (!ttsReady || local == null || engine.setVoice(local) == TextToSpeech.ERROR) {
                    complete(false)
                    return
                }
                if (checkMute()) return
                val id = "tapwing-$ticket"
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == id) main.post { if (!checkMute()) complete(true) }
                    }
                    @Deprecated("Android TTS callback")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == id) main.post { complete(false) }
                    }
                })
                val spoken = if (text.length <= 3500) text
                    else text.take(3400) + ". The rest of the reply is on screen."
                if (engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) {
                    complete(false)
                }
            } catch (_: RuntimeException) { complete(false) }
        }
        if (tts == null) {
            try {
                tts = TextToSpeech(context.applicationContext) { result ->
                    main.post {
                        ttsReady = result == TextToSpeech.SUCCESS
                        speakIfReady()
                    }
                }
            } catch (_: RuntimeException) { complete(false) }
        } else speakIfReady()
    }

    override fun stop() {
        ++generation
        reusable = false
        tts?.setOnUtteranceProgressListener(null)
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        tts?.stop()
    }

    fun close() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
