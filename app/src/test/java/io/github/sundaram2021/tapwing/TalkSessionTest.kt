package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test

class TalkSessionTest {
    private class FakeSpeech : Speech {
        var starts = 0
        var reads = 0
        lateinit var heard: (String) -> Unit
        lateinit var partialResult: (String) -> Unit
        lateinit var quiet: (String) -> Unit
        lateinit var finished: () -> Unit
        lateinit var failure: () -> Unit
        override fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit) {
            starts++
            partialResult = partial
            heard = final
            quiet = failed
        }
        override fun read(text: String, done: () -> Unit, failed: () -> Unit) {
            reads++
            finished = done
            failure = failed
        }
        // Keep callbacks around to simulate Android reporting old results after stop.
        override fun stop() {}
    }

    private val audio = FakeSpeech()
    private val questions = mutableListOf<String>()
    private val reasons = mutableListOf<String>()
    private val session = TalkSession(audio, { _, _ -> }, { questions.add(it) }, { reasons.add(it) })

    @Test fun turnOnlyRestartsAfterReadAloud() {
        session.start()
        audio.partialResult("set timer")
        assertTrue(questions.isEmpty())
        audio.heard("timer 5 minutes")
        audio.heard("duplicate callback")
        assertTrue(session.waiting)
        assertEquals(listOf("timer 5 minutes"),questions)
        session.reply("Timer",timer = true)
        session.reply("This must be ignored")
        assertEquals(1,audio.reads)
        assertEquals(1,audio.starts)
        audio.finished()
        audio.finished()
        assertEquals(2,audio.starts)
        audio.heard("Make that ten minutes.")
        assertEquals(Command.Timer(600),session.command(questions.last()))
    }

    @Test fun stopCannotRearmMicOrSubmitFromOldCallbacks() {
        session.start()
        audio.heard("hello")
        session.reply("Hi")
        session.stop()
        audio.finished()
        audio.heard("open camera")
        assertEquals(listOf("hello"),questions)
        assertEquals(1,audio.starts)
        assertFalse(session.active)
    }

    @Test fun stopWordsNeverReachTheProvider() {
        for (word in listOf("stop", "Cancel!", "stop listening.")) {
            session.start()
            audio.heard(word)
            assertFalse(session.active)
        }
        assertEquals(3,reasons.size)
        assertTrue(questions.isEmpty())
    }

    @Test fun noBusyLoopOnSilenceOrMissingVoice() {
        session.start()
        audio.quiet("no speech")
        assertFalse(session.active)
        session.start()
        audio.heard("please help")
        session.reply("Ready")
        audio.failure()
        audio.finished()
        assertFalse(session.active)
        assertEquals(2,audio.starts)
    }

    @Test fun boundedFollowUpIsDiscardedOnStop() {
        session.start()
        audio.heard("topic")
        session.reply("first",exchange = Exchange("q".repeat(600),"a".repeat(900)))
        assertEquals(320,session.previous?.question?.length)
        assertEquals(640,session.previous?.reply?.length)
        audio.finished()
        audio.heard("and then")
        session.stop()
        session.reply("late reply")
        assertNull(session.previous)
        assertNull(session.command("make that 5 minutes"))
        assertEquals(1,audio.reads)
    }

    @Test fun oldRecognizerCannotCancelNewSession() {
        session.start()
        val old = audio.quiet
        session.stop()
        session.start()
        old("late error")
        assertTrue(session.active)
        assertTrue(reasons.isEmpty())
    }
}
