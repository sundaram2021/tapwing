package io.github.sundaram2021.tapwing

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import io.github.sundaram2021.tapwing.core.Speech
import io.github.sundaram2021.tapwing.core.TaskPlan

private class Transcript : Speech {
    lateinit var partial: (String) -> Unit
    lateinit var final: (String) -> Unit
    override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
        this.partial = partial
        this.final = final
    }
    override fun read(text: String, done: () -> Unit, failed: () -> Unit) = done()
    override fun stop() = Unit
}

private fun View.visibleItems(): List<View> = if (!isShown) emptyList() else listOf(this) +
    if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).visibleItems() } else emptyList()

/** Isolated fixture. Inject recognizer callbacks, never open a real mic or approve a handoff. */
fun Instrumentation.checkTasks(results: Bundle) {
    val note = "Note: open Camera"
    val intent = Intent(targetContext,MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        .setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,note)
    var home = startActivitySync(intent) as MainActivity
    waitForIdleSync()
    fun items() = home.window.decorView.visibleItems()
    fun has(text: String) = items().filterIsInstance<TextView>().any { it !is EditText && it.text.toString() == text }
    fun tap(text: String) {
        val view = items().firstOrNull { it.contentDescription == text || it is TextView && it.text.toString() == text }
        check(view?.performClick() == true) { "Missing action: $text" }
    }
    fun type(text: String) {
        val field = items().filterIsInstance<EditText>().single()
        check(field.requestFocus())
        field.setText(text)
        field.onEditorAction(EditorInfo.IME_ACTION_SEND)
        check(!field.hasFocus()) { "Submitted editor could reopen the keyboard over review" }
    }
    fun verify(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
        waitForIdleSync()
    }
    fun recreate() {
        val monitor = addMonitor(MainActivity::class.java.name,null,false)
        try {
            runOnMainSync { home.recreate() }
            home = checkNotNull(waitForMonitorWithTimeout(monitor,30000)) as MainActivity
            waitForIdleSync()
        } finally {
            removeMonitor(monitor)
        }
    }
    val request = "Please tell me the time then set a timer for five minutes"
    val transcript = Transcript()
    verify {
        check(has(note) && !has("Review in Android"))
        type("Make it uppercase then make a bullet list")
        check(has("• NOTE: OPEN CAMERA"))
        type(request)
        check(has("Next step"))
        tap("Next step")
        check(has("Set a timer for 5 min") && has("Review in Android"))
    }
    recreate()
    verify {
        check(has(note) && !has("Review in Android") && !has("Next step"))
        results.putString("note_recreation","PASS")
        home.dictate(transcript)
        transcript.partial("open Camera")
        check(!has("Review in Android"))
        transcript.final(request)
        check(has("Next step"))
        tap("Next step")
        check(has("Set a timer for 5 min") && has("Review in Android"))
        type("Make that ten minutes")
        check(has("Set a timer for 10 min") && has("Review in Android"))
        type("Timer five minutes then open Calendar")
        home.dictate(transcript)
        transcript.final("Make that ten minutes")
        check(items().filterIsInstance<TextView>().any {
            it.text.startsWith("Set a timer for 10 min") && it.text.contains("Calendar")
        })
        type("Make that fifteen minutes")
        check(has("Review in Android") && items().filterIsInstance<TextView>().any {
            it.text.startsWith("Set a timer for 15 min") && it.text.contains("Calendar")
        })
        results.putString("timer_correction_tail","PASS")
        results.putString("typed_and_simulated_final","PASS")
        home.dictate(transcript)
        tap("Stop")
        transcript.final(request)
        check(has("Stopped") && !has("Next step"))
        type("Change the volume")
        check(items().filterIsInstance<TextView>().any { it.text.contains("What media volume?") })
        type("-5")
        check(items().filterIsInstance<TextView>().any { it.text.contains("What media volume?") })
        type("110")
        check(items().filterIsInstance<TextView>().any { it.text.contains("What media volume?") })
        tap("Clear")
    }
    recreate()
    verify {
        check(!has(note) && !has("Review in Android"))
        results.putString("clear_recreation","PASS")
        home.finish()
    }
    repeat(100) { TaskPlan.parse(request) }
    val times = LongArray(1000) {
        val start = System.nanoTime()
        check(TaskPlan.parse(request)?.size == 2)
        System.nanoTime() - start
    }.sorted()
    results.putString("plan_us","median=${times[500]/1000} p95=${times[949]/1000}")
}
