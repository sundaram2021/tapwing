package io.github.sundaram2021.tapwing

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.sundaram2021.tapwing.cloud.*
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import java.util.Date

/** Main-thread session. Speech input and output have independent cancellation generations. */
class HandsFree(
    private val context: Context,
    private val chat: ChatPlan,
    private val model: Model?,
    private val status: (String) -> Unit,
    private val end: (Boolean, String) -> Unit,
    private val input: StartupSpeech = Voice(context),
    private val output: Speech = Voice(context)
) {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val prefs = context.getSharedPreferences("voice-setup", Context.MODE_PRIVATE)
    private var busy = false
    private var failures = 0
    private var ready = false
    private val timeout = Runnable { end(false, "Speech timed out. Try again.") }
    private val listen = Runnable { arm() }

    private fun allowed() = scope.isActive && ListeningService.available(context) &&
        prefs.getBoolean("enabled", false) && prefs.getBoolean("cross", false) &&
        !prefs.getBoolean("paused", true) && (model == null || prefs.getBoolean("cloud", false))

    fun start() {
        input.onReady = {
            ready = true
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, 30000)
            if (!busy) status("Listening")
        }
        arm()
    }

    private fun arm() {
        if (!allowed()) return end(false, "Access ended")
        ready = false
        handler.postDelayed(timeout, 6000)
        input.listen({ control(it) }, { phrase ->
            ready = false
            handler.removeCallbacks(timeout)
            failures = 0
            if (control(phrase)) return@listen
            if (!busy) {
                busy = true
                status("Starting voice controls")
                scope.launch {
                    // Do not begin a new action until interruption is armed.
                    withTimeoutOrNull(6500) { while (!ready) delay(25) }
                    if (!ready || !allowed()) return@launch end(false, "Voice controls unavailable")
                    execute(phrase)
                }
            }
            handler.postDelayed(listen, 100)
        }, { reason ->
            ready = false
            handler.removeCallbacks(timeout)
            if (reason == Voice.SILENCE) failures = 0 else failures++
            if (reason == Voice.LANGUAGE || reason == Voice.PERMISSION || failures >= 3) end(false, reason)
            else handler.postDelayed(listen, 250L * (failures + 1))
        })
    }

    private fun control(text: String): Boolean {
        val command = text.trim().trimEnd('.', '!', '?').lowercase()
        return when (command) {
            "stop", "stop listening", "cancel", "mute" -> { end(false, "Stopped"); true }
            "pause", "pause listening" -> { end(true, "Paused"); true }
            else -> false
        }
    }

    private suspend fun execute(text: String) {
        val calculation = Calculation.parse(text)
        val step = if (calculation == null) TaskPlan.parse(text)?.singleOrNull() else null
        val message = try {
            when {
                calculation != null && prefs.getBoolean("calculator",false) -> {
                    val access = CalculatorAccess.connected ?: return speak("Enable Tapwing Calculator access in Android settings.")
                    if (model != null) {
                        status("Asking ChatGPT")
                        val reply = withTimeout(12000) { chat.ask(model, text, null, null, null, calculator = true) {} }
                        if (!calculation.authorized(reply)) return speak("The calculation did not match. Nothing entered.")
                    }
                    status("Checking Calculator")
                    val actual = access.run(calculation) { ready && allowed() && prefs.getBoolean("calculator",false) }
                    "Calculator shows $actual."
                }
                step == Step.Time ->
                    android.text.format.DateFormat.getTimeFormat(context).format(Date())
                step == Step.Date ->
                    java.text.DateFormat.getDateInstance().format(Date())
                calculation != null -> "Allow Calculator in optional access first."
                else -> "Ask for a calculation, time or date."
            }
        } catch (_: TimeoutCancellationException) {
            "Timed out. No result verified."
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (issue: ConnectionIssue) {
            issue.hint
        } catch (_: Exception) {
            "No verified result. Check Calculator before trying again."
        }
        speak(message)
    }

    private fun speak(message: String) {
        if (!allowed()) return end(false, "Access ended")
        status(message)
        handler.postDelayed({ end(false, "Readback timed out") }, 15000)
        output.read(message, {
            // Discard any transcript spanning playback, including delayed echoes.
            input.stop()
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({
                busy = false
                arm()
            }, 350)
        }, { end(false, "$message Offline readback unavailable.") })
    }

    fun close() {
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        if (input is Voice) input.close() else input.stop()
        if (output is Voice) output.close() else output.stop()
    }
}
