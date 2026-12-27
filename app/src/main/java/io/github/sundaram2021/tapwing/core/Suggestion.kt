package io.github.sundaram2021.tapwing.core

/** A completed response can propose ordinary Android handoffs only. Never parse it as user input. */
class Suggestion private constructor(private val commands: List<Command>, private val index: Int) {
    val command get() = commands[index]
    val label get() = command.label()
    val position get() = "Step ${index + 1} of ${commands.size}"
    fun next(): Suggestion? =
        if (index < commands.lastIndex) Suggestion(commands, index + 1) else null

    companion object {
        fun fromCompleted(text: String): Suggestion? {
            val commands = Proposals.plan(text) ?: Proposals.parse(text)?.let { listOf(it) } ?: return null
            if (commands.any { command ->
                    val display = command.label()
                    display.length > 180 || display.any { Character.getType(it) == Character.FORMAT.toInt() }
                }) return null
            return Suggestion(commands,0)
        }
    }
}

class SuggestionReview {
    private var pending: Suggestion? = null
    private var expiry = 0L
    fun offer(suggestion: Suggestion, now: Long) {
        pending = suggestion
        expiry = now + 30000
    }
    fun cancel() { pending = null }
    fun confirm(now: Long): Suggestion? {
        val step = pending
        cancel()
        return step?.takeIf { now < expiry }
    }
}
