package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.AppOpsManager
import io.github.sundaram2021.tapwing.core.Display
import io.github.sundaram2021.tapwing.core.dispatchKey
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.ResultReceiver
import android.os.SystemClock
import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import io.github.sundaram2021.tapwing.cloud.Recovery
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Isolated emulator only. Exercise the real service but never open a microphone. */
internal fun checkListeningNotification(activity: Activity) {
    check(android.os.Build.MODEL.contains("sdk", ignoreCase = true) && ListeningService.available(activity))
    val manager = activity.getSystemService(NotificationManager::class.java)
    val events = LinkedBlockingQueue<Pair<Int,Bundle?>>()
    val owner = object : ResultReceiver(null) {
        override fun onReceiveResult(code: Int, data: Bundle?) {
            events.offer(code to data)
        }
    }
    fun notification() = manager.activeNotifications.singleOrNull { it.id == 43 }?.notification
    fun awaitTitle(title: String): Notification {
        val end = SystemClock.elapsedRealtime() + 5000
        do {
            val note = notification()
            if (note != null && note.extras.getCharSequence(Notification.EXTRA_TITLE) == title) {
                check(note.actions.single().title == "Stop")
                return note
            }
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < end)
        error("Missing notification: $title")
    }
    val service = Intent(activity,ListeningService::class.java).putExtra(ListeningService.CALLBACK,owner)
    check(notification() == null)
    try {
        for (ready in listOf(false,true)) {
            activity.startForegroundService(service)
            val started = checkNotNull(events.poll(5,TimeUnit.SECONDS))
            check(started.first == ListeningService.STARTED)
            @Suppress("DEPRECATION")
            val signal = checkNotNull(started.second?.getParcelable<ResultReceiver>(ListeningService.CALLBACK))
            var note = awaitTitle("Tapwing • Starting voice")
            if (ready) {
                signal.send(ListeningService.READY,null)
                note = awaitTitle("Tapwing • Hands-free session")
                repeat(2) {
                    SystemClock.sleep(1000)
                    signal.send(ListeningService.WAITING,null)
                    awaitTitle("Tapwing • Between voice requests")
                    signal.send(ListeningService.STARTING,null)
                    awaitTitle("Tapwing • Starting voice")
                    signal.send(ListeningService.READY,null)
                    note = awaitTitle("Tapwing • Hands-free session")
                }
            }
            note.actions.single().actionIntent.send()
            check(events.poll(5,TimeUnit.SECONDS)?.first == ListeningService.ENDED)
            signal.send(ListeningService.READY,null)
            SystemClock.sleep(500)
            check(notification() == null)
        }
    } finally {
        activity.stopService(service)
        activity.runOnUiThread { activity.finish() }
    }
}

internal class SpeechFixtureActivity : MainActivity() {
    var supported = false
    var listeners = 0
    val started = java.util.concurrent.CountDownLatch(1)
    val input = ControlledSpeech()
    val direct = ControlledSpeech()
    var granted = false
    var requested: Int? = null
    override fun hasMicPermission() = granted
    override fun askForMic(code: Int) { requested = code }
    var releasedProbes = 0
    var pendingSupport: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    var beforeDispatch: (() -> Unit)? = null
    override fun directInput(): DirectTurn = object : DirectTurn, StartupSpeech by direct {
        private var checked = false
        override suspend fun languageInstalled(): Boolean {
            check(!checked)
            probes++
            if (stallProbe) kotlinx.coroutines.awaitCancellation()
            checked = pendingSupport?.await() ?: (packInstalled || supportsCommandLocale(emptyList(), Voice.commandLocale))
            return checked
        }
        override var onReady: () -> Unit
            get() = direct.onReady
            set(value) {
                direct.onReady = value
                beforeDispatch?.invoke()
            }
        override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
            check(checked && granted)
            checked = false
            direct.listen(partial, final, failed)
        }
        override fun close() {
            checked = false
            releasedProbes++
        }
    }
    var packInstalled = false
    var stallProbe = false
    var probes = 0
    override fun hasLocalSpeech() = supported
    override fun handsFreeInput(): StartupSpeech {
        listeners++
        started.countDown()
        return input
    }
}

