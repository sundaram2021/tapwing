package io.github.sundaram2021.tapwing.core

/** The callbacks and the UI run on the main thread. No background microphone service. */
interface Speech {
    val readbackMuted: Boolean get() = false
    fun listen(partial: (String) -> Unit, final: (String) -> Unit, failed: (String) -> Unit)
    fun read(text: String, done: () -> Unit, failed: () -> Unit)
    fun stop()
}

data class Exchange(val question: String, val reply: String)

/** Half duplex. Only a completed local utterance can arm another listening turn. */
class TalkSession(
    private val speech: Speech,
    private val status: (String, String) -> Unit,
    private val request: (String) -> Unit,
    private val ended: (String) -> Unit
) {
    private enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }
    private var phase = Phase.IDLE
    private var generation = 0L
    private var timerPending = false
    var previous: Exchange? = null
        private set
    val active get() = phase != Phase.IDLE
    val waiting get() = phase == Phase.THINKING

    fun start() {
        stop()
        listen()
    }

    private fun listen() {
        val id = ++generation
        phase = Phase.LISTENING
        status("Listening…", "Say “stop” to finish")
        speech.listen({ words ->
            if (id == generation) status("Listening…", words.take(64))
        }, { words ->
            if (id == generation) {
                ++generation
                phase = Phase.THINKING
                val text = words.trim().trimEnd('.', '?', '!')
                when {
                    text.isBlank() -> finish("No speech detected.")
                    text.equals("stop", true) || text.equals("cancel", true) ||
                        text.equals("stop listening", true) -> finish("Hands-free ended.")
                    text.length > 2000 -> finish("Try a shorter question.")
                    else -> request(text)
                }
            }
        }, { message -> if (id == generation) finish(message) })
    }

    fun command(text: String): Command? {
        if (timerPending && text.startsWith("make that ",true)) {
            val revised = Commands.parse("timer " + text.drop(10))
            if (revised is Command.Timer) return revised
        }
        return Commands.parse(text)
    }

    fun reply(text: String, timer: Boolean = false, exchange: Exchange? = null) {
        if (phase != Phase.THINKING) return
        timerPending = timer
        previous = exchange?.let { Exchange(it.question.take(320), it.reply.take(640)) }
        val id = ++generation
        phase = Phase.SPEAKING
        status("Speaking…", "Tap Stop to finish")
        speech.read(text, { if (generation == id) listen() },
            { if (generation == id) finish("No offline voice is available. You can still type.") })
    }

    fun stop() {
        ++generation
        phase = Phase.IDLE
        timerPending = false
        previous = null
        speech.stop()
    }

    private fun finish(reason: String) {
        stop()
        ended(reason)
    }
}
