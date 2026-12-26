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
import android.widget.EditText
import android.widget.TextView
import io.github.sundaram2021.tapwing.auth.ChatLogin
import io.github.sundaram2021.tapwing.auth.Vault
import io.github.sundaram2021.tapwing.capture.Frames
import io.github.sundaram2021.tapwing.cloud.ConnectionIssue
import io.github.sundaram2021.tapwing.cloud.Transport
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

    override fun onCreate(arguments: Bundle?) {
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
        verify {
            check(home.window.decorView.items().filterIsInstance<TextView>().any {
                it.isShown && it.text.startsWith("Title: Hill Walk")
            }) { "Shared note missing after closing recreated editor" }
            home.finish()
        }
    }

    override fun onStart() {
        val results = Bundle()
        try {
            if (sandboxChanges) {
                checkDeviceChanges(targetContext, results)
                results.putString("status", "PASS")
                finish(Activity.RESULT_OK, results)
                return
            }
            val intent = Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val activity = startActivitySync(intent)
            waitForIdleSync()
            val root = activity.window.decorView
            val checks = runCatching {
                val failures = mutableListOf<String>()
                runOnMainSync {
                    runCatching {
                        fun find(title: String) = root.items().filterIsInstance<TextView>().first { it.text.toString() == title }
                        check(!find("Sign in with ChatGPT").isShown && !find("Hands-free").isShown)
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
                        find("Try “timer 5 minutes” on device").performClick()
                        check(find("Set a timer for 5 min").isShown)
                        val approval = find("Review in Android")
                        check(approval.isShown && find("Review").isShown)
                        editor.setText("timer 10 minutes")
                        check(!approval.isShown && root.items().filterIsInstance<TextView>().none { it.isShown && it.text == "Review" })
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(find("Set a timer for 10 min").isShown && find("Review in Android").isShown)
                        results.putString("fresh_approval", "PASS")
                        find("Clear").performClick()
                        editor.setText("alarm 7:20 am")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(find("Set alarm for 07:20").isShown)
                        root.items().first { it.contentDescription == "Stop" }.performClick()
                        check(find("Stopped").isShown && !approval.isShown)
                        check(root.items().filterIsInstance<TextView>().none { it.isShown && it.text == "Review" })
                        find("Clear").performClick()
                        check(editor.text.isEmpty())
                        editor.setText("timer 2 minutes")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(find("Review").isShown)
                        find("Clear").performClick()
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
                        root.items().filterIsInstance<EditText>().single().setText("timer 3 minutes")
                        root.items().first { it.contentDescription == "Send command" }.performClick()
                        check(button("Set a timer for 3 min").isShown)
                        button("Clear").performClick()
                    }
                    results.putString("offline_sign_in_retry", "PASS")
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
                checkReviewGuide(activity)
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

    // Render only synthetic views, never the user's active window or shared content.
    private fun checkPanel(activity: Activity) {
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
        check(home.root.height <= 80 * density && home.send.visibility == View.GONE)
        check(home.entry.height >= 48 * density && home.mic.width >= 48 * density)
        home.root.items().single { it.contentDescription == "Tapwing tools and sign-in" }.performClick()
        capture(home, "tools", 320)
        home.root.items().single { it.contentDescription == "Close tools" }.performClick()
        home.feedback(Feedback.LISTENING, "Say the whole request")
        capture(home, "listening", 296)
        val stopEdge = home.stop.right
        home.entry.setText("Open my poster and make the title yellow")
        home.feedback(Feedback.QUESTION, "Which poster?")
        capture(home, "question", 296)
        check(home.stop.right == stopEdge && home.entry.width >= 136 * density)
        check(home.send.visibility == View.VISIBLE && home.mic.visibility == View.VISIBLE)
        home.reset()
        home.renderSession(idle.copy(signedIn = true))
        check(home.connect.visibility == View.VISIBLE)
        home.account("ChatGPT", "Test model")
        check(home.connect.visibility == View.GONE && home.model.visibility == View.VISIBLE)
        home.renderSession(idle.copy(screenSharing = true, muted = true, minimized = true))
        capture(home, "compact", 296)
        check(home.restore.text == "Sharing" && home.restore.isClickable)
        check(home.mute.contentDescription == "Unmute" && home.stop.visibility == View.VISIBLE)
        check(home.stop.width >= 48 * density && home.stop.right <= home.root.width)
        check(home.root.height < 120 * density)
        home.setPictureInPicture(true)
        check(home.root.visibility == View.GONE)
        check(home.windowContent.items().filterIsInstance<TextView>().any { it.text == "Sharing · Muted" })
        home.liveFrame(Bitmap.createBitmap(120, 240, Bitmap.Config.RGB_565))
        check(home.windowContent.items().any { it.contentDescription == "Local screen preview" })
        home.renderSession(idle.copy(screenSharing = true, paused = true, minimized = true))
        check(home.windowContent.items().none { it.contentDescription == "Local screen preview" })
        check((home.pause as TextView).text == "Resume")
        home.setPictureInPicture(false)
        check(home.root.visibility == View.VISIBLE)
        home.renderSession(idle)
        home.account("On device", null)
        home.show("Set a timer for 5 min", button = "Review in Android", approval = true)
        capture(home, "review", 360)
        home.status("Listening…", "Tap Stop to cancel", true)
        check(home.stop.visibility == View.VISIBLE && home.send.visibility == View.GONE)
    }

    private fun checkReviewGuide(activity: Activity) {
        lateinit var home: Home
        val density = activity.resources.displayMetrics.density
        runOnMainSync {
            home = Home(activity)
            home.renderSession(SessionState())
            activity.addContentView(home.windowContent, ViewGroup.LayoutParams(-1, -1))
            home.entry.setText("Tell me the time then set a timer for five minutes")
        }
        fun review(name: String, detail: String, button: String, hint: String) {
            runOnMainSync {
                home.show(detail, button = button, approval = button != "Next step")
                home.feedback(Feedback.QUESTION, hint)
            }
            waitForIdleSync()
            var failure: Throwable? = null
            runOnMainSync {
                failure = runCatching {
                    val root = home.windowContent
                    val action = home.reviewAction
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
                    val inset = (36 * density).roundToInt()
                    var marked = false
                    val row = IntArray(root.width)
                    val guided = IntArray(root.width)
                    for (y in 0 until root.height) {
                        before.getPixels(row, 0, root.width, 0, y, root.width, 1)
                        after.getPixels(guided, 0, root.width, 0, y, root.width, 1)
                        for (x in row.indices) if (row[x] != guided[x]) {
                            check(rect.contains(x, y)) { "Guide outside confirmation: $name" }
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
        review("next", "7:12 AM\nNext: Set a timer for 5 min", "Next step", "Review the next step")
        review("five", "Set a timer for 5 min", "Review in Android", "Review before opening")
        runOnMainSync { home.entry.setText("Make that ten minutes") }
        review("ten", "Set a timer for 10 min", "Review in Android", "Review before opening")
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