internal class ControlledSpeech : StartupSpeech {
    override var onSpeech: () -> Unit = {}
    override var onReady: () -> Unit = {}
    lateinit var failed: (String) -> Unit
    lateinit var partial: (String) -> Unit
    lateinit var final: (String) -> Unit
    override var readbackMuted = false
    lateinit var finishReading: () -> Unit
    val reading = java.util.concurrent.CountDownLatch(1)
    val spoken = LinkedBlockingQueue<String>()
    var stopped = false
    var starts = 0
    var deferReady = false

    override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
        this.failed = failed
        this.partial = partial
        this.final = final
        starts++
        if (!deferReady) onReady()
    }

    override fun read(text: String, done: () -> Unit, failed: () -> Unit) {
        finishReading = { if (readbackMuted) failed() else done() }
        spoken.add(text)
        reading.countDown()
    }

    override fun stop() { stopped = true }
}

/** Synthetic transcripts and stalled playback. Does not establish physical mic release. */
internal fun android.app.Instrumentation.checkInterruptions(activity: Activity) {
    check(android.os.Build.MODEL.contains("sdk", ignoreCase = true) && ListeningService.available(activity))
    val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
    check(prefs.all.isEmpty())
    val network = io.github.sundaram2021.tapwing.cloud.Transport()
    val vault = io.github.sundaram2021.tapwing.auth.Vault(activity, testOnly = true)
    val chat = io.github.sundaram2021.tapwing.cloud.ChatPlan(
        io.github.sundaram2021.tapwing.auth.ChatLogin(vault, network), network)
    try {
        prefs.edit().putBoolean("enabled",true).putBoolean("cross",true).putBoolean("calculator",true).putBoolean("paused",false).apply()
        for (partialStop in listOf(false, true)) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val calls = mutableListOf<String>()
            lateinit var session: HandsFree
            var ended = ""
            runOnMainSync {
                session = HandsFree(activity, chat, null, {}, { _, reason ->
                    ended = reason
                    session.close()
                }, input, output, calculator = { task, allowed ->
                    check(allowed())
                    calls.add(task.expression)
                    task.answer
                })
                session.start()
                input.final("help")
            }
            try {
                val guidance = checkNotNull(output.spoken.poll(3, TimeUnit.SECONDS))
                runOnMainSync { output.finishReading() }
                for (echo in listOf(guidance, "ask for calculation time or date", "unrelated noise", "I meant seven")) {
                    SystemClock.sleep(550)
                    runOnMainSync { input.final(echo) }
                }
                SystemClock.sleep(550)
                runOnMainSync {
                    check(output.spoken.isEmpty() && calls.isEmpty())
                    input.final("18 times 7")
                }
                repeat(2) { turn ->
                    check(output.spoken.poll(3, TimeUnit.SECONDS) == "Calculator shows 126.")
                    if (turn == 0) {
                        runOnMainSync { output.finishReading() }
                        SystemClock.sleep(550)
                        runOnMainSync { input.final("18 times 7") }
                    }
                }
                runOnMainSync {
                    input.partial("calculator shows")
                    if (partialStop) input.partial("126STOP!") else input.final("calculator shows 126 stop")
                    check(ended == "Stopped" && input.stopped && output.stopped)
                    output.finishReading()
                    input.final("18 times 8")
                }
                SystemClock.sleep(450)
                runOnMainSync {
                    check(input.starts == 8 && calls == listOf("18*7", "18*7") && output.spoken.isEmpty())
                }
            } finally { runOnMainSync { session.close() } }
        }
        prefs.edit().putBoolean("cloud", true).apply()
        run {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            lateinit var session: HandsFree
            var cleanups = 0
            var endings = 0
            val slow = object : android.content.ContextWrapper(activity) {
                override fun unregisterReceiver(receiver: android.content.BroadcastReceiver) {
                    cleanups++
                    check(input.stopped && output.stopped && !session.canPress)
                    SystemClock.sleep(300)
                    super.unregisterReceiver(receiver)
                }
            }
            runOnMainSync {
                session = HandsFree(slow, chat, null, {}, { _, _ -> endings++ }, input, output)
                session.start()
                input.failed(Voice.SILENCE)
                session.screenOff.onReceive(slow, Intent(Intent.ACTION_SCREEN_OFF))
                input.final("18 times 7")
                session.start()
                session.close()
            }
            waitForIdleSync()
            check(cleanups == 1 && endings == 1 && input.starts == 1 && output.spoken.isEmpty())
        }
        for (case in listOf("rapid", "quiet", "stop")) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val endings = LinkedBlockingQueue<Boolean>()
            lateinit var session: HandsFree
            runOnMainSync {
                session = HandsFree(activity, chat, null, {}, { pause, _ -> session.close(); endings.add(pause) }, input, output)
                session.start()
            }
            try {
                repeat(4) { index ->
                    if (case == "quiet" && index == 2) SystemClock.sleep(1100)
                    runOnMainSync {
                        check(input.starts == index + 1)
                        if (case == "stop" && index == 3) input.final("Stop")
                        else input.failed(Voice.SILENCE)
                        input.onReady()
                        input.final("18 times 7")
                        check(!session.canPress)
                    }
                    SystemClock.sleep(350)
                }
                runOnMainSync {
                    if (case == "quiet") {
                        check(input.starts == 5 && !input.stopped && endings.isEmpty())
                    } else {
                        check(input.starts == 4 && input.stopped && endings.single() == (case == "rapid"))
                    }
                    check(output.spoken.isEmpty())
                }
            } finally { runOnMainSync { session.close() } }
        }
        for (phase in listOf("partial", "onset", "queued", "idle")) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val blocked = java.util.concurrent.atomic.AtomicBoolean()
            val sampled = java.util.concurrent.CountDownLatch(1)
            val context = object : android.content.ContextWrapper(activity) {
                override fun checkSelfPermission(permission: String): Int {
                    if (permission == android.Manifest.permission.RECORD_AUDIO && blocked.get()) {
                        sampled.countDown()
                        return android.content.pm.PackageManager.PERMISSION_DENIED
                    }
                    return super.checkSelfPermission(permission)
                }
            }
            val endings = LinkedBlockingQueue<Boolean>()
            var validations = 0
            var calculations = 0
            lateinit var session: HandsFree
            runOnMainSync {
                session = HandsFree(context, chat, io.github.sundaram2021.tapwing.cloud.Model("test", "test"),
                    {}, { pause, _ -> session.close(); endings.add(pause) }, input, output,
                    validate = { _, _ -> validations++; "CALCULATE 18*7" },
                    calculator = { task, _ -> calculations++; task.answer })
                session.start()
                when (phase) {
                    "partial" -> input.partial("18 times")
                    "onset" -> input.onSpeech()
                    "queued" -> input.failed(Voice.SILENCE)
                }
                if (phase == "partial" || phase == "onset") {
                    blocked.set(true)
                    check(sampled.await(1, TimeUnit.SECONDS))
                    blocked.set(false)
                } else {
                    session.screenOff.onReceive(context, Intent(android.media.AudioManager.ACTION_MICROPHONE_MUTE_CHANGED))
                }
                input.final("18 times 7")
                input.failed(Voice.SILENCE)
            }
            try {
                check(endings.poll(2, TimeUnit.SECONDS) == true)
                SystemClock.sleep(350)
                runOnMainSync {
                    check(input.stopped && output.stopped && input.starts == 1 && endings.isEmpty())
                    check(validations == 0 && calculations == 0 && output.spoken.isEmpty())
                }
            } finally { runOnMainSync { session.close() } }
        }
        if (CalculatorAccess.connected == null) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            var asked = false
            lateinit var missing: HandsFree
            runOnMainSync {
                missing = HandsFree(activity, chat, io.github.sundaram2021.tapwing.cloud.Model("test", "test"),
                    {}, { _, _ -> missing.close() }, input, output,
                    validate = { _, _ -> asked = true; error("Unexpected cloud call") })
                missing.start()
                input.final("18 times 7")
            }
            try {
                check(output.spoken.poll(3, TimeUnit.SECONDS)?.contains("Enable Tapwing Calculator") == true)
                check(!asked)
            } finally { runOnMainSync { missing.close() } }
        }
        prefs.edit().putBoolean("cloud", false).apply()
        for (stop in listOf(false, true)) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val endings = LinkedBlockingQueue<Pair<Boolean, String>>()
            var calculations = 0
            lateinit var session: HandsFree
            runOnMainSync {
                session = HandsFree(activity, chat, null, {}, { pause, hint ->
                    session.close()
                    endings.add(pause to hint)
                }, input, output, calculator = { task, _ -> calculations++; task.answer })
                session.start()
                input.final("18 times 7")
            }
            try {
                check(output.spoken.poll(3, TimeUnit.SECONDS) == "Calculator shows 126.")
                runOnMainSync {
                    if (stop) input.onSpeech()
                    output.readbackMuted = true
                    output.finishReading()
                    if (stop) input.final("Stop")
                }
                val expected = if (stop) false to "Stopped" else true to "Calculator shows 126. ${Voice.MUTED}"
                check(endings.poll(2, TimeUnit.SECONDS) == expected)
                SystemClock.sleep(450)
                runOnMainSync {
                    check(input.stopped && output.stopped && input.starts == 2)
                    check(calculations == 1 && output.spoken.isEmpty() && endings.isEmpty())
                }
            } finally { runOnMainSync { session.close() } }
        }
        val failures = mapOf("expired" to Recovery.INVALID_GRANT, "rejected" to Recovery.CHANGE_MODEL,
            "usage" to Recovery.USAGE_LIMIT, "temporary" to Recovery.RETRY_LATER)
        for (control in listOf("none", "Pause", "Stop", "unfinished", "replacement", "queued", "shutdown"))
            for (mode in listOf("local", "missing") + failures.keys) {
            if (mode == "local" && control != "none") continue
            if (control == "queued" && mode !in failures) continue
            if (control == "shutdown" && mode != "expired") continue
            if (control in listOf("unfinished", "replacement") && mode != "missing") continue
            prefs.edit().putBoolean("cloud", mode != "local").apply()
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            var calls = 0
            var clicks = 0
            val recovery = mutableListOf<Recovery?>()
            val endings = LinkedBlockingQueue<Boolean>()
            lateinit var session: HandsFree
            runOnMainSync {
                val model = if (mode !in listOf("local", "missing")) io.github.sundaram2021.tapwing.cloud.Model("test", "test") else null
                session = HandsFree(activity, chat, model, {}, { value, _ ->
                    endings.add(value)
                    session.close()
                }, input, output,
                    validate = { _, _ ->
                        calls++
                        if (control == "queued" || control == "shutdown") input.failed(Voice.SILENCE)
                        throw when (mode) {
                            "rejected" -> ConnectionIssue("Change ChatGPT model", recovery = Recovery.CHANGE_MODEL)
                            "usage" -> ConnectionIssue("ChatGPT usage", recovery = Recovery.USAGE_LIMIT)
                            "temporary" -> ConnectionIssue("ChatGPT unavailable", recovery = Recovery.RETRY_LATER)
                            else -> ConnectionIssue("Reconnect ChatGPT", true, Recovery.INVALID_GRANT)
                        }
                    },
                    calculator = { task, _ -> clicks++; task.answer },
                    recover = { recovery.add(it.recovery) })
                session.start()
                input.final("18 times 7")
            }
            try {
                val reply = checkNotNull(output.spoken.poll(3, TimeUnit.SECONDS))
                if (control == "queued") {
                    SystemClock.sleep(400)
                    runOnMainSync { check(input.starts == 2 && endings.isEmpty() && !input.stopped) }
                }
                runOnMainSync {
                    if (control == "Pause") input.final("Pause")
                    if (control in listOf("Stop", "unfinished", "replacement")) input.onSpeech()
                    output.finishReading()
                    if (control in listOf("Stop", "unfinished", "replacement")) {
                        check(endings.isEmpty() && !input.stopped && !session.canPress)
                    } else if (mode != "local") check(input.stopped)
                }
                if (control == "Stop" || control == "replacement") {
                    SystemClock.sleep(150)
                    runOnMainSync { input.final(if (control == "Stop") "Stop" else "18 times 8") }
                }
                if (mode != "local") check(endings.poll(2, TimeUnit.SECONDS) == (control != "Stop"))
                if (control == "shutdown") {
                    runOnMainSync { input.failed(Voice.SILENCE) }
                    SystemClock.sleep(400)
                }
                if (control == "Stop" || control == "unfinished") SystemClock.sleep(200)
                runOnMainSync {
                    if (mode != "local") {
                        check(input.stopped && output.stopped && !session.canPress && input.starts == 2)
                        check(endings.isEmpty())
                    }
                    check(calls == if (mode in listOf("local", "missing")) 0 else 1)
                    check(clicks == if (mode == "local") 1 else 0)
                    check(if (mode == "local") recovery.isEmpty() else recovery.single() == failures[mode])
                    check(if (mode == "local") reply == "Calculator shows 126." else "ChatGPT" in reply)
                }
            } finally { runOnMainSync { session.close() } }
        }
        for (phase in listOf("validation", "readback", "permission", "regrant", "dispatch", "quickWake", "wakeAtDispatch")) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val waiting = LinkedBlockingQueue<kotlin.coroutines.Continuation<String>>()
            val clicks = LinkedBlockingQueue<String>()
            var paused: Boolean? = null
            var callbacks = 0
            lateinit var session: HandsFree
            fun quickWake() {
                check(!session.checkAccess(false))
                check(!session.checkAccess(true))
            }
            fun micChanged() = session.micChanges.onOpChanged(AppOpsManager.OPSTR_RECORD_AUDIO, activity.packageName)
            runOnMainSync {
                session = HandsFree(activity, chat, io.github.sundaram2021.tapwing.cloud.Model("test", "test"),
                    {}, { pause, _ -> paused = pause; session.close() }, input, output,
                    validate = { _, _ -> kotlin.coroutines.suspendCoroutine { waiting.add(it) } },
                    calculator = { task, allowed ->
                        callbacks++
                        val display = Display(1, "", null)
                        dispatchKey(display, { "1" }, {
                            if (phase == "dispatch") micChanged() else if (phase == "wakeAtDispatch") quickWake()
                            display
                        }, allowed, { clicks.add(it) })
                        task.answer
                    })
                session.start()
                if (phase == "readback") input.final("Tell me the time") else input.final("18 times 7")
            }
            try {
                val late = if (phase == "readback") {
                    check(output.reading.await(3, TimeUnit.SECONDS))
                    null
                } else checkNotNull(waiting.poll(3, TimeUnit.SECONDS))
                runOnMainSync {
                    when (phase) {
                        "permission" -> input.failed(Voice.PERMISSION)
                        "quickWake" -> quickWake()
                        "dispatch", "wakeAtDispatch" -> late!!.resumeWith(Result.success("CALCULATE 18*7"))
                        "regrant" -> { micChanged(); micChanged() }
                        else -> session.screenOff.onReceive(activity, Intent(Intent.ACTION_SCREEN_OFF))
                    }
                }
                waitForIdleSync()
                runOnMainSync {
                    check(paused == true && input.stopped && output.stopped && !session.canPress)
                    check(callbacks == if (phase in listOf("dispatch", "wakeAtDispatch")) 1 else 0)
                }
                SystemClock.sleep(100)
                runOnMainSync {
                    session.screenOff.onReceive(activity, Intent(Intent.ACTION_SCREEN_ON))
                    if (phase !in listOf("dispatch", "wakeAtDispatch")) late?.resumeWith(Result.success("CALCULATE 18*7"))
                    if (phase == "readback") output.finishReading()
                }
                SystemClock.sleep(550)
                runOnMainSync { check(input.starts == 2 && clicks.isEmpty() && !session.canPress) }
            } finally { runOnMainSync { session.close() } }
        }
        for (phrase in listOf("cancel please", "never mind", "no I meant eight", "18 times 8", "no match", "no eight")) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            val waiting = LinkedBlockingQueue<kotlin.coroutines.Continuation<String>>()
            val clicks = LinkedBlockingQueue<String>()
            lateinit var session: HandsFree
            runOnMainSync {
                session = HandsFree(activity, chat, io.github.sundaram2021.tapwing.cloud.Model("test", "test"),
                    {}, { _, _ -> session.close() }, input, output,
                    validate = { _, text ->
                        if (text == "18 times 8") "CALCULATE 18*8"
                        else kotlin.coroutines.suspendCoroutine { waiting.add(it) }
                    },
                    calculator = { task, allowed ->
                        check(allowed())
                        clicks.add(task.expression)
                        task.answer
                    })
                session.start()
                input.final("18 times 7")
            }
            try {
                val stale = checkNotNull(waiting.poll(3, TimeUnit.SECONDS))
                runOnMainSync {
                    if (phrase == "no I meant eight") input.partial("no")
                    if (phrase == "no match") {
                        input.onSpeech()
                        input.failed(Voice.SILENCE)
                    } else input.final(phrase)
                }
                if (phrase == "18 times 8" || phrase.startsWith("no")) {
                    check(output.reading.await(3, TimeUnit.SECONDS))
                } else check(input.stopped)
                // Even a non-cooperative callback arriving after rearm cannot launch the old request.
                runOnMainSync { stale.resumeWith(Result.success("CALCULATE 18*7")) }
                waitForIdleSync()
                check(clicks.toList() == if (phrase == "18 times 8") listOf("18*8") else emptyList<String>())
                if (phrase.startsWith("no")) {
                    check(output.spoken.remove().contains("full calculation"))
                    runOnMainSync {
                        output.finishReading()
                        input.onSpeech()
                        input.final("18 times 8")
                    }
                    check(output.spoken.poll(3, TimeUnit.SECONDS) == "Calculator shows 144.")
                    check(clicks.toList() == listOf("18*8"))
                }
            } finally {
                runOnMainSync { session.close() }
            }
        }
        for (command in listOf("Stop", "Pause", "Mute", "126pause", "pause 126 stop", "stop 126 pause")) {
            val input = ControlledSpeech()
            val output = ControlledSpeech()
            lateinit var session: HandsFree
            var paused: Boolean? = null
            runOnMainSync {
                session = HandsFree(activity, chat, null, {}, { pause, _ ->
                    paused = pause
                    session.close()
                }, input, output)
                session.start()
                input.final("Tell me the time")
            }
            try {
                check(output.reading.await(3, TimeUnit.SECONDS))
                runOnMainSync {
                    check(session.canPress)
                    input.onSpeech()
                    check(!session.canPress)
                    output.finishReading()
                }
                SystemClock.sleep(450)
                runOnMainSync {
                    check(!session.canPress && !input.stopped && input.starts == 2)
                    if (command == "Stop" || command.startsWith("pause ")) input.final(command) else input.partial(command)
                }
                check(paused == (command == "Pause" || command == "126pause") && input.stopped && output.stopped)
                SystemClock.sleep(450)
                check(input.starts == 2)
            } finally {
                runOnMainSync { session.close() }
            }
        }
    } finally {
        prefs.edit().clear().commit()
    }
}
