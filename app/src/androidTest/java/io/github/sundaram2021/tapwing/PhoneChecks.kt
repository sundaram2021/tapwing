package io.github.sundaram2021.tapwing

import android.app.Activity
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
    } finally {
        main { session.close() }
        prefs.edit().clear().commit()
    }
}
