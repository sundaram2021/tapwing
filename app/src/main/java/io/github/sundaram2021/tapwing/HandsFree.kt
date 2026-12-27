package io.github.sundaram2021.tapwing

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.sundaram2021.tapwing.cloud.*
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import java.util.Date

/** Screen-off is an edge: polling after a quick unlock cannot recover it. */
internal class ScreenOff(private val muteChanged: (() -> Unit)? = null, private val pause: () -> Unit) : BroadcastReceiver() {
    private var owner: Context? = null

    fun start(context: Context) {
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 28 && muteChanged != null) filter.addAction(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED)
        ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        owner = context
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (owner == null) return
        when (intent.action) {
            Intent.ACTION_SCREEN_OFF -> pause()
            AudioManager.ACTION_MICROPHONE_MUTE_CHANGED -> muteChanged?.invoke()
        }
    }

    fun close() {
        owner?.unregisterReceiver(this)
        owner = null
    }
}

/** Main-thread session. Speech input and output have independent cancellation generations. */
class HandsFree(
    private val context: Context,
    private val chat: ChatPlan,
    private val model: Model?,
    private val status: (String) -> Unit,
    private val end: (Boolean, String) -> Unit,
    private val input: StartupSpeech = Voice(context),
    private val output: Speech = Voice(context, Voice.commandLocale),
    private val validate: suspend (Model, String) -> String = { selected, request ->
        chat.ask(selected, request, null, null, null, calculator = true) {}
    },
    private val calculator: (suspend (Calculation, () -> Boolean) -> String)? = null,
    private val recover: (ConnectionIssue) -> Unit = {},
    private val floating: Boolean = false,
    private val foregroundLaunch: suspend (Command, () -> Boolean) -> Boolean = { _,_ -> false }
) {
    internal val screenOff = ScreenOff(::loseAccess) {
        close()
        end(true, "Screen off. Resume after unlocking.")
    }
    private val handler = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val prefs = context.getSharedPreferences("voice-setup", Context.MODE_PRIVATE)
    private val ops = context.getSystemService(AppOpsManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            // A delayed snapshot can still show silencing after the switch is restored.
            if (Build.VERSION.SDK_INT >= 29 && configs.any {
                    it.clientAudioSource == MediaRecorder.AudioSource.VOICE_RECOGNITION && it.isClientSilenced
                }) loseAccess()
        }
    }
    private val accessLost = java.util.concurrent.atomic.AtomicBoolean()
    internal val micChanges = AppOpsManager.OnOpChangedListener { op, pkg ->
        // A regrant can arrive before the revoke callback is processed.
        if (op == AppOpsManager.OPSTR_RECORD_AUDIO && pkg == context.packageName) loseAccess()
    }

    private fun loseAccess() {
        if (!scope.isActive || !accessLost.compareAndSet(false, true)) return
        if (BuildConfig.SCREEN_CONTROL) CalculatorAccess.connected?.clicks?.revoke()
        handler.post {
            if (scope.isActive) {
                close()
                end(true, "Screen or microphone access changed. Resume when ready.")
            }
        }
    }

    internal fun checkAccess(available: Boolean = ListeningService.voiceAccess(context)): Boolean {
        if (!available) loseAccess()
        return !accessLost.get()
    }

    private var monitor: Job? = null
    private fun watchRequest() {
        if (monitor?.isActive == true) return
        // The main thread may still be waiting for SCREEN_OFF when the device wakes.
        monitor = scope.launch(Dispatchers.IO) {
            while (isActive && checkAccess()) delay(25)
        }
    }

    private val phone = if (BuildConfig.SCREEN_CONTROL && prefs.getBoolean(PhoneAccess.ENABLED,false))
        PhoneAccess.connected else null
    private var bubble: VoiceBubble? = null
    private var held = false
    private var armGeneration = 0L
    private var idleRestarts = 0
    private val launchers by lazy { AndroidActions(context) }

    private fun announce(message: String) {
        bubble?.update(message)
        status(message)
        phone?.update(this, message)
    }
    private val connected = prefs.getBoolean("cloud", false)
    private val memory = ConversationMemory()
    private var restartAttempts = 0
    private var streaming = false
    private var lastAnswer = ""
    private var guidanceGiven = false
    private val stopToken = Regex("""(?<!\p{L})stop(?!\p{L})""", RegexOption.IGNORE_CASE)
    private val pauseToken = Regex("""(?<!\p{L})pause(?!\p{L})""", RegexOption.IGNORE_CASE)
    private var lastReadback = ""
    private val separators = Regex("""[^\p{L}\p{N}]+""")
    private fun words(text: String) = " " + text.lowercase().replace(separators, " ").trim() + " "

    // Keep the last utterance across recognizer turns, not just until TTS reports done.
    // Never strip playback and pass the remainder to the command parser.
    private fun echoesReadback(text: String): Boolean {
        if (lastReadback.isEmpty()) return false
        val heard = words(text)
        return lastReadback.contains(heard) || heard.contains(lastReadback)
    }

    private var busy = false
    private var action: Job? = null
    private var interrupted = false
    private val correction = "Please say the full calculation again, including both numbers and the operation."
    private var failures = 0
    private var rapidSilences = 0
    @Volatile private var ready = false
    @Volatile private var pendingSpeech = false
    @Volatile private var speechRevision = 0L
    internal val canPress get() = allowed() && prefs.getBoolean("calculator", false) && ready && !pendingSpeech
    private var recoveryMessage: String? = null
    private val recoveryDeadline = Runnable { finishRecovery() }
    internal companion object {
        const val SPEECH_TIMEOUT = "Speech timed out."
        const val READBACK_TIMEOUT = "Readback timed out."
    }

    private val readTimeout = Runnable {
        if (floating && recoveryMessage == null) {
            output.stop()
            readyForNext()
        } else end(false, READBACK_TIMEOUT)
    }
    private val timeout = Runnable {
        // An idle engine may go silent without a terminal callback. Never replay a pending
        // command after a timeout. A repeatedly unresponsive provider must be restarted manually.
        if (floating && ready && !busy && !pendingSpeech && idleRestarts++ < 2 && allowed()) {
            armGeneration++
            ready = false
            input.stop()
            scheduleArm(80)
        } else if (floating && !ready && !pendingSpeech && restartAttempts++ < 2 && allowed()) {
            armGeneration++
            input.stop()
            scheduleArm(210)
        } else end(false, SPEECH_TIMEOUT)
    }
    private val listen = Runnable { arm() }

    private fun allowed() = !held && scope.isActive && checkAccess() && ListeningService.notificationsAvailable(context) &&
        prefs.getBoolean("enabled", false) && prefs.getBoolean("cross", false) &&
        !prefs.getBoolean("paused", true) && prefs.getBoolean("cloud", false) == connected && !accessLost.get()

    private fun supersede() {
        if (streaming) bubble?.clearReply()
        streaming = false
        speechRevision++
        action?.let {
            if (BuildConfig.SCREEN_CONTROL) CalculatorAccess.connected?.clicks?.revoke()
            it.cancel()
            action = null
            busy = false
        }
    }

    internal fun pauseBubble() {
        if (held || !scope.isActive || bubble == null) return
        held = true
        ++armGeneration
        supersede()
        monitor?.cancel()
        handler.removeCallbacks(listen)
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(readTimeout)
        handler.removeCallbacks(recoveryDeadline)
        input.stop()
        output.stop()
        phone?.discard(this)
        ready = false
        pendingSpeech = false
        interrupted = false
        busy = false
        lastReadback = ""
        memory.clear()
        lastAnswer = ""
        if (recoveryMessage != null) { finishRecovery(); return }
        announce("Paused")
    }

    internal fun resumeBubble() {
        if (!held || !scope.isActive || bubble == null) return
        held = false
        if (!allowed() || bubble?.available() != true) return end(true,"Access ended")
        failures = 0
        rapidSilences = 0
        idleRestarts = 0
        restartAttempts = 0
        announce("Starting voice controls")
        arm()
    }

    internal val floatingActive get() = bubble != null && scope.isActive

    fun start() {
        if (!scope.isActive) return
        try {
            ops.startWatchingMode(AppOpsManager.OPSTR_RECORD_AUDIO, context.packageName, micChanges)
            if (Build.VERSION.SDK_INT >= 29) audio.registerAudioRecordingCallback(recordings, handler)
        } catch (_: RuntimeException) {
            return end(true, "Could not monitor microphone access.")
        }
        if (BuildConfig.SCREEN_CONTROL && prefs.getBoolean(PhoneAccess.ENABLED,false) && phone?.attach(this,
                { if (scope.isActive) end(true, "Paused") },
                { if (scope.isActive) end(false, "Stopped") },floating) != true) {
            return end(true, "Enable Tapwing Phone control in Android Accessibility, then resume.")
        }
        if (floating) {
            if (BuildConfig.SCREEN_CONTROL && phone == null) return end(true,"Enable Phone control first.")
            try {
                bubble = VoiceBubble(phone ?: context,::pauseBubble,::resumeBubble) {
                    if (scope.isActive) end(false,"Stopped")
                }
                bubble?.open()
            } catch (_: RuntimeException) {
                return end(true,"Floating voice unavailable. Check access and try again.")
            }
        }
        screenOff.start(context)
        input.onSpeech = speech@{
            if (held || !scope.isActive || accessLost.get()) return@speech
            if (action != null && !floating) interrupted = true
            supersede()
            pendingSpeech = true
            ready = false
            watchRequest()
        }
        arm()
    }

    private fun scheduleArm(delayMs: Long) {
        if (held || !scope.isActive || accessLost.get() || recoveryMessage != null) return
        handler.removeCallbacks(listen)
        handler.postDelayed(listen, delayMs)
    }

    private fun arm() {
        if (held || !scope.isActive || accessLost.get() || recoveryMessage != null) return
        if (!allowed()) return end(true, "Access ended")
        ready = false
        val cycle = ++armGeneration
        fun live() = !held && scope.isActive && cycle == armGeneration
        var finished = false
        var readyAt: Long? = null
        input.onReady = ready@{
            if (finished || readyAt != null || !live() || accessLost.get()) return@ready
            readyAt = SystemClock.elapsedRealtime()
            ready = true
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, 30000)
            if (interrupted && !busy && !pendingSpeech) {
                interrupted = false
                busy = true
                scope.launch { guide("Request canceled. $correction", prompt = true) }
            } else if (!busy) announce("Listening")
        }
        handler.postDelayed(timeout, 6000)
        input.listen({ if (!finished && live()) { input.onSpeech(); control(it) } }, { phrase ->
            if (finished || !live()) return@listen
            finished = true
            idleRestarts = 0
            rapidSilences = 0
            restartAttempts = 0
            val correcting = interrupted || action != null
            // A recognizer can deliver a final transcript without onset or partials.
            supersede()
            pendingSpeech = false
            ready = false
            handler.removeCallbacks(timeout)
            failures = 0
            interrupted = false
            if (control(if (floating) LiveRequest.normalize(phrase) else phrase) || finishRecovery() || !checkAccess()) return@listen
            if (!busy && echoesReadback(phrase)) {
                monitor?.cancel()
                return@listen scheduleArm(100)
            }
            if (!busy) {
                busy = true
                announce("Starting voice controls")
                watchRequest()
                val request = speechRevision
                action = scope.launch(start = CoroutineStart.LAZY) {
                    // Do not begin a new action until interruption is armed.
                    withTimeoutOrNull(6500) { while (!ready) delay(if (floating) 10 else 25) }
                    if (!ready || !allowed()) return@launch end(true, "Voice controls unavailable")
                    if (request != speechRevision) return@launch
                    execute(if (floating) LiveRequest.normalize(phrase) else phrase, request, correcting)
                }
                action?.start()
            }
            scheduleArm(if (floating) 24 else 100)
        }, { reason ->
            if (finished || !live()) return@listen
            finished = true
            ready = false
            if (finishRecovery() || !checkAccess()) return@listen
            if (!busy) monitor?.cancel()
            pendingSpeech = false
            handler.removeCallbacks(timeout)
            if (reason == Voice.SILENCE) {
                failures = 0
                restartAttempts = 0
                idleRestarts = 0
                val listeningMs = readyAt?.let { SystemClock.elapsedRealtime() - it } ?: 0L
                rapidSilences = if (listeningMs < 1000) rapidSilences + 1 else 0
                if (rapidSilences >= 4) {
                    close()
                    return@listen end(true, "Speech keeps ending early. Check the microphone and choose Resume.")
                }
            } else failures++
            if (reason == Voice.LANGUAGE || reason == Voice.PERMISSION || failures >= 3 ||
                reason == Voice.UNAVAILABLE && !floating) end(reason == Voice.PERMISSION, reason)
            else scheduleArm(if (floating && reason == Voice.SILENCE && rapidSilences == 0) 65L else 250L * (failures + 1))
        })
    }

    private fun control(text: String): Boolean {
        // Both controls may be embedded in playback. Stop always wins, in either order.
        if (stopToken.containsMatchIn(text)) {
            end(false, "Stopped")
            return true
        }
        if (pauseToken.containsMatchIn(text)) {
            if (floating) pauseBubble() else end(true, "Paused")
            return true
        }
        val command = text.lowercase().replace(Regex("[.,!?]+"), " ").trim()
            .replace(Regex("\\s+"), " ").removePrefix("please ").removeSuffix(" please")
        return when (command) {
            "cancel", "cancel that", "never mind", "nevermind", "mute" -> { end(false, "Stopped"); true }
            else -> false
        }
    }

    // Imperfect echoes can look unrelated. Only a complete request earns another prompt.
    private suspend fun guide(message: String, prompt: Boolean = false) {
        if (floating) bubble?.displayReply(message)
        if (!guidanceGiven) {
            guidanceGiven = true
            return speak(message, prompt)
        }
        action = null
        busy = false
        monitor?.cancel()
        if (ready && !pendingSpeech) announce("Listening")
    }

    private fun readyForNext() {
        action = null
        busy = false
        guidanceGiven = false
        monitor?.cancel()
        if (ready && !pendingSpeech && !held) announce("Listening")
    }

    private suspend fun openFromBubble(command: Command, request: Long, icon: VoiceBubble) {
        fun current() = request == speechRevision && allowed() && ready && !pendingSpeech && icon.available() &&
            (!BuildConfig.SCREEN_CONTROL || (phone != null && PhoneAccess.connected === phone &&
                prefs.getBoolean(PhoneAccess.ENABLED,false)))
        val message = try {
            coroutineScope {
                val destination = async(Dispatchers.IO) { launchers.intent(command) }
                if (!icon.prepare(command)) return@coroutineScope "Launch canceled."
                val intent = destination.await() ?: return@coroutineScope "No unique app found."
                ensureActive()
                if (!current()) return@coroutineScope "Launch canceled."
                (phone ?: context).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                null
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RuntimeException) { "Could not open that app." }
        currentCoroutineContext().ensureActive()
        if (request != speechRevision) return
        if (message == null) readyForNext() else speak(message)
    }

    private suspend fun execute(text: String, request: Long, correcting: Boolean) {
        val device = PhoneCommand.parse(text)
        val icon = bubble
        val route = if (icon != null && phone != null) ScreenRoute.parse(text) else null
        if (route != null && phone != null && icon != null) {
            val failure = phone.route(this,route) {
                request == speechRevision && ready && !pendingSpeech && allowed() && icon.available()
            }
            currentCoroutineContext().ensureActive()
            if (request != speechRevision) return
            if (failure != null) {
                // Never feed the recognizer a spoken activation phrase from our own output.
                icon.displayReply(failure)
            }
            return readyForNext()
        }
        if (device !is PhoneCommand.Confirm && device !is PhoneCommand.Grid &&
            device !is PhoneCommand.Target && device != PhoneCommand.MoveBar)
            phone?.discard(this)
        Calculation.localReply(text)?.let {
            if (it == Calculation.LOCAL_HINT) return guide(it, prompt = true)
            guidanceGiven = false
            return speak(it, prompt = true)
        }
        when (text.trim().trimEnd('.', '?', '!').lowercase()) {
            "clear", "clear calculator" -> return guide(
                "I can’t erase Calculator input. ${CalculatorFailure.RECOVERY}",
                prompt = true)
        }
        if (device == null && PhoneCommand.inAppSearch(text)) {
            return guide("Say search here for, then a short search term.")
        }
        val live = if (floating) LiveRequest.parse(text) else null
        if (live == LiveRequest.Incomplete) return guide("Say the app name and a short search term.")
        if (live != null && phone == null && (live as? LiveRequest.Search)?.app != "Google")
            return guide("In-app search needs Tapwing Control with Phone control enabled.")
        if (icon != null && phone != null) {
            val launch = (device as? PhoneCommand.Launch)?.command as? Command.Open
            val dictation = (device as? PhoneCommand.Type)?.text
            if (live is LiveRequest.Search || launch != null || dictation != null) {
                val failure = phone.live(this,launch?.app,live as? LiveRequest.Search,dictation) {
                    request == speechRevision && ready && !pendingSpeech && allowed() && icon.available()
                }
                currentCoroutineContext().ensureActive()
                if (request != speechRevision) return
                if (failure != null) return guide(failure)
                return readyForNext()
            }
        }
        if (icon != null && text.lowercase().trimEnd('.', '!') in setOf("read that","read it aloud","say that again")) {
            if (lastAnswer.isEmpty()) return guide("There isn't an answer to read yet.")
            return speak(lastAnswer)
        }
        if (icon != null && text.lowercase().trimEnd('.', '!') in setOf("clear answer","hide answer")) {
            lastAnswer = ""
            memory.clear()
            icon.clearReply()
            return readyForNext()
        }
        val question = (device as? PhoneCommand.Ask)?.question ?: text.takeIf {
            floating && device == null && prefs.getBoolean("spokenQuestions",false) &&
                LiveRequest.isQuestion(it) && TaskPlan.parse(it) == null && Calculation.parse(it) == null
        }
        if (question != null) {
            if (!connected || model == null) return guide("Connect ChatGPT and select a model first.")
            guidanceGiven = false
            announce("Asking ChatGPT")
            streaming = true
            val result = try {
                withTimeoutOrNull(25000) {
                    chat.ask(model,question,null,null,if (floating) memory.previous else null,voiceAnswer = true) { partial ->
                        if (floating) handler.post {
                            if (streaming && request == speechRevision && allowed())
                                icon?.displayReply(partial.take(180),stream = true)
                        }
                    }
                } ?: "ChatGPT timed out."
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (issue: ConnectionIssue) {
                return recoveryPrompt(issue)
            } catch (_: Exception) {
                "Could not reach ChatGPT."
            } finally {
                if (request == speechRevision) streaming = false
            }
            currentCoroutineContext().ensureActive()
            if (request == speechRevision && allowed()) {
                if (floating) memory.remember(question,result)
                answer(result.take(180))
            }
            return
        }
        if (icon != null && device == PhoneCommand.MoveBar) {
            icon.move()
            return readyForNext()
        }
        if (icon != null && device is PhoneCommand.Launch && (phone != null || device.command.miniTitle() != null)) {
            return openFromBubble(device.command,request,icon)
        }
        if (device is PhoneCommand.Launch && phone == null && device.command.miniTitle() != null) {
            val opened = try {
                foregroundLaunch(device.command) {
                    request == speechRevision && ready && !pendingSpeech && allowed()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) { false }
            currentCoroutineContext().ensureActive()
            if (request != speechRevision) return
            if (!opened) return guide("Return to Tapwing and check the app name.")
            guidanceGiven = false
            return speak("Opening.")
        }
        if (device != null && phone != null) {
            guidanceGiven = false
            val result = try {
                if (icon != null && device is PhoneCommand.Navigate && !icon.prepare(device)) {
                    return guide("Navigation canceled.")
                }
                phone.runCommand(this,device,fast = floating) {
                    request == speechRevision && ready && !pendingSpeech && allowed()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: RuntimeException) {
                phone.discard(this)
                "The control disappeared. I stopped."
            }
            currentCoroutineContext().ensureActive()
            if (request == speechRevision) {
                if (icon != null && (device is PhoneCommand.Grid || device == PhoneCommand.Numbers)) {
                    icon.displayReply(result)
                    return readyForNext()
                }
                if (floating && result in listOf("Scrolled.","Action requested.","Opening.","Done.","Hidden.")) {
                    readyForNext()
                } else speak(result)
            }
            return
        }
        val calculation = Calculation.parse(text)
        val step = if (calculation == null) TaskPlan.parse(text)?.singleOrNull() else null
        if (calculation != null || step == Step.Time || step == Step.Date) guidanceGiven = false
        val message = try {
            when {
                calculation != null && !BuildConfig.SCREEN_CONTROL -> "Local answer: ${calculation.answer}"
                calculation != null && BuildConfig.SCREEN_CONTROL && prefs.getBoolean("calculator",false) -> {
                    if (connected && model == null) {
                        return recoveryPrompt(ConnectionIssue("Connect ChatGPT and choose a model before calculating."))
                    }
                    val access = calculator ?: CalculatorAccess.connected?.prepare()
                        ?: return speak("Enable Tapwing Calculator access in Android settings.")
                    if (!canPress || request != speechRevision) return speak("Calculation interrupted. Nothing entered.")
                    if (connected && model != null) {
                        announce("Asking ChatGPT")
                        val reply = withTimeoutOrNull(12000) { validate(model, text) }
                            ?: return speak("ChatGPT timed out. Nothing entered.")
                        currentCoroutineContext().ensureActive()
                        if (request != speechRevision) return
                        if (!calculation.authorized(reply)) return speak("The calculation did not match. Nothing entered.")
                    }
                    announce("Checking Calculator")
                    if (!canPress || request != speechRevision) return speak("Calculation interrupted. Nothing entered.")
                    val actual = access(calculation) { canPress && request == speechRevision }
                    "Calculator shows $actual."
                }
                step == Step.Time ->
                    android.text.format.DateFormat.getTimeFormat(context).format(Date())
                step == Step.Date ->
                    java.text.DateFormat.getDateInstance().format(Date())
                calculation != null -> "Allow Calculator in optional access first."
                correcting || text.contains("meant", ignoreCase = true) -> return guide(correction, prompt = true)
                phone != null -> return guide("Try opening an app or numbering its buttons.")
                !BuildConfig.SCREEN_CONTROL && device is PhoneCommand.Launch -> return guide("Return to Tapwing to open an app.")
                !BuildConfig.SCREEN_CONTROL && device != null -> return guide("Tapwing Float can’t control another app’s screen.")
                device != null -> return guide("Turn on Phone control to use this command.")
                else -> return guide("Ask for a calculation, time or date.")
            }
        } catch (failure: CalculatorFailure) {
            if (failure.hint == CalculatorFailure.DRAFT || failure.hint == CalculatorFailure.POSSIBLE_INPUT)
                return speak(failure.hint, prompt = true)
            failure.hint
        } catch (_: TimeoutCancellationException) {
            CalculatorFailure.POSSIBLE_INPUT
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (issue: ConnectionIssue) {
            if (issue.needsSignIn || issue.recovery != null) return recoveryPrompt(issue)
            issue.hint
        } catch (_: Exception) {
            "No result verified. Check Calculator for possible input."
        }
        if (request == speechRevision) answer(message)
    }

    private suspend fun answer(message: String) {
        if (floating) {
            lastAnswer = message
            bubble?.displayReply(message)
            if (!prefs.getBoolean("readAnswers",false)) return readyForNext()
        }
        speak(message)
    }

    private fun finishRecovery(): Boolean {
        val hint = recoveryMessage ?: return false
        if (scope.isActive) {
            close()
            end(true, hint)
        }
        return true
    }

    private suspend fun recoveryPrompt(issue: ConnectionIssue) {
        currentCoroutineContext().ensureActive()
        action = null
        // Pause or Stop may cancel playback without a completion callback.
        recoveryMessage = issue.hint
        // Cancel queued turns, not the recognizer that may still be resolving Stop.
        handler.removeCallbacks(listen)
        recover(issue)
        if (!scope.isActive) return
        announce(issue.hint)
        handler.postDelayed(recoveryDeadline, 15000)
        output.read(issue.hint, ::playbackEnded, ::playbackEnded)
    }

    private fun playbackEnded() {
        if (!scope.isActive) return
        // Keep only the current turn for a pending Stop. Never rearm on recovery.
        if (pendingSpeech) handler.postDelayed(recoveryDeadline, 1000)
        else finishRecovery()
    }

    private suspend fun speak(message: String, prompt: Boolean = false) {
        currentCoroutineContext().ensureActive()
        action = null
        while (pendingSpeech) delay(25)
        if (held) return
        if (!allowed()) return end(true, "Access ended")
        announce(message)
        bubble?.displayReply(message)
        handler.postDelayed(readTimeout, 15000)
        lastReadback = words(message)
        val reader = output
        fun read(done: () -> Unit, failed: () -> Unit) {
            if (reader is Voice && message.any { it in 'अ'..'ॿ' })
                reader.readIn(java.util.Locale.forLanguageTag("hi-IN"),message,done,failed)
            else reader.read(message,done,failed)
        }
        read({
            if (!pendingSpeech) monitor?.cancel()
            handler.removeCallbacks(readTimeout)
            if (prompt) {
                // The recognizer is already armed. Accept the answer immediately after the prompt.
                busy = false
                if (ready && !pendingSpeech) announce("Listening")
                return@read
            }
            // Keep the recognizer alive until any overlapping Stop has a final result.
            scope.launch {
                delay(if (floating) 80 else 350)
                if (held) return@launch
                while (pendingSpeech) delay(25)
                monitor?.cancel()
                busy = false
                if (ready) announce("Listening")
            }
        }, {
            if (!scope.isActive) return@read
            if (bubble != null) {
                handler.removeCallbacks(readTimeout)
                readyForNext()
                bubble?.displayReply(message)
            } else if (output.readbackMuted) {
                handler.removeCallbacks(readTimeout)
                handler.removeCallbacks(listen)
                recoveryMessage = "$message ${Voice.MUTED}"
                playbackEnded()
            } else end(false, "$message Offline readback unavailable.")
        })
    }

    fun close() {
        if (!scope.isActive) return
        ++armGeneration
        supersede()
        scope.cancel()
        memory.clear()
        lastAnswer = ""
        bubble?.close()
        bubble = null
        phone?.detach(this)
        handler.removeCallbacksAndMessages(null)
        if (input is Voice) input.close() else input.stop()
        if (output is Voice) output.close() else output.stop()
        // Binder cleanup can block; neither speech stream should depend on it.
        ops.stopWatchingMode(micChanges)
        if (Build.VERSION.SDK_INT >= 29) audio.unregisterAudioRecordingCallback(recordings)
        screenOff.close()
    }
}
