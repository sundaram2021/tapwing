package io.github.sundaram2021.tapwing

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.widget.EditText
import android.widget.TextView
import io.github.sundaram2021.tapwing.auth.ChatLogin
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import io.github.sundaram2021.tapwing.cloud.Transport
import io.github.sundaram2021.tapwing.cloud.Recovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.json.JSONObject
import java.io.File
import io.github.sundaram2021.tapwing.core.*
import java.util.Random
import kotlin.math.roundToInt

/** Run on a clean test emulator. No accounts, recording, external apps, or network access. */
class DeviceChecks : Instrumentation() {
    private val resumedEditors = java.util.concurrent.LinkedBlockingQueue<Activity>()

    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        if (activity is PosterActivity) resumedEditors.offer(activity)
    }

    private var phoneOnly = false
    private var barOnly = false
    private var consentPhase: String? = null
    private var volumeTimeout = false
    private var calculatorOnly = false
    private var missingCalculator = false
    private var recoverCalculator = false
    private var missingPack = false
    private var keyboardOnly = false
    private var notificationOnly = false
    private var switchTimeout = false
    private var droppedSelect = false

    override fun newActivity(cl: ClassLoader, className: String, intent: Intent): Activity {
        if ((notificationOnly || missingPack || switchTimeout || phoneOnly) && className == MainActivity::class.java.name)
            return SpeechFixtureActivity().apply { supported = missingPack || phoneOnly }
        return super.newActivity(cl, className, intent)
    }

    override fun onCreate(arguments: Bundle?) {
        phoneOnly = arguments?.getString("phoneOnly") == "true"
        barOnly = arguments?.getString("barOnly") == "true"
        consentPhase = arguments?.getString("consentPhase")
        volumeTimeout = arguments?.getString("volumeTimeout") == "true"
        calculatorOnly = arguments?.getString("calculatorOnly") == "true"
        recoverCalculator = arguments?.getString("recoverCalculator") == "true"
        missingCalculator = arguments?.getString("missingCalculator") == "true"
        missingPack = arguments?.getString("missingPack") == "true"
        keyboardOnly = arguments?.getString("keyboardOnly") == "true"
        droppedSelect = arguments?.getString("droppedSelect") == "true"
        switchTimeout = arguments?.getString("switchTimeout") == "true"
        notificationOnly = arguments?.getString("notificationOnly") == "true"
        super.onCreate(arguments)
        argumentsForPreview = arguments?.getString("preview") == "true"
        calendarFixture = arguments?.getString("calendarFixture")
        sandboxChanges = arguments?.getString("deviceChanges") == "true"
        start()
    }

    private fun View.items(): List<View> = listOf(this) + if (this is ViewGroup) {
        (0 until childCount).flatMap { getChildAt(it).items() }
    } else emptyList()

    @android.annotation.TargetApi(29)
    private fun clickDialog(label: String) {
        val timeout = SystemClock.elapsedRealtime() + 30000
        while (SystemClock.elapsedRealtime() < timeout) {
            var clicked = false
            runOnMainSync {
                val control = android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .asReversed().flatMap { it.items() }.filterIsInstance<TextView>()
                    .firstOrNull { it.isShown && it.text.toString().equals(label,true) }
                    ?: return@runOnMainSync
                // AlertDialog list rows are labels. The parent ListView owns their click.
                val list = control.parent as? android.widget.ListView
                clicked = if (list != null) {
                    val pos = list.getPositionForView(control)
                    pos >= 0 && list.performItemClick(control,pos,list.getItemIdAtPosition(pos))
                } else control.performClick()
            }
            if (clicked) {
                waitForIdleSync()
                return
            }
            SystemClock.sleep(200)
        }
        error("Missing dialog action $label")
    }

    // Synthetic callbacks only: never open a browser or exchange a code.
    private fun checkBrowserReturn(vault: Vault) = runBlocking {
        val login = ChatLogin(vault, Transport())
        val host = InetAddress.getByName("127.0.0.1")
        suspend fun checkReturn(query: String, returning: String, message: String?) {
            ServerSocket(0, 2, host).use { server ->
                val result = async(Dispatchers.IO) {
                    withTimeout(10000) {
                        try {
                            login.accept(server, "expected", returning)
                            null
                        } catch (e: ConnectionIssue) { e.hint }
                    }
                }
                fun send(params: String) = Socket(host, server.localPort).use { socket ->
                    socket.soTimeout = 5000
                    val request = "GET /auth/callback?$params HTTP/1.1\r\nHost: 127.0.0.1:${server.localPort}\r\n\r\n"
                    socket.getOutputStream().write(request.toByteArray())
                    socket.getInputStream().bufferedReader().readText()
                }
                check(send("state=old&error=access_denied").isEmpty())
                val reply = send("state=expected&$query")
                val failure = result.await()
                if (message == null) {
                    check(failure == null && reply.contains("Response received"))
                } else {
                    check(failure != null && failure.contains(message) && reply.endsWith(failure))
                }
            }
        }
        checkReturn("error=access_denied", "", "declined")
        checkReturn("code=sample", "", "Incomplete")
        checkReturn("client_id=new&code=sample", "known", "mismatched")
        checkReturn("client_id=new&code=sample", "", null)
        checkReturn("code=sample", "known", null)
    }

    private fun roundTrip() {
        val editor = startActivitySync(Intent(targetContext,SelectionProbeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SelectionProbeActivity
        val monitor = addMonitor(SelectionActivity::class.java.name, null, false)
        runOnMainSync { editor.sendSelection() }
        val target = checkNotNull(waitForMonitorWithTimeout(monitor,30000))
        waitForIdleSync()
        fun tap(label: String) {
            var found = false
            runOnMainSync {
                val match = target.window.decorView.items().filterIsInstance<TextView>()
                    .firstOrNull { it.text.toString() == label && it.isShown }
                found = match?.performClick() == true
            }
            check(found) { "Missing control $label" }
            waitForIdleSync()
        }
        // The selection resembles an app command. Opening the selection must never execute it.
        tap("Edit on device")
        clickDialog("Clean up spaces")
        tap("Replace selection")
        check(editor.returned.count == 1L)
        clickDialog("Replace")
        check(editor.returned.await(30,java.util.concurrent.TimeUnit.SECONDS))
        check(editor.replacement == "open Camera")
        runOnMainSync { editor.finish() }
    }

    @android.annotation.TargetApi(29)
    private fun posterRoundTrip() {
        val home = startActivitySync(Intent(targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT,"Title: Hill Walk\n2028-03-04 06:30\nLocation: North Park"))
        waitForIdleSync()
        fun awaitEditor() = checkNotNull(resumedEditors.poll(30, java.util.concurrent.TimeUnit.SECONDS))
        runOnMainSync {
            val views = home.window.decorView.items()
            views.filterIsInstance<EditText>().single().setText("Turn this chat into a poster")
            views.first { it.contentDescription == "Send command" }.performClick()
        }
        var editor = awaitEditor()
        waitForIdleSync()
        fun fields() = editor.window.decorView.items().filterIsInstance<EditText>()
        fun field(hint: String) = fields().first { it.hint.toString() == hint }
        fun control(name: String) = editor.window.decorView.items().first { it.contentDescription == name }
        fun command(text: String) {
            field("Ask Tapwing").setText(text)
            control("Submit command").performClick()
        }
        fun hasLabel(label: String) = editor.window.decorView.items().filterIsInstance<TextView>()
            .any { it.text.toString().contains(label) }
        fun verify(block: () -> Unit) {
            var failure: Throwable? = null
            runOnMainSync { failure = runCatching(block).exceptionOrNull() }
            failure?.let { throw it }
            waitForIdleSync()
        }
        verify {
            check(field("Poster title").text.toString() == "Hill Walk")
            check(field("Location").text.toString() == "North Park")
            command("Make the title bigger")
            check(hasLabel("Title size · 112"))
            command("And yellow")
            check(hasLabel("Title · yellow"))
            command("Where do I change the font?")
            check(hasLabel("Tap Aa"))
            command("Add this to my calendar and draft a reply")
        }
        clickDialog("Cancel")
        verify {
            check(hasLabel("Calendar not opened"))
            check(field("Draft a reply").text.contains("Hill Walk"))
            field("Draft a reply").setText("My own caption")
            field("Poster title").setText("Edited walk")
        }
        // Opt-in only on an isolated emulator with no Calendar or a disposable test handler.
        calendarFixture?.let { fixture ->
            verify {
                resumedEditors.clear()
                command("Add this to my calendar")
            }
            clickDialog("Open Calendar")
            if (fixture != "missing") editor = awaitEditor()
            verify {
                check(hasLabel(if (fixture == "missing") "Couldn’t open Calendar" else "Calendar save unverified"))
                check(field("Poster title").text.toString() == "Edited walk")
                check(field("Draft a reply").text.toString() == "My own caption")
            }
        }
        verify {
            resumedEditors.clear()
            editor.recreate()
        }
        editor = awaitEditor()
        waitForIdleSync()
        verify {
            check(field("Draft a reply").text.toString() == "My own caption")
            check(field("Poster title").text.toString() == "Edited walk")
            command("Make the title smaller")
            check(hasLabel("Title size · 96"))
            control("Take over and choose where to share").performClick()
        }
        clickDialog("Cancel")
        for (result in listOf(Activity.RESULT_CANCELED, Activity.RESULT_OK)) {
            val chooser = addMonitor(android.content.IntentFilter(Intent.ACTION_CHOOSER),
                ActivityResult(result, null), true)
            try {
                verify { control("Take over and choose where to share").performClick() }
                clickDialog("Take over")
                val deadline = SystemClock.elapsedRealtime() + 30000
                while (chooser.hits == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100)
                check(chooser.hits == 1)
                waitForIdleSync()
                verify {
                    check(hasLabel("Your draft is still here. Tapwing can’t confirm sending."))
                    check(field("Draft a reply").text.toString() == "My own caption")
                    check(field("Poster title").text.toString() == "Edited walk")
                }
            } finally {
                removeMonitor(chooser)
            }
        }
        verify {
            check(!editor.isFinishing)
            control("Close poster editor").performClick()
        }
        // The chooser can close before the previous window has focus again.
        val returned = SystemClock.elapsedRealtime() + 8000
        var ready = false
        while (!ready && SystemClock.elapsedRealtime() < returned) {
            runOnMainSync { ready = home.hasWindowFocus() && home.window.decorView.isShown }
            if (!ready) SystemClock.sleep(60)
        }
        check(ready) { "Poster closed without restoring the main window" }
        verify {
            home.window.decorView.items().first { it.contentDescription == "Tapwing tools and sign-in" }.performClick()
            check(home.window.decorView.items().filterIsInstance<TextView>().any {
                it.isShown && it.text.startsWith("Title: Hill Walk")
            }) { "Shared note missing after closing recreated editor" }
            home.finish()
        }
    }

    // Disposable offline emulator, no account. Run restart in a second instrumentation process.
    @android.annotation.TargetApi(29)
    private fun checkRevocation(activity: MainActivity, phase: String, results: Bundle) {
        check(Frames.link(targetContext) == Link.OFFLINE)
        val prefs = targetContext.getSharedPreferences("voice-setup",Activity.MODE_PRIVATE)
        check(prefs.getBoolean("enabled",false) && prefs.getBoolean("paused",false))
        check(listOf("cloud","calendar","calculator","cross","voiceWrites").none { prefs.getBoolean(it,false) })
        val root = activity.window.decorView
        fun main(block: () -> Unit) {
            var error: Throwable? = null
            runOnMainSync { error = runCatching(block).exceptionOrNull() }
            error?.let { throw it }
            waitForIdleSync()
        }
        fun blocked() = main {
            val field = root.items().filterIsInstance<EditText>().single()
            field.setText("Explain synthetic sample 123")
            field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND)
            check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text == "Enable ChatGPT in setup" })
        }
        val fake = io.github.sundaram2021.tapwing.cloud.Model("fixture","Synthetic")
        if (phase == "revoke") {
            try {
                check(prefs.edit().putBoolean("cloud",true).commit())
                main {
                    activity.selectModel(fake)
                    activity.toggleMute()
                    activity.configureAccess(true,false)
                }
                clickDialog("ChatGPT: send questions and recent context to OpenAI. Connected arithmetic sends only the request.")
                clickDialog("Continue")
                check(!prefs.getBoolean("cloud",true))
                main {
                    check(root.items().any { it.isShown && !it.isEnabled && it.contentDescription == "Resume" })
                    check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text == "Open tools and Unmute to resume" })
                }
                blocked()
                main { activity.toggleMute() }
                blocked()
            } finally {
                if (prefs.getBoolean("cloud",false)) prefs.edit().putBoolean("cloud",false).commit()
            }
        } else {
            check(phase == "restart" && !prefs.getBoolean("cloud",true))
            main { activity.selectModel(fake) }
            blocked()
        }
        results.putInt("pid",android.os.Process.myPid())
        results.putString("consent_$phase","PASS")
        main { activity.finish() }
    }

    override fun onStart() {
        val results = Bundle()
        try {
            if (volumeTimeout) {
                checkTasks(results,volumeTimeout = true)
                results.putString("status","PASS")
                finish(Activity.RESULT_OK,results)
                return
            }
            if (sandboxChanges) {
                checkDeviceChanges(targetContext, results)
                results.putString("status", "PASS")
                finish(Activity.RESULT_OK, results)
                return
            }
            val intent = Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (keyboardOnly) intent.action = Intent.ACTION_MAIN
            val activity = startActivitySync(intent)
            waitForIdleSync()
            if (phoneOnly) {
                checkPhone(activity,results)
                results.putString("status","PASS")
                finish(Activity.RESULT_OK,results)
                return
            }
            if (keyboardOnly) {
                checkKeyboardSetup(activity as MainActivity, results)
                finish(Activity.RESULT_OK, results)
                return
            }
            if (calculatorOnly) {
                check(android.os.Build.MODEL.contains("sdk", ignoreCase = true))
                val prefs = targetContext.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
                check(prefs.all.isEmpty())
                try {
                    val start = SystemClock.elapsedRealtime()
                    var ready = false
                    while (SystemClock.elapsedRealtime() - start < 10000) {
                        runOnMainSync { ready = CalculatorAccess.connected != null && activity.hasWindowFocus() }
                        if (ready) break
                        SystemClock.sleep(100)
                    }
                    check(ready) { "Enable Calculator access after instrumentation starts" }
                    if (recoverCalculator) {
                        checkCalculatorRecovery(activity, results)
                        finish(Activity.RESULT_OK, results)
                        return
                    }
                    val root = activity.window.decorView
                    val before = SystemClock.elapsedRealtime()
                    runOnMainSync {
                        prefs.edit().putBoolean("calculator", true).apply()
                        root.items().filterIsInstance<EditText>().single().setText("Calculate 18 times 7")
                        root.items().single { it.contentDescription == "Send command" }.performClick()
                    }
                    val expected = if (missingCalculator) CalculatorFailure.MISSING else "Calculator shows 126."
                    var verified = false
                    while (!verified && SystemClock.elapsedRealtime() - before < 18000) {
                        SystemClock.sleep(50)
                        runOnMainSync {
                            verified = root.items().filterIsInstance<TextView>().any { it.text.toString() == expected }
                        }
                    }
                    check(verified) { "Expected: $expected" }
                    if (missingCalculator) {
                        checkMissingCalculator(activity)
                        results.putString("missing_calculator_typed_and_voice_no_validation", "PASS")
                    } else results.putLong("typed_calculator_ms", SystemClock.elapsedRealtime() - before)
                    results.putString("status", "PASS")
                } finally {
                    prefs.edit().clear().commit()
                    runOnMainSync { activity.finish() }
                }
                finish(Activity.RESULT_OK, results)
                return
            }
            if (switchTimeout) {
                check(Frames.link(targetContext) == Link.OFFLINE)
                checkDelayedStop(activity as SpeechFixtureActivity)
                results.putString(if (droppedSelect) "fresh_scan_after_dropped_select" else "delayed_switch_stop", "PASS")
                finish(Activity.RESULT_OK, results)
                return
            }
            if (notificationOnly) {
                check(Frames.link(targetContext) == Link.OFFLINE)
                checkInterruptions(activity)
                results.putString("simulated_readback_interruptions","PASS")
                results.putString("brief_screen_off_and_permission_loss", "PASS")
                val prefs = targetContext.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
                prefs.edit().putBoolean("enabled", true).apply()
                try {
                    runOnMainSync {
                        val home = activity as MainActivity
                        prefs.edit().putBoolean("cloud", true).apply()
                        val root = home.window.decorView
                        root.items().filterIsInstance<EditText>().single().setText("18 times 7")
                        root.items().single { it.contentDescription == "Send command" }.performClick()
                        fun hasAction(label: String) = root.items().filterIsInstance<TextView>().any {
                            it.text == label && it.isShown && it.isFocusable && it.isEnabled
                        }
                        check(hasAction("Connect ChatGPT"))
                        home.selectModel(io.github.sundaram2021.tapwing.cloud.Model("rejected","Synthetic"))
                        home.recoverConnection(ConnectionIssue("Model unavailable", recovery = Recovery.CHANGE_MODEL))
                        check(hasAction("Refresh models"))
                        home.recoverConnection(ConnectionIssue("Usage limit", recovery = Recovery.USAGE_LIMIT))
                        check(hasAction("Check usage"))
                        home.voiceRecovery(ConnectionIssue("Temporary failure", recovery = Recovery.RETRY_LATER))
                        home.pauseHandsFree()
                        check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text == "Temporary failure" })
                        home.voiceRecovery(ConnectionIssue("Expired", true))
                        home.pauseHandsFree()
                        check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text == "Expired" })
                        check(hasAction("Reconnect ChatGPT"))
                        check(prefs.getBoolean("cloud", false))
                        home.useLocalMode()
                        check(!prefs.getBoolean("cloud", true))
                        home.requireSetup("Access revoked")
                        val controls = activity.window.decorView.items()
                        check(controls.any { it.contentDescription == "Resume" && it.isShown && it.isFocusable && it.isEnabled })
                        controls.single { it.contentDescription == "Stop" }.performClick()
                        check(controls.none { it.contentDescription == "Resume" && it.isShown })
                    }
                    results.putString("accessible_resume_and_terminal_stop", "PASS")
                    results.putString("connected_recovery_and_explicit_local", "PASS")
                } finally { prefs.edit().clear().commit() }
                checkPermissionPause(activity as SpeechFixtureActivity)
                results.putString("pause_during_permission", "PASS")
                checkDirectCancellation(activity)
                results.putString("direct_stop_around_dispatch", "PASS")
                checkRepeatedRetry(activity)
                results.putString("single_recovery_listener", "PASS")
                checkListeningNotification(activity)
                results.putString("notification_ready_stop","PASS")
                finish(Activity.RESULT_OK,results)
                return
            }
            consentPhase?.let {
                check(android.os.Build.VERSION.SDK_INT >= 29)
                checkRevocation(activity as MainActivity,it,results)
                results.putString("status","PASS")
                finish(Activity.RESULT_OK,results)
                return
            }
            if (barOnly) {
                runOnMainSync { checkPanel(activity) }
                checkInlineGuide(activity)
                results.putString("bar", "PASS")
                finish(Activity.RESULT_OK, results)
                return
            }
            val root = activity.window.decorView
            if (argumentsForPreview) runOnMainSync {
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                targetContext.openFileOutput("home.png", 0).use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
            val checks = runCatching {
                val failures = mutableListOf<String>()
                runOnMainSync {
                    runCatching {
                        fun find(title: String) = root.items().filterIsInstance<TextView>().first { it.text.toString() == title }
                        check(find("Sign in with ChatGPT").isShown && find("Hands-free").isShown)
                        check(find("Phone control").isShown && find("Voice commands").isShown)
                        check(root.items().single { it.contentDescription == "Speak" }.isShown)
                        root.items().single { it.contentDescription == "Tapwing tools and sign-in" }.performClick()
                        val signIns = root.items().filterIsInstance<TextView>().filter {
                            it.isShown && it.isClickable && (it.text.startsWith("Sign in") || it.text.startsWith("Continue with"))
                        }
                        check(signIns.single().text.toString() == "Sign in with ChatGPT")
                        results.putString("chatgpt_only", "PASS")
                        check(find("Hands-free").isShown)
                        check(root.items().none { it is ScreenPreview })
                        check(root.items().filterIsInstance<TextView>().none { it.text.toString() == "Current task" })
                        val editor = root.items().filterIsInstance<EditText>().single()
                        editor.setText("Tell me the time")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(editor.text.isEmpty())
                        check(root.items().filterIsInstance<TextView>().none { it.isShown && it.text == "Review" })
                    }.exceptionOrNull()?.let { failures.add(it.stackTraceToString()) }
                }
                check(failures.isEmpty()) { failures.first() }
                if (android.os.Build.VERSION.SDK_INT >= 29 && Frames.link(targetContext) == Link.OFFLINE) {
                    runOnMainSync {
                        root.items().single { it.contentDescription == "Tapwing tools and sign-in" }.performClick()
                        root.items().filterIsInstance<TextView>().first {
                            it.isShown && it.text == "Sign in with ChatGPT"
                        }.performClick()
                    }
                    clickDialog("Continue")
                    runOnMainSync {
                        fun button(name: String) = root.items().filterIsInstance<TextView>().first {
                            it.isShown && it.text.toString() == name
                        }
                        button("Retry").performClick()
                        check(button("Retry").isShown)
                        check(root.items().filterIsInstance<TextView>().any {
                            it.isShown && it.text.startsWith("You’re offline")
                        })
                        root.items().filterIsInstance<EditText>().single().setText("Tell me the time")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(root.items().filterIsInstance<EditText>().single().text.isEmpty())
                    }
                    results.putString("offline_sign_in_retry", "PASS")
                }
                val pm = targetContext.packageManager
                val calculator = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                val launcher = pm.queryIntentActivities(calculator, 0).singleOrNull()?.activityInfo
                val shortcut = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
                if (launcher?.exported == true && shortcut.resolveActivity(pm) == null) {
                    val command = checkNotNull(Commands.parse("open calculator"))
                    val launch = checkNotNull(AndroidActions(targetContext).intent(command))
                    check(launch.component == android.content.ComponentName(launcher.packageName, launcher.name))
                    results.putString("calculator_launcher", "PASS")
                }
                val commands = listOf("open Camera","Wi-Fi settings","timer 3 minutes","alarm 8:05 am","maps New York")
                repeat(100) { Commands.parse(commands[it % commands.size]) }
                val samples = LongArray(1000) {
                    val before = SystemClock.elapsedRealtimeNanos()
                    checkNotNull(Commands.parse(commands[it % commands.size]))
                    SystemClock.elapsedRealtimeNanos() - before
                }.sorted()
                results.putString("parser_us", "median=${samples[500]/1000} p95=${samples[949]/1000}")
                val limit = FrameBudget.forDevice(true,Link.CONSTRAINED)
                val image = Bitmap.createBitmap(576,300, Bitmap.Config.RGB_565)
                val random = Random(0L)
                val row = IntArray(image.width)
                for (y in 0 until image.height) {
                    for (i in row.indices) row[i] = random.nextInt() or 0xff000000.toInt()
                    image.setPixels(row,0,row.size,0,y,row.size,1)
                }
                val bytes = Frames.encode(image,limit)
                image.recycle()
                check(bytes.size <= limit.maxBytes)
                results.putInt("constrained_jpeg_bytes",bytes.size)
                results.putString("heap_mib",(Runtime.getRuntime().maxMemory()/1048576).toString())
                val vault = Vault(targetContext, testOnly = true)
                try {
                    val registered = vault.registration()
                    val id = registered.getString("host")
                    val updated = JSONObject().put("host",id).put("access","test-marker-do-not-store-unencrypted")
                    vault.saveIfCurrent(registered,updated)
                    check(Vault(targetContext,true).read().getString("access") == updated.getString("access"))
                    val disk = File(targetContext.noBackupFilesDir,"test-connection").readBytes()
                    check(!String(disk).contains(updated.getString("access")))
                    check(runCatching { vault.saveIfCurrent(registered, updated) }.isFailure)
                } finally {
                    vault.forget()
                }
                check(vault.read().length() == 0)
                results.putString("keystore","PASS")
                checkBrowserReturn(vault)
                results.putString("local_browser_return", "PASS")
                runOnMainSync { checkPanel(activity) }
                checkInlineGuide(activity)
                results.putString("panel", "PASS")
                checkPointer(activity)
                results.putString("short_preview","PASS")
                results.putString("action_pointer", "PASS")
                checkPosterFiles(targetContext,results,argumentsForPreview)
            }
            runOnMainSync { activity.finish() }
            checks.getOrThrow()
            checkTasks(results)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                posterRoundTrip()
                results.putString("poster_workflow","PASS")
                roundTrip()
                results.putString("selection","PASS")
            } else results.putString("selection","SKIPPED - requires API 29")
            results.putString("status","PASS")
            finish(Activity.RESULT_OK,results)
        } catch (error: Throwable) {
            results.putString("status","FAIL")
            results.putString("error",error.stackTraceToString().take(2000))
            finish(Activity.RESULT_CANCELED,results)
        }
    }

    private fun checkCalculatorRecovery(activity: Activity, results: Bundle) {
        check(Frames.link(activity) == Link.OFFLINE)
        val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
        prefs.edit().putBoolean("enabled", true).putBoolean("cross", true)
            .putBoolean("calculator", true).putBoolean("paused", false).apply()
        val network = Transport()
        val chat = io.github.sundaram2021.tapwing.cloud.ChatPlan(ChatLogin(Vault(activity, testOnly = true), network), network)
        val service = checkNotNull(CalculatorAccess.connected)
        fun formula() = service.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(
            "com.android.calculator2:id/formula")?.singleOrNull()?.text?.toString()?.replace("×", "*")
        fun awaitFixture(marker: String, expected: String) {
            android.util.Log.i("DraftFixture", marker)
            repeat(100) {
                if (formula().orEmpty() == expected && service.rootInActiveWindow?.packageName == "com.android.calculator2") return
                SystemClock.sleep(100)
            }
            error("Missing external fixture step: $marker")
        }
        for (prefix in listOf("1", "18*", "94+")) {
            if (prefix == "94+") {
                awaitFixture("seed", prefix)
            }
            var calls = 0
            val stopped = java.util.concurrent.CountDownLatch(1)
            var input = ControlledSpeech()
            var output = ControlledSpeech()
            lateinit var session: HandsFree
            var injected = false
            fun start() {
                session = HandsFree(activity, chat, null, {}, { _, _ ->
                    session.close()
                    stopped.countDown()
                }, input, output, calculator = { task, allowed ->
                    calls++
                    service.prepare()(task) {
                        if (!injected && android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
                            prefix != "94+" && formula() == prefix) {
                            injected = true
                            input.final(if (prefix == "1") "18 times 8" else "Stop")
                        }
                        allowed()
                    }
                })
                session.start()
            }
            fun expect(part: String) {
                val text = output.spoken.poll(18, java.util.concurrent.TimeUnit.SECONDS)
                check(text?.contains(part) == true) { "Expected $part, got $text" }
            }
            try {
                runOnMainSync { start(); input.final("18 times 7") }
                if (prefix == "18*") {
                    check(stopped.await(15, java.util.concurrent.TimeUnit.SECONDS))
                    runOnMainSync { input.final("Clear") }
                    SystemClock.sleep(500)
                    check(input.stopped && output.spoken.isEmpty() && formula() == prefix)
                    runOnMainSync {
                        input = ControlledSpeech()
                        output = ControlledSpeech()
                        start()
                        input.final("Clear")
                    }
                }
                expect(CalculatorFailure.RECOVERY)
                check((injected || prefix == "94+") && formula() == prefix)
                val before = calls
                runOnMainSync { output.finishReading(); input.final("Locally, three plus two") }
                expect("Local answer: 5. Not verified in Calculator.")
                check(calls == before && formula() == prefix)
                results.putString("preserved_$prefix", "PASS")
                runOnMainSync { output.finishReading() }
                awaitFixture("resolve ${prefix.length}", "")
                check(calls == before)
                if (prefix == "94+") {
                    runOnMainSync { input.final("18 times 7") }
                    expect("Calculator shows 126.")
                    results.putString("fresh_verified_request", "PASS")
                }
            } finally { runOnMainSync { session.close() } }
        }
        results.putString("status", "PASS")
    }

    private fun checkMissingCalculator(activity: Activity) {
        check(Frames.link(activity) == Link.OFFLINE)
        val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
        prefs.edit().putBoolean("enabled", true).putBoolean("cross", true)
            .putBoolean("paused", false).putBoolean("cloud", true).apply()
        val network = Transport()
        val chat = io.github.sundaram2021.tapwing.cloud.ChatPlan(ChatLogin(Vault(activity, testOnly = true), network), network)
        val input = ControlledSpeech()
        val output = ControlledSpeech()
        var asked = false
        lateinit var session: HandsFree
        runOnMainSync {
            session = HandsFree(activity, chat, io.github.sundaram2021.tapwing.cloud.Model("test", "test"),
                {}, { _, _ -> session.close() }, input, output,
                validate = { _, _ -> asked = true; error("Unexpected cloud call") })
            session.start()
            input.final("Calculate eighteen times seven")
        }
        try {
            check(output.spoken.poll(5, java.util.concurrent.TimeUnit.SECONDS) == CalculatorFailure.MISSING)
            check(!asked)
        } finally { runOnMainSync { session.close() } }
    }

    private fun checkDelayedStop(activity: SpeechFixtureActivity) {
        val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
        val root = activity.window.decorView
        fun control(name: String) = root.items().single { it.contentDescription == name }
        fun bounds(view: View) = android.graphics.Rect().also { check(view.getGlobalVisibleRect(it)) }
        val scanner = uiAutomation
        scanner.serviceInfo = scanner.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun scanTargets(): List<android.view.accessibility.AccessibilityNodeInfo> {
            waitForIdleSync()
            scanner.waitForIdle(200, 5000)
            val window = checkNotNull(scanner.rootInActiveWindow)
            check(window.packageName == activity.packageName)
            fun scan(node: android.view.accessibility.AccessibilityNodeInfo): List<android.view.accessibility.AccessibilityNodeInfo> =
                listOf(node) + (0 until node.childCount).flatMap { node.getChild(it)?.let(::scan).orEmpty() }
            val visible = scan(window).filter { it.isVisibleToUser && it.isEnabled }
            check(visible.none { it.isEditable })
            return visible.filter { it.isClickable || it.isLongClickable || it.isScrollable }
        }
        fun scanDirect(target: String = "Stop") = scanTargets().let { targets ->
            val names = targets.map { it.contentDescription?.toString() ?: it.text?.toString() }
            check(names.size == 2 && names.toSet() == setOf("Stop", "Mute")) { "Direct scan: $names" }
            targets.single { it.contentDescription == target && it.isClickable }
        }
        fun scanDismiss() {
            val targets = scanTargets()
            val dismiss = targets.single { it.text?.toString() == "Listening ended. Dismiss" }
            check(targets.single { it !== dismiss }.contentDescription == "Stop")
            check(dismiss.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        }
        check(prefs.all.isEmpty())
        prefs.edit().putBoolean("enabled", true).putBoolean("cross", true).apply()
        try {
            runOnMainSync {
                activity.supported = true
                activity.packInstalled = true
                activity.granted = true
                activity.resumeVoice()
            }
            check(activity.started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            SystemClock.sleep(26000)
            lateinit var stop: View
            lateinit var before: android.graphics.Rect
            runOnMainSync {
                stop = control("Stop")
                before = bounds(stop)
                check(!activity.input.stopped && stop.requestFocusFromTouch())
            }
            SystemClock.sleep(5000)
            runOnMainSync {
                check(activity.input.stopped && ListeningService.active == null)
                check(!control("Speak").isShown)
                check(root.items().filterIsInstance<TextView>().any {
                    it.isShown && it.text.startsWith("Listening ended") &&
                        it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE
                })
            }
            SystemClock.sleep(6000)
            runOnMainSync {
                check(stop === control("Stop") && stop.hasFocus() && bounds(stop) == before)
                val click = android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                if (droppedSelect) {
                    // No click reaches the app. Scan the newly exposed cue instead.
                    stop.clearFocus()
                    check(!control("Speak").isShown)
                    val dismiss = root.items().filterIsInstance<TextView>().single {
                        it.isShown && it.text == "Listening ended. Dismiss"
                    }
                    check(dismiss.isFocusable && dismiss.isClickable)
                } else check(stop.performAccessibilityAction(click, null))
            }
            if (droppedSelect) scanDismiss()
            waitForIdleSync()
            runOnMainSync {
                check(!android.graphics.Rect.intersects(before, bounds(control("Speak"))))
                check(activity.listeners == 1 && activity.input.starts == 1 && activity.direct.starts == 0)
                check(activity.probes == 0 && activity.requested == null && ListeningService.active == null)
                activity.pendingSupport = kotlinx.coroutines.CompletableDeferred()
                activity.direct.deferReady = true
                check(control("Speak").performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
            }
            scanDirect()
            runOnMainSync {
                check(activity.direct.starts == 0)
                check(activity.pendingSupport!!.complete(true))
                activity.pendingSupport = null
            }
            scanDirect()
            runOnMainSync {
                check(activity.probes == 1 && activity.direct.starts == 1 && activity.listeners == 1)
                activity.direct.deferReady = false
                activity.direct.onReady()
            }
            scanDirect()
            val direct = activity.direct
            SystemClock.sleep(20000)
            runOnMainSync {
                check(!direct.stopped)
                if (droppedSelect) {
                    direct.onReady()
                    direct.partial("18 times")
                }
            }
            SystemClock.sleep(11000)
            runOnMainSync {
                check(direct.stopped && direct.starts == 1 && !control("Speak").isShown)
                direct.onReady()
                direct.final("Pause")
                direct.failed(Voice.SILENCE)
                val dismiss = root.items().filterIsInstance<TextView>().single {
                    it.isShown && it.text == "Listening ended. Dismiss"
                }
                check(dismiss.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE)
            }
            scanDismiss()
            waitForIdleSync()
            runOnMainSync {
                check(direct.starts == 1 && activity.listeners == 1 && ListeningService.active == null)
                check(control("Speak").isShown && control("Speak").performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
            }
            waitForIdleSync()
            if (droppedSelect) {
                check(scanDirect().performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                waitForIdleSync()
            }
            runOnMainSync {
                check(direct.starts == 2)
                if (!droppedSelect) direct.final("Stop")
                check(control("Speak").isShown && !control("Stop").isShown)
                check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == "Stopped" })
                activity.pauseHandsFree()
                root.items().filterIsInstance<EditText>().single().setText("Change the volume")
                check(control("Send command").performClick())
                check(control("Resume").isShown && control("Speak").performClick())
            }
            check(scanDirect("Mute").performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            waitForIdleSync()
            runOnMainSync {
                direct.final("18 times 7")
                check(direct.starts == 3 && !control("Speak").isShown)
                check(control("Resume").isShown && !control("Resume").isEnabled)
                check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == "Muted. What percentage?" })
                check(control("Tapwing tools and sign-in").performClick())
                check(control("Unmute").performClick())
                check(direct.starts == 3 && control("Speak").isShown)
            }
        } finally {
            runOnMainSync { activity.finish() }
            prefs.edit().clear().commit()
        }
    }

    private fun checkPermissionPause(activity: SpeechFixtureActivity) {
        runOnMainSync {
            activity.supported = true
            activity.packInstalled = true
            for (pause in listOf("before grant", "after grant", "none")) {
                activity.granted = false
                activity.requested = null
                activity.retrySpeech(false)
                check(activity.probes == activity.releasedProbes)
                val code = checkNotNull(activity.requested)
                callActivityOnPause(activity)
                if (pause == "before grant") activity.pauseHandsFree()
                activity.granted = true
                activity.onRequestPermissionsResult(code, arrayOf(android.Manifest.permission.RECORD_AUDIO),
                    intArrayOf(android.content.pm.PackageManager.PERMISSION_GRANTED))
                if (pause == "after grant") activity.pauseHandsFree()
                check(activity.direct.starts == 0)
                callActivityOnResume(activity)
                check(activity.direct.starts == if (pause == "none") 1 else 0)
            }
            activity.pauseHandsFree()
            activity.supported = false
        }
    }

    private fun checkDirectCancellation(activity: SpeechFixtureActivity) {
        val root = activity.window.decorView
        val input = activity.direct
        val initial = input.starts
        fun click(label: String) {
            val button = root.items().single { it.contentDescription == label && it.isShown }
            check(button.isEnabled && button.performClick())
        }
        fun stopped() {
            check(root.items().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == "Stopped" })
            check(root.items().none { it.contentDescription == "Stop" && it.isShown })
            check(activity.requested == null && ListeningService.active == null)
        }
        runOnMainSync {
            activity.supported = true
            activity.requested = null
            activity.beforeDispatch = { click("Stop") }
            activity.retrySpeech(false)
            activity.beforeDispatch = null
            check(input.starts == initial) { "Canceled while installing callbacks but dispatched listen" }
            stopped()

            val support = kotlinx.coroutines.CompletableDeferred<Boolean>()
            activity.pendingSupport = support
            click("Speak")
            click("Stop")
            support.complete(true)
            activity.pendingSupport = null
        }
        waitForIdleSync()
        runOnMainSync {
            stopped()
            check(input.starts == initial && activity.releasedProbes == activity.probes)
            input.deferReady = true
            click("Speak")
            check(input.starts == initial + 1)
            click("Stop")
            stopped()
        }
        SystemClock.sleep(1415)
        runOnMainSync {
            input.onReady()
            input.partial("18 times")
            input.final("18 times 7")
            input.failed(Voice.UNAVAILABLE)
            stopped()
            check(input.starts == initial + 1)
            input.deferReady = false
            activity.supported = false
        }
    }

    private fun checkRepeatedRetry(activity: SpeechFixtureActivity) {
        val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
        val root = activity.window.decorView
        fun setupVisible() = root.items().filterIsInstance<TextView>().any { it.isShown && it.text == "Speech setup" }
        fun repeatStarts() {
            repeat(3) {
                activity.resumeVoice()
                activity.retrySpeech(true)
                activity.retrySpeech(false)
            }
        }
        try {
            prefs.edit().putBoolean("enabled", true).putBoolean("cross", true).apply()
            runOnMainSync {
                activity.resumeVoice()
                check(setupVisible())
                activity.supported = true
                activity.retrySpeech(true)
                repeatStarts()
                check(!setupVisible())
            }
            check(activity.started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            runOnMainSync {
                repeatStarts()
                check(!setupVisible() && activity.listeners == 1 && activity.input.starts == 1)
                activity.input.final("calculator shows 126 pause")
                check(activity.input.stopped && prefs.getBoolean("paused", false))
            }
            val stale = activity.input.final
            SystemClock.sleep(500)
            runOnMainSync {
                check(activity.input.starts == 1 && ListeningService.active == null)
                val resume = root.items().single { it.contentDescription == "Resume" && it.isShown }
                check(resume.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null))
            }
            val deadline = SystemClock.elapsedRealtime() + 5000
            var resumed = false
            while (!resumed && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50)
                runOnMainSync { resumed = activity.input.starts == 2 }
            }
            check(resumed)
            runOnMainSync { stale("18 times 8") }
            SystemClock.sleep(500)
            runOnMainSync {
                check(activity.listeners == 2 && activity.input.starts == 2 && !prefs.getBoolean("paused", true))
                activity.input.failed(Voice.LANGUAGE)
                check(setupVisible() && activity.input.stopped)
            }
        } finally {
            runOnMainSync { activity.pauseHandsFree() }
            prefs.edit().clear().commit()
        }
    }

    private fun checkKeyboardSetup(activity: MainActivity, results: Bundle) {
        check(android.os.Build.MODEL.contains("sdk", ignoreCase = true))
        val prefs = activity.getSharedPreferences("voice-setup", Activity.MODE_PRIVATE)
        check(prefs.all.isEmpty())
        fun key(code: Int) {
            sendKeyDownUpSync(code)
            waitForIdleSync()
        }
        fun waitForFocus(expected: Boolean) {
            val until = SystemClock.elapsedRealtime() + 5000
            do {
                var matches = false
                runOnMainSync { matches = activity.hasWindowFocus() == expected }
                if (matches) return
                SystemClock.sleep(50)
            } while (SystemClock.elapsedRealtime() < until)
            error("Speech setup focus never changed to $expected")
        }
        fun focus(label: String) {
            repeat(12) {
                var found = false
                runOnMainSync {
                    val focused = activity.currentFocus
                    found = (focused as? TextView)?.text?.toString() == label || focused?.contentDescription == label
                }
                if (found) return
                key(KeyEvent.KEYCODE_TAB)
            }
            error("Cannot reach $label by Tab")
        }
        try {
            focus("Use offline")
            key(KeyEvent.KEYCODE_ENTER)
            key(KeyEvent.KEYCODE_TAB)
            key(KeyEvent.KEYCODE_ENTER)
            check(prefs.contains("enabled") && prefs.all.values.none { it == true }) { "Unexpected setup: ${prefs.all.keys}" }
            results.putString("keyboard_offline_setup", "PASS")
            if (missingPack || !activity.hasLocalSpeech()) {
                val permission = android.Manifest.permission.RECORD_AUDIO
                check(activity.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_DENIED)
                focus("Speak")
                key(KeyEvent.KEYCODE_ENTER)
                focus("Speech setup")
                key(KeyEvent.KEYCODE_ENTER)
                waitForFocus(false)
                key(KeyEvent.KEYCODE_BACK)
                waitForFocus(true)
                runOnMainSync { activity.retrySpeech(false) }
                focus("Speech setup")
                check(activity.hasWindowFocus() && ListeningService.active == null)
                check(prefs.all.values.none { it == true })
                check(activity.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_DENIED)
                if (missingPack) {
                    check((activity as SpeechFixtureActivity).probes == 2 && activity.listeners == 0)
                    check(activity.requested == null && activity.direct.starts == 0)
                    results.putString("direct_speak_without_pack", "PASS")
                    runOnMainSync {
                        activity.stallProbe = true
                        activity.retrySpeech(false)
                    }
                    android.os.SystemClock.sleep(3500)
                    focus("Retry speech")
                    runOnMainSync {
                        check(activity.window.decorView.items().filterIsInstance<TextView>().any {
                            it.isShown && it.text.startsWith("Speech check timed out")
                        })
                        check(activity.probes == 3 && activity.requested == null && activity.direct.starts == 0)
                        activity.stallProbe = false
                    }
                    key(KeyEvent.KEYCODE_ENTER)
                    focus("Speech setup")
                    check(activity.probes == 4 && activity.requested == null && activity.direct.starts == 0)
                    check(activity.releasedProbes == 4)
                    runOnMainSync {
                        activity.stallProbe = true
                        activity.retrySpeech(false)
                        activity.pauseHandsFree()
                    }
                    waitForIdleSync()
                    check(activity.probes == 5 && activity.releasedProbes == 5)
                    check(activity.requested == null && activity.direct.starts == 0)
                    results.putString("manual_retry_after_timeout", "PASS")
                } else results.putString("direct_speak_without_provider", "PASS")
            }
            val input = ControlledSpeech()
            runOnMainSync {
                activity.dictate(input)
                input.failed(Voice.LANGUAGE)
            }
            focus("Speech setup")
            key(KeyEvent.KEYCODE_ENTER)
            waitForFocus(false)
            check(input.starts == 1)
            key(KeyEvent.KEYCODE_BACK)
            waitForFocus(true)
            check(input.starts == 1 && !prefs.getBoolean("cloud", false))
            results.putString("missing_language_setup", "PASS")
        } finally {
            prefs.edit().clear().commit()
        }
    }

    private fun checkMini(activity: Activity) {
        val density = activity.resources.displayMetrics.density
        fun snapshot(view: View, name: String, width: Int, height: Int) {
            fun spec(n: Int) = View.MeasureSpec.makeMeasureSpec((n * density).roundToInt(),View.MeasureSpec.EXACTLY)
            view.measure(spec(width),spec(height))
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            if (!argumentsForPreview) return
            val bitmap = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            if (name == "mini") {
                val label = view.items().filterIsInstance<TextView>().single { it.text.toString() == "Google Search" }
                val rect = android.graphics.Rect()
                label.getDrawingRect(rect)
                (view as ViewGroup).offsetDescendantRectToMyCoords(label,rect)
                rect.inset(label.paddingLeft,label.paddingTop)
                check(!rect.isEmpty && rect.left >= 0 && rect.right <= bitmap.width)
                val pixels = IntArray(rect.width() * rect.height())
                bitmap.getPixels(pixels,0,rect.width(),rect.left,rect.top,rect.width(),rect.height())
                // Require both a blue pill and white glyphs, not just a populated TextView.
                check(pixels.count { android.graphics.Color.red(it) > 180 } > 12 &&
                    pixels.any { it == 0xff164ccb.toInt() }) { "Empty mini status label" }
            }
            targetContext.openFileOutput("$name.png",0).use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
        val query = "Delhi 🚆 Jaipur + C++ & café"
        val cmd = Command.Search(query)
        val sent = mutableListOf<Command>()
        var stopped = false
        fun newStage() = MiniLaunch(activity,cmd,{ stopped = true },{ sent.add(it) })
        val stage = newStage()
        val field = stage.items().filterIsInstance<EditText>().single()
        val submit = stage.items().filterIsInstance<android.widget.ImageButton>().single()
        check(field.text.isEmpty())
        submit.performClick()
        check(sent.isEmpty())
        for (ms in 120..310 step 5) {
            stage.renderAt(ms)
            check(field.text.lastOrNull()?.isHighSurrogate() != true)
        }
        stage.renderAt(260)
        snapshot(stage,"pointer",340,370)
        stage.renderAt(500)
        check(field.text.toString() == query)
        submit.performClick()
        submit.performClick()
        check(sent.single() == cmd)
        val uri = checkNotNull(AndroidActions(activity).intent(sent.single())?.data)
        check(uri.scheme == "https" && uri.host == "www.google.com" && uri.path == "/search")
        check(uri.queryParameterNames == setOf("q") && uri.getQueryParameter("q") == query)
        val canceled = newStage()
        canceled.renderAt(140)
        canceled.items().filterIsInstance<android.widget.Button>().single().performClick()
        canceled.renderAt(500)
        canceled.items().filterIsInstance<android.widget.ImageButton>().single().performClick()
        check(stopped && sent.size == 1)
        val home = Home(activity)
        home.renderSession(SessionState(minimized = true))
        home.miniTitle = cmd.miniTitle()
        home.setPictureInPicture(true)
        snapshot(home.windowContent,"mini",196,98)
        check(home.root.visibility == View.GONE)
        home.setPictureInPicture(false)
        check(home.root.visibility == View.VISIBLE && home.miniTitle == null)
    }

    private fun checkPanel(activity: Activity) {
        checkMini(activity)
        val density = activity.resources.displayMetrics.density
        fun capture(home: Home, name: String, widthDp: Int) {
            val sample = home.root
            val width = (widthDp * density).roundToInt()
            sample.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((620 * density).roundToInt(), View.MeasureSpec.AT_MOST))
            sample.layout(0, 0, width, sample.measuredHeight)
            if (!argumentsForPreview) return
            val preview = Bitmap.createBitmap(width, sample.height, Bitmap.Config.ARGB_8888)
            sample.draw(Canvas(preview))
            targetContext.openFileOutput("$name.png", 0).use { preview.compress(Bitmap.CompressFormat.PNG, 100, it) }
            preview.recycle()
        }

        val home = Home(activity)
        val idle = SessionState()
        home.renderSession(idle)
        check(home.mic.visibility == View.VISIBLE && home.stop.visibility == View.GONE)
        capture(home, "synthetic", 360)
        check(home.bar.height <= 80 * density && home.handsFree.height >= 48 * density && home.send.visibility == View.GONE)
        check(home.entry.height >= 48 * density && home.mic.width >= 48 * density)
        home.root.items().single { it.contentDescription == "Tapwing tools and sign-in" }.performClick()
        capture(home, "tools", 320)
        home.root.items().single { it.contentDescription == "Close tools" }.performClick()
        fun status(label: String) = home.root.items().filterIsInstance<TextView>()
            .any { it.visibility == View.VISIBLE && it.text.toString() == label }
        home.showHandoff("")
        home.entry.setText("create poster")
        capture(home, "handoff", 296)
        val handoff = home.root.items().filterIsInstance<TextView>().single {
            it.visibility == View.VISIBLE && it.text.toString() == "Check the result in the other app."
        }
        check(handoff.layout.getEllipsisCount(0) == 0)
        check(home.send.visibility == View.VISIBLE && home.stop.visibility == View.VISIBLE)
        fun checkReply(message: String, name: String, verified: Boolean) {
            home.show(message)
            if (verified) home.feedback(Feedback.VERIFIED, message)
            capture(home, name, 296)
            val reply = home.root.items().filterIsInstance<TextView>()
                .single { it.visibility == View.VISIBLE && it.text.toString() == message && it.parent != home.response.parent }
            check(reply.lineCount > 0 && (0 until reply.lineCount).all { reply.layout.getEllipsisCount(it) == 0 })
            check(reply.height >= reply.layout.height + reply.paddingTop + reply.paddingBottom)
            check(reply.layout.getLineEnd(reply.lineCount - 1) == message.length)
            check(home.bar.height <= 120 * density)
        }
        checkReply("Try “open Camera”, “volume 30%” or “timer five minutes”.", "help", false)
        checkReply("Verified move to Sun 27 Dec 10:30\nSynthetic Privacy Check · TapwingSynthetic", "move", true)
        home.reset()
        home.voiceMode(true)
        home.feedback(Feedback.LISTENING, "Ready — what should I do?")
        capture(home, "ready", 296)
        check(status("Ready — what should I do?"))
        home.status("Listening…", "Private partial transcript", true)
        capture(home, "listening", 296)
        check(!status("Private partial transcript") && home.entry.text.isEmpty())
        check(home.bar.height <= 84 * density && home.voicePause.visibility == View.VISIBLE) {
            "Bar height ${home.root.height / density}dp; pause visibility ${home.voicePause.visibility}"
        }
        check(home.voicePause.width >= 48 * density && home.stop.width >= 48 * density)
        val stopEdge = home.stop.right
        home.voiceMode(true, paused = true)
        capture(home, "paused", 296)
        check(status("Paused") && home.voicePause.contentDescription == "Resume" && home.voicePause.isFocusable)
        home.renderSession(idle.copy(muted = true))
        check(home.mic.visibility == View.GONE)
        check(!home.voicePause.isEnabled && status("Open tools and Unmute to resume"))
        home.renderSession(idle)
        check(home.voicePause.isEnabled && status("Paused"))
        check(home.mic.visibility == View.VISIBLE && home.voicePause.visibility == View.VISIBLE)
        home.feedback(Feedback.LISTENING,"Listening")
        check(status("Listening") && home.mic.visibility == View.GONE)
        home.feedback(Feedback.QUESTION,"What percentage?")
        check(status("What percentage?"))
        home.voiceMode(true)
        home.show("Private conversation", speakable = true)
        home.feedback(Feedback.QUESTION, "What percentage?")
        home.entry.setText("30")
        capture(home, "question", 296)
        check(home.stop.right == stopEdge && home.entry.width >= 80 * density)
        check(home.send.visibility == View.VISIBLE && home.voicePause.visibility == View.VISIBLE)
        check(status("What percentage?") && home.response.visibility == View.GONE)
        home.voiceMode(false)
        home.feedback(Feedback.ERROR, "Setup required")
        capture(home, "setup", 296)
        check(status("Setup required") && home.voicePause.visibility == View.GONE)
        home.reset()
        home.renderSession(idle.copy(signedIn = true))
        check(home.connect.visibility == View.VISIBLE)
        home.account("ChatGPT", "Test model")
        check(home.connect.visibility == View.GONE && home.model.visibility == View.VISIBLE)
        home.status("Working",busy = true)
        home.renderSession(idle.copy(muted = true, minimized = true))
        capture(home, "compact", 296)
        check(home.restore.text == "Muted" && home.restore.isClickable)
        check(home.mute.contentDescription == "Unmute" && home.stop.visibility == View.VISIBLE)
        check(home.stop.width >= 48 * density && home.stop.right <= home.root.width)
        check(home.bar.visibility == View.GONE && home.restore.height >= 48 * density)
        home.setPictureInPicture(true)
        check(home.root.visibility == View.GONE)
        check(home.windowContent.items().none { it.contentDescription == "Local screen preview" })
        check(home.windowContent.items().filterIsInstance<TextView>().none { it.text == "Share screen" })
        home.setPictureInPicture(false)
        check(home.root.visibility == View.VISIBLE)
        home.renderSession(idle)
        home.account("On device", null)
        home.feedback(Feedback.VERIFIED, "Volume set to 30%")
        capture(home, "verified", 360)
        home.status("Listening…", "Tap Stop to cancel", true)
        check(home.stop.visibility == View.VISIBLE && home.send.visibility == View.GONE)
    }

    private fun checkInlineGuide(activity: Activity) {
        lateinit var home: Home
        val decisions = mutableListOf<String>()
        runOnMainSync {
            home = Home(activity)
            home.renderSession(SessionState())
            home.offerHandsFree({ decisions.add("voice") }, { decisions.add("cancel") }).cancel()
            home.offerHandsFree({ decisions.add("voice") }, { decisions.add("cancel") })
                .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            home.offerBackgroundListening({ decisions.add("background") }, { decisions.add("foreground") })
                .getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        }
        waitForIdleSync()
        check(decisions == listOf("cancel", "voice", "foreground"))
        runOnMainSync {
            activity.addContentView(home.windowContent, ViewGroup.LayoutParams(-1, -1))
            home.voiceMode(true)
            home.entry.setText("30")
        }
        fun guide(name: String, hint: String) {
            runOnMainSync {
                home.feedback(Feedback.QUESTION, hint)
            }
            waitForIdleSync()
            var failure: Throwable? = null
            runOnMainSync {
                failure = runCatching {
                    val root = home.windowContent
                    val action = home.entry
                    val pointer = ActionPointer(root)
                    fun draw() = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                        .also { root.draw(Canvas(it)) }
                    val before = draw()
                    pointer.point(action, hint, kind = Feedback.GUIDE)
                    pointer.onPreDraw()
                    val after = draw()
                    val rect = android.graphics.Rect()
                    action.getDrawingRect(rect)
                    root.offsetDescendantRectToMyCoords(action, rect)
                    val inset = action.paddingLeft
                    var marked = false
                    val row = IntArray(root.width)
                    val guided = IntArray(root.width)
                    for (y in 0 until root.height) {
                        before.getPixels(row, 0, root.width, 0, y, root.width, 1)
                        after.getPixels(guided, 0, root.width, 0, y, root.width, 1)
                        for (x in row.indices) if (row[x] != guided[x]) {
                            check(rect.contains(x, y)) { "Guide outside input: $name" }
                            check(x < rect.left + inset || x >= rect.right - inset ||
                                y < rect.top + action.paddingTop || y >= rect.bottom - action.paddingBottom)
                            marked = true
                        }
                    }
                    check(marked)
                    if (argumentsForPreview) targetContext.openFileOutput("$name.png", 0).use {
                        after.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    pointer.clear()
                    before.recycle()
                    after.recycle()
                }.exceptionOrNull()
            }
            failure?.let { throw it }
        }
        guide("inline", "What percentage?")
        runOnMainSync { (home.windowContent.parent as ViewGroup).removeView(home.windowContent) }
    }

    private fun checkPointer(activity: Activity) {
        lateinit var editor: PosterPanel
        lateinit var pointer: ActionPointer
        var taps = 0
        runOnMainSync {
            editor = PosterPanel(activity)
            editor.font.setOnClickListener { taps++ }
            pointer = ActionPointer(editor.root)
            activity.addContentView(editor.root, ViewGroup.LayoutParams(-1, -1))
        }
        waitForIdleSync()
        fun render(name: String, color: Int, expected: Boolean = true) {
            val view = editor.root
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            if (argumentsForPreview) {
                targetContext.openFileOutput("$name.png", 0).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            image.recycle()
            check((color in pixels) == expected) { name }
        }
        fun verify() {
            val density = activity.resources.displayMetrics.density
            val width = (300 * density).roundToInt()
            val height = (132 * density).roundToInt()
            val sample = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            val still = ScreenPreview(activity)
            still.setImageBitmap(sample)
            still.layout(0,0,width,height)
            still.marker = Guide.parse("POINT 500 500 Tap here")
            val output = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            still.draw(Canvas(output))
            if (argumentsForPreview) {
                targetContext.openFileOutput("short.png",0).use { output.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
            if (activity.resources.configuration.fontScale == 1f) {
                check((0 until width).count { output.getPixel(it, (8 * density).roundToInt()) == 0xffa4f9df.toInt() } > 20 * density)
            }
            check(sample.getPixel(width / 2,height / 2) == 0)
            still.layout(0,0,width,height + 1)
            check(still.marker == null)
            editor.title.setText("Morning Walk")
            editor.preview.setImageBitmap(PosterFiles.render(Poster("Morning Walk"), null, 540))
            pointer.point(editor.font, "Tap Aa to choose another font.")
            pointer.onPreDraw()
            render("font-guide", 0xffa4f9df.toInt())
            check(taps == 0)
            editor.font.performClick()
            check(taps == 1)
            editor.preview.setImageBitmap(PosterFiles.render(Poster("Morning Walk",size = 112), null, 540))
            pointer.point(editor.larger, "Title size increased", applied = true)
            pointer.onPreDraw()
            render("edit", 0xff2457e6.toInt())
            pointer.point(editor.share, "Review before sharing")
            pointer.onPreDraw()
            check(editor.share.getLocalVisibleRect(android.graphics.Rect()))
            render("handoff", 0xff2457e6.toInt(), false)
            pointer.clear()
            pointer.point(editor.stop, "Closing", applied = true)
            pointer.onPreDraw()
            pointer.clear()
            render("cleared", 0xff2457e6.toInt(), false)
        }
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching { verify() }.exceptionOrNull() }
        failure?.let { throw it }
    }

    private var calendarFixture: String? = null
    private var argumentsForPreview = false
    private var sandboxChanges = false
}
