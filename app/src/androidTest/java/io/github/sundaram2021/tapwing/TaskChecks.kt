package io.github.sundaram2021.tapwing

import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.provider.AlarmClock
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import io.github.sundaram2021.tapwing.core.Speech
import io.github.sundaram2021.tapwing.core.TaskPlan

private open class Transcript : Speech {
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

/** Isolated fixture. Inject recognizer callbacks, never open a real mic; intercept timer intents. */
fun Instrumentation.checkTasks(results: Bundle, volumeTimeout: Boolean = false) {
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
        check(!field.hasFocus()) { "Submitted editor retained keyboard focus" }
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
    val timers = addMonitor(IntentFilter(AlarmClock.ACTION_SET_TIMER),null,true)
    try {
        val stopped = java.util.concurrent.CountDownLatch(1)
        val stalled = object : Transcript(), StartupSpeech {
            override var onSpeech: () -> Unit = {}
            override var onReady: () -> Unit = {}
            override fun stop() = stopped.countDown()
        }
        if (volumeTimeout) {
            check(android.os.Build.MODEL.contains("sdk"))
            val prefs = targetContext.getSharedPreferences("voice-setup",0)
            check(prefs.getBoolean("enabled",false) && prefs.getBoolean("paused",false))
            check(listOf("cloud","calendar","calculator","cross","voiceWrites").none { prefs.getBoolean(it,false) })
            check(home.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == 0)
            val audio = targetContext.getSystemService(android.media.AudioManager::class.java)
            val stream = android.media.AudioManager.STREAM_MUSIC
            val original = audio.getStreamVolume(stream)
            val answer = if (original == 0) "60%" else "0%"
            try {
                verify {
                    home.resumeVoice()
                    check(items().any { it.contentDescription == "Pause listening" })
                    type("Change the volume then what day is it?")
                    home.dictate(stalled)
                    check(has("Starting voice…"))
                }
                check(stopped.await(15,java.util.concurrent.TimeUnit.SECONDS))
                verify {
                    stalled.onReady()
                    stalled.final(answer)
                    check(has("Voice timed out. What percentage?"))
                    check(items().any { it.contentDescription == "Resume" && it.isFocusable && it.isEnabled })
                    check(audio.getStreamVolume(stream) == original)
                    type("110")
                    check(has("What percentage?"))
                    type(answer)
                }
                val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(java.util.Date())
                val deadline = android.os.SystemClock.elapsedRealtime() + 5000
                var answered = false
                while (!answered && android.os.SystemClock.elapsedRealtime() < deadline) {
                    verify { answered = has(date) }
                }
                check(answered && audio.getStreamVolume(stream) != original)
                results.putString("volume_timeout_tail","PASS")
                for (action in listOf("Stop","Cancel","Revocation","Tell me the time")) {
                    verify {
                        type("Change the volume")
                        home.dictate(stalled)
                        when (action) {
                            "Stop" -> tap("Stop")
                            "Revocation" -> home.requireSetup("Setup required")
                            else -> type(action)
                        }
                        stalled.final(answer)
                        type(answer)
                        check(has("Connect ChatGPT or try a local task")) { action }
                    }
                }
                results.putString("stale_answer_blocked","PASS")
            } finally {
                audio.setStreamVolume(stream,original,0)
                runOnMainSync { home.finish() }
            }
            return
        }
        verify {
            home.dictate(stalled)
            check(has("Starting voice…"))
        }
        check(stopped.await(15,java.util.concurrent.TimeUnit.SECONDS))
        verify {
            stalled.onReady()
            stalled.final(request)
            check(has("Voice timed out. Type or retry."))
            check(items().any { it.contentDescription == "Speak" })
            results.putString("stalled_startup","PASS")
        }
        verify {
            check(timers.hits == 0)
            tap("Tapwing tools and sign-in")
            check(has(note))
            tap("Close tools")
            type(request)
            check(!has("Next step") && !has("Review in Android"))
        }
        verify {
            check(timers.hits == 1)
            items().filterIsInstance<EditText>().single().onEditorAction(EditorInfo.IME_ACTION_SEND)
            check(timers.hits == 1)
        }
        recreate()
        verify {
            check(timers.hits == 1)
            tap("Tapwing tools and sign-in")
            check(has(note))
            tap("Close tools")
            results.putString("note_recreation","PASS")
            val editor = items().filterIsInstance<EditText>().single()
            home.dictate(transcript)
            transcript.partial("timer five minutes")
            check(editor.text.isEmpty() && !editor.isShown)
            check(items().none { it is EditText })
            check(timers.hits == 1)
            transcript.final(request)
            transcript.final(request)
        }
        verify {
            check(timers.hits == 2)
            results.putString("typed_and_simulated_final","PASS")
            home.dictate(transcript)
            tap("Stop")
            transcript.final(request)
            check(timers.hits == 2)
            type("Timer five minutes")
            check(timers.hits == 3)
            type("Timer five minutes")
            check(timers.hits == 4)
            results.putString("distinct_requests_once","PASS")
            type("Change the volume")
            check(has("What percentage?"))
            type("-5")
            check(has("What percentage?"))
            type("110")
            check(has("What percentage?") && !has("Review in Android"))
            if (home.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                type("When is Dentist on my calendar?")
                check(has("Setup"))
                results.putString("calendar_denied","PASS")
            }
            type("Clear")
        }
        recreate()
        verify {
            tap("Tapwing tools and sign-in")
            check(!has(note) && timers.hits == 4)
            results.putString("clear_recreation","PASS")
            tap("Close tools")
            val proposal = checkNotNull(io.github.sundaram2021.tapwing.core.Suggestion.fromCompleted("ACTION timer five minutes"))
            home.offerSuggestion(proposal)
            check(has("Run suggestion") && timers.hits == 4)
            tap("Stop")
            check(!has("Run suggestion") && timers.hits == 4)
            type("Clear")
            home.offerSuggestion(proposal)
            items().filterIsInstance<EditText>().single().setText("a new request")
            check(!has("Run suggestion") && timers.hits == 4)
            type("Clear")
            home.offerSuggestion(proposal)
            tap("Run suggestion")
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 5000
        while (timers.hits < 5 && android.os.SystemClock.elapsedRealtime() < deadline)
            android.os.SystemClock.sleep(50)
        verify {
            check(timers.hits == 5 && !has("Run suggestion"))
            results.putString("reviewed_handoff_once","PASS")
        }
        val prefs = targetContext.getSharedPreferences("voice-setup",0)
        val search = addMonitor(IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("https")
            addDataAuthority("www.google.com",null)
        },null,true)
        try {
            prefs.edit().putInt("launchMode",2).apply()
            verify {
                val phrase = "Go to Google and search for Jaipur trains"
                home.dictate(transcript)
                transcript.partial(phrase)
                check(search.hits == 0)
                transcript.final(phrase)
                transcript.final(phrase)
            }
            verify {
                check(search.hits == 1 && !home.isInPictureInPictureMode)
                check(items().none { it is MiniLaunch })
                results.putString("instant_spoken_search_once","PASS")
            }
        } finally {
            prefs.edit().remove("launchMode").apply()
            removeMonitor(search)
        }
        verify { home.finish() }
    } finally {
        removeMonitor(timers)
    }
    repeat(100) { TaskPlan.parse(request) }
    val times = LongArray(1000) {
        val start = System.nanoTime()
        check(TaskPlan.parse(request)?.size == 2)
        System.nanoTime() - start
    }.sorted()
    results.putString("plan_us","median=${times[500]/1000} p95=${times[949]/1000}")
}
