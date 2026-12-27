package io.github.sundaram2021.tapwing

import android.app.Activity
import kotlinx.coroutines.cancel
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import io.github.sundaram2021.tapwing.auth.*
import io.github.sundaram2021.tapwing.cloud.*
import java.util.concurrent.TimeUnit

/** Real windows, accessibility IPC, overlays and control actions. Speech I/O is deterministic. */
internal fun Instrumentation.checkPhone(activity: Activity, results: Bundle) {
    check(android.os.Build.MODEL.contains("sdk",true))
    check(ListeningService.available(activity))
    val prefs = targetContext.getSharedPreferences("voice-setup",0)
    val testPackage = context.packageName
    check(testPackage == targetContext.packageName + ".test")
    val deadline = SystemClock.elapsedRealtime() + 25000
    while (PhoneAccess.connected == null && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(150)
    checkNotNull(PhoneAccess.connected) { "Phone service did not bind" }
    val network = Transport()
    val plan = ChatPlan(ChatLogin(Vault(activity,true), network), network)
    val input = ControlledSpeech()
    val output = ControlledSpeech()
    var ended = ""
    lateinit var session: HandsFree
    fun main(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
    }
    fun structure(): String {
        val root = PhoneAccess.connected?.rootInActiveWindow ?: return "No window"
        if (root.packageName?.toString() != testPackage) return "Outside fixture"
        // Only report class and state flags in the disposable test activity.
        fun describe(n: android.view.accessibility.AccessibilityNodeInfo, depth: Int): String {
            if (depth > 9 || n.packageName?.toString() != testPackage) return "skip"
            val state = listOf(n.isEnabled,n.isVisibleToUser,n.isClickable,n.isFocused,n.isEditable,n.isScrollable)
                .joinToString("") { if (it) "1" else "0" }
            return n.className.toString().substringAfterLast('.') + state +
                (0 until minOf(n.childCount,10)).joinToString(",", "(", ")") {
                    n.getChild(it)?.let { item -> describe(item,depth+1) } ?: "null"
                }
        }
        return describe(root,0)
    }
    fun say(words: String, expect: String) {
        main { input.final(words) }
        val heard = output.spoken.poll(6,TimeUnit.SECONDS)
        check(heard?.contains(expect,ignoreCase=true) == true) { "For $words expected $expect, got $heard, ended=$ended, tree=${structure()}" }
        main { output.finishReading() }
        SystemClock.sleep(600)
    }
    try {
        prefs.edit().putBoolean("enabled",true).putBoolean("cross",true)
            .putBoolean(PhoneAccess.ENABLED,true).putBoolean("paused",false).commit()
        main {
            session = HandsFree(activity,plan,null,{}, { _,message ->
                ended = message
                session.close()
            },input,output)
            session.start()
            check(input.starts == 1) { "Voice did not start: $ended" }
            activity.startActivity(Intent().setClassName(testPackage,
                "io.github.sundaram2021.tapwing.probe.ControlsActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        SystemClock.sleep(1800)
        say("show numbers","allowed app")
        prefs.edit().putStringSet(PhoneAccess.APPS,setOf(testPackage)).commit()
        say("show numbers","2 controls")
        say("move bar","Bar at the bottom")
        say("move voice bar","Bar at the top")
        say("tap one","Library")
        say("confirm tap","Action requested")
        say("read controls","Books")
        results.putString("numbered_cross_app_tap","PASS")
        say("tap Delete","No unique match")
        say("tap Books","Confirm")
        prefs.edit().remove(PhoneAccess.APPS).commit()
        say("confirm tap","allowed app")
        prefs.edit().putStringSet(PhoneAccess.APPS,setOf(testPackage)).commit()
        say("confirm tap","screen changed")
        results.putString("blocked_and_revoked","PASS")
        say("tap Notes","Notes")
        say("confirm tap","Action requested")
        say("type Bluebird","8 characters")
        say("confirm typing","Action requested")
        say("read controls","Bluebird entered")
        say("type Second","empty text field")
        results.putString("empty_field_only","PASS")
        say("tap Bluebird entered","Confirm")
        say("confirm tap","Action requested")
        say("read controls","Chapter")
        say("scroll down","Scrolled")
        SystemClock.sleep(500) // Let the ScrollView settle before reading its new visible children.
        say("read controls","Appendix")
        say("scroll up","Scrolled")
        SystemClock.sleep(500)
        say("read controls","Chapter")
        check((PhoneAccess.connected?.renderedActions ?: 0) >= 6)
        results.putString("cursor_before_dispatch","PASS")
        results.putString("cross_app_scroll","PASS")
        say("go back","Done")
        say("show numbers","allowed app")
        results.putString("back_exits_test_app","PASS")
        main {
            input.partial("stop")
            check(ended == "Stopped" && input.stopped && output.stopped)
            input.final("go home")
        }
        results.putString("phone_stop","PASS")
        checkFloatingActions(activity,plan,results)
    } finally {
        main { session.close() }
        prefs.edit().clear().commit()
    }
}

@android.annotation.TargetApi(29)
private fun Instrumentation.checkFloatingActions(activity: Activity, plan: ChatPlan, results: Bundle) {
    val input = ControlledSpeech()
    val output = ControlledSpeech()
    lateinit var session: HandsFree
    var ended = false
    fun main(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
    }
    fun views(v: android.view.View): List<android.view.View> = listOf(v) +
        if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    fun button(label: String) = android.view.inspector.WindowInspector.getGlobalWindowViews()
        .flatMap { views(it) }.firstOrNull { it.isShown && it.contentDescription == label }
    fun waitFor(name: String, test: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 8500
        var guidance = ""
        while (SystemClock.elapsedRealtime() < until) {
            var passed = false
            main {
                passed = test()
                if (!passed) {
                    android.view.inspector.WindowInspector.getGlobalWindowViews()
                        .flatMap { views(it) }.filterIsInstance<android.widget.TextView>()
                        .filter { it.isShown && it.windowVisibility == android.view.View.VISIBLE }
                        .map { it.text.toString().take(120) }.firstOrNull { it.length > 8 }?.let { guidance = it }
                }
            }
            if (passed) return
            SystemClock.sleep(40)
        }
        val root = PhoneAccess.connected?.rootInActiveWindow
        val testState = if (root != null && root.packageName?.toString() == context.packageName) {
            listOf("Library","Notes","Bluebird","Books","Delete","Removal approved","Cinema","Golang","Book found","Unexpected input","Video results","Search","New Delhi",
                "Keyboard result","Dune").filter { root.findAccessibilityNodeInfosByText(it).isNotEmpty() }
        } else emptyList()
        var messages = emptyList<String>()
        main {
            messages = android.view.inspector.WindowInspector.getGlobalWindowViews()
                .flatMap { views(it) }.filterIsInstance<android.widget.TextView>()
                .filter { it.isShown && it.windowVisibility == android.view.View.VISIBLE }
                .map { it.text.toString().take(88) }.take(8)
        }
        val clock = if (root?.packageName?.toString() == "com.android.deskclock") {
            listOf("Stopwatch","Start","Timer").flatMap { q ->
                root.findAccessibilityNodeInfosByText(q).map { n ->
                    listOf(n.text,n.contentDescription,n.isSelected,n.isClickable,n.parent?.isSelected,n.parent?.isClickable).joinToString("/")
                }
            }
        } else emptyList()
        error("Missing $name window="+root?.packageName+" clock="+clock+"  stage=$testState guidance=$guidance messages=$messages frames=${PhoneAccess.connected?.renderedActions} ended=$ended starts=${input.starts} reply=${output.spoken.peek()}")

    }
    val mic = "Listening. Voice controls"
    try {
        main {
            session = HandsFree(activity,plan,null,{}, { _, _ ->
                ended = true
                session.close()
            },input,output,floating = true)
            session.start()
        }
        waitFor("floating mic") { button(mic) != null }
        val stale = input.final
        waitFor("floating stop") {
            val panel = button(mic)?.parent as? android.view.View
            button("Stop voice") != null && panel != null && !panel.isLayoutRequested &&
                panel.width > panel.height && panel.width <= panel.height * 2
        }
        main {
            val panel = button(mic)!!.parent as android.view.View
            check(panel.width > 0 && panel.height > 0)
            val bitmap = android.graphics.Bitmap.createBitmap(panel.width,panel.height,android.graphics.Bitmap.Config.ARGB_8888)
            panel.draw(android.graphics.Canvas(bitmap))
            targetContext.openFileOutput("bubble.png",0).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
            check(button(mic)!!.performClick())
            check(input.stopped)
            stale("open Tapwing Test Search")
        }
        waitFor("resume mic") { button("Resume voice") != null }
        main { button("Resume voice")!!.performClick() }
        waitFor("rearmed") { button(mic) != null && input.starts == 2 }
        main {
            stale("stop")
            check(!ended)
            input.final("open Tapwing Test Search")
        }
        waitFor("second app screen") {
            val root = PhoneAccess.connected?.rootInActiveWindow
            root?.packageName?.toString() == context.packageName && root.findAccessibilityNodeInfosByText("Search").isNotEmpty()
        }
        waitFor("rearm after opening") { button(mic) != null }
        val start = SystemClock.elapsedRealtime()
        main { input.final("search here for Dune") }
        waitFor("verified in-app result") {
            PhoneAccess.connected?.rootInActiveWindow?.findAccessibilityNodeInfosByText("Book found")?.isNotEmpty() == true
        }
        results.putLong("in_app_search_ms", SystemClock.elapsedRealtime() - start)
        check((PhoneAccess.connected?.renderedActions ?: 0) >= 2)
        waitFor("automatic rearm after search") { button(mic) != null && input.starts >= 4 }
        main { input.final("go back") }
        waitFor("floating navigation") {
            val app = PhoneAccess.connected?.rootInActiveWindow?.packageName?.toString()
            app != null && app != context.packageName && button(mic) != null
        }
        results.putString("floating_back","PASS")
        main { input.final("pause") }
        waitFor("spoken pause") { button("Resume voice") != null }
        main { button("Resume voice")!!.performClick() }
        waitFor("tap to resume") { button(mic) != null }
        main { input.partial("stop") }
        waitFor("stop removes mic") { ended && button(mic) == null && !session.floatingActive }
        results.putString("continuous_floating_search","PASS")

        // Exercise the actual home button, consent dialog, service and Android task lifecycle.
        // Only the speech provider is a fixture. No production flags or mock service are used.
        val home = activity as SpeechFixtureActivity
        val decor = home.window.decorView
        waitFor("return to Tapwing") { home.hasWindowFocus() && decor.windowVisibility == android.view.View.VISIBLE }
        // From here on there are no per-app grants. Use the same consent control as an end user.
        fun dialogButton(label: String) = android.view.inspector.WindowInspector.getGlobalWindowViews()
            .flatMap { views(it) }.filterIsInstance<android.widget.Button>()
            .firstOrNull { it.isShown && it.text.toString().equals(label,true) }
        val settings = targetContext.getSharedPreferences("voice-setup",0)
        val setup = kotlinx.coroutines.MainScope()
        main { PhoneSetup(home,setup).open {} }
        waitFor("one ordinary-app grant") { dialogButton("Allow ordinary apps")?.performClick() == true }
        waitFor("active consent") { home.hasWindowFocus() && settings.getBoolean(PhoneAccess.ALL,false) }
        check(!settings.contains(PhoneAccess.APPS))
        setup.cancel()
        results.putString("ordinary_app_consent","PASS")
        main {
            val startButton = views(decor).filterIsInstance<android.widget.TextView>()
                .single { it.isShown && it.text.toString() == "Floating voice" }
            check(startButton.performClick())
        }
        fun consent() = android.view.inspector.WindowInspector.getGlobalWindowViews()
            .flatMap { views(it) }.filterIsInstance<android.widget.Button>()
            .firstOrNull { it.isShown && it.text.toString().equals("Enable",true) }
        waitFor("listening consent") { consent() != null }
        main { check(consent()!!.performClick()) }
        waitFor("minimized home with one live mic") {
            val panel = button(mic)?.parent as? android.view.View
            panel != null && panel.width > panel.height && panel.height > 0 && button("Stop voice") != null &&
                !home.hasWindowFocus() && decor.windowVisibility != android.view.View.VISIBLE &&
                !home.isInPictureInPictureMode && ListeningService.active?.floatingActive == true
        }
        main { home.input.final("pause") }
        waitFor("background pause") { button("Resume voice") != null }
        main { check(button("Resume voice")!!.performClick()) }
        waitFor("background resume") { button(mic) != null && home.input.starts >= 2 }
        main { home.input.final("what time is it") }
        waitFor("floating text answer") {
            android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap { views(it) }
                .filterIsInstance<android.widget.TextView>().any {
                    it.isShown && it.windowVisibility == android.view.View.VISIBLE &&
                        it.text.contains(':') && it.text.any { c -> c.isDigit() }
                } && button(mic) != null
        }
        results.putString("floating_answer","PASS")
        fun replyContains(part: String) = android.view.inspector.WindowInspector.getGlobalWindowViews()
            .flatMap { views(it) }.filterIsInstance<android.widget.TextView>()
            .any { it.isShown && it.text.contains(part,ignoreCase = true) }
        fun visibleInProbe(part: String): Boolean {
            val root = PhoneAccess.connected?.rootInActiveWindow ?: return false
            return root.packageName?.toString() == context.packageName &&
                root.findAccessibilityNodeInfosByText(part).any { it.isVisibleToUser }
        }
        fun issue(words: String) {
            waitFor("ready before $words") { button(mic) != null }
            main { home.input.final(words) }
        }
        val firstFrame = PhoneAccess.connected!!.renderedActions
        val clockStart = SystemClock.elapsedRealtime()
        issue("Open Clock then tap Stopwatch")
        waitFor("stock Clock stopwatch tab") {
            val root = PhoneAccess.connected?.rootInActiveWindow
            root != null && root.packageName?.toString() == "com.android.deskclock" &&
                root.findAccessibilityNodeInfosByText("Stopwatch").any {
                    it.isVisibleToUser && (it.isSelected || it.parent?.isSelected == true ||
                        it.contentDescription.toString().contains("Start stopwatch",true))
                } && button(mic) != null && PhoneAccess.connected!!.renderedActions >= firstFrame + 2
        }
        results.putLong("clock_tab_ms",SystemClock.elapsedRealtime()-clockStart)
        results.putString("system_clock_navigation","PASS")
        settings.edit().putStringSet(PhoneAccess.EXCLUDED,setOf("com.android.deskclock")).commit()
        issue("tap Timer")
        waitFor("exclusion honored") { replyContains("excluded") && button(mic) != null }
        check(PhoneAccess.connected!!.renderedActions == firstFrame + 2)
        settings.edit().remove(PhoneAccess.EXCLUDED).commit()
        results.putString("exclusions","PASS")
        issue("Open Tapwing Test Library then tap Library then type Bluebird")
        waitFor("open, tap, and type") { visibleInProbe("Bluebird entered") && button(mic) != null }
        results.putString("ordinary_app_chain","PASS")
        issue("show grid")
        waitFor("grid overlay") { replyContains("Grid open") && button(mic) != null }
        val coordinates = android.graphics.Rect()
        PhoneAccess.connected!!.rootInActiveWindow.findAccessibilityNodeInfosByText("Bluebird entered").first().getBoundsInScreen(coordinates)
        val viewport = home.windowManager.currentWindowMetrics.bounds
        val cell = 1 + 3 * coordinates.centerX() / viewport.width() + 3 * (3 * coordinates.centerY() / viewport.height())
        issue("grid " + cell)
        waitFor("numbered cell") { replyContains("highlighted number") && button(mic) != null }
        results.putString("voice_grid","PASS")
        issue("tap Delete")
        waitFor("consequence review") { replyContains("confirm delete") && button(mic) != null }
        check(!visibleInProbe("Removal approved"))
        issue("confirm send")
        waitFor("mismatched confirmation rejected") { replyContains("No current approval") && button(mic) != null }
        check(!visibleInProbe("Removal approved"))
        // Change only the existing draft in the disposable package between request and approval.
        issue("tap Delete")
        waitFor("draft review") { replyContains("confirm delete") && button(mic) != null }
        val window = PhoneAccess.connected!!.rootInActiveWindow
        check(window.packageName?.toString() == context.packageName)
        val draft = checkNotNull(window.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT))
        check(draft.isEditable && draft.text.toString() == "Bluebird")
        check(draft.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Different")
        }))
        waitFor("changed draft") { draft.refresh() && draft.text.toString() == "Different" }
        issue("confirm delete")
        waitFor("changed draft rejected") { (replyContains("screen changed") || replyContains("No current approval")) && button(mic) != null }
        check(!visibleInProbe("Removal approved"))
        results.putString("changed_draft_rejected","PASS")
        issue("tap Delete")
        waitFor("fresh approval") { replyContains("confirm delete") && button(mic) != null }
        issue("confirm delete")
        waitFor("only after approval") { visibleInProbe("Removal approved") && button(mic) != null }
        issue("confirm delete")
        waitFor("cannot replay approval") { replyContains("No current approval") && button(mic) != null }
        results.putString("one_time_consent","PASS")
        val startLive = SystemClock.elapsedRealtime()
        main { home.input.final("Open Tapwing Test Cinema and search for Golang tutorials") }
        waitFor("visible multi-step results from minimized task") {
            val root = PhoneAccess.connected?.rootInActiveWindow
            root?.packageName?.toString() == context.packageName &&
                root.findAccessibilityNodeInfosByText("Video results").isNotEmpty() && button(mic) != null
        }
        results.putLong("launch_to_results_ms",SystemClock.elapsedRealtime() - startLive)
        val frames = PhoneAccess.connected?.renderedActions ?: 0
        check(frames >= 4) { "Expected cursor at icon, search, field, submit. Saw $frames" }
        results.putString("one_command_visible_search","PASS")
        main { home.input.final("Open Tapwing Test Keyboard and search for New Delhi") }
        waitFor("labelled keyboard search") {
            val root = PhoneAccess.connected?.rootInActiveWindow
            root?.packageName?.toString() == context.packageName &&
                root.findAccessibilityNodeInfosByText("Keyboard result").isNotEmpty() && button(mic) != null
        }
        results.putString("keyboard_search","PASS")
        // Cancel a third request while its launcher is appearing. No click may fire after Stop.
        main { home.input.final("Open Tapwing Test Cinema and search for Cancelled") }
        waitFor("cancel on new launcher") {
            button("Open Tapwing Test Cinema") != null && button("Stop voice")!!.performClick()
        }
        waitFor("background stop") { ListeningService.active == null && button(mic) == null }
        SystemClock.sleep(550)
        check(PhoneAccess.connected?.rootInActiveWindow?.findAccessibilityNodeInfosByText("Keyboard result")?.isNotEmpty() == true)
        results.putString("cancel_before_launch","PASS")
        results.putString("minimized_voice_and_background_launch","PASS")
    } finally {
        main { session.close() }
    }
}
