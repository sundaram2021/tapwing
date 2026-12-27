package io.github.sundaram2021.tapwing.core

/** Keep the most recent request. A canceled request can never publish its preview. */
class Revision {
    private var current = 0L
    @Synchronized fun next(): Long = ++current
    @Synchronized fun valid(id: Long): Boolean = id == current
    @Synchronized fun consume(id: Long): Boolean {
        if (current != id) return false
        ++current
        return true
    }
}

enum class Link { OFFLINE, CONSTRAINED, NORMAL }
data class FrameBudget(val edge: Int, val maxBytes: Int, val quality: Int) {
    companion object {
        fun forDevice(lowRam: Boolean, link: Link): FrameBudget =
            if (lowRam || link != Link.NORMAL) FrameBudget(576, 24 * 1024, 61)
            else FrameBudget(1024, 88 * 1024, 76)
    }
}

/** Only accept one complete proposal. It will still require a separate explicit confirmation. */
object Proposals {
    /** Separate envelope for an ordered set of Android handoffs, never direct changes. */
    fun plan(answer: String): List<Command>? {
        if (!answer.startsWith("PLAN\n") || answer.length > 3000) return null
        val lines = answer.drop(5).split('\n')
        if (lines.size !in 2..6) return null
        return lines.map { line ->
            if (line.any { Character.getType(it) == Character.FORMAT.toInt() }) return null
            Commands.parse(line) ?: return null
        }
    }

    fun parse(answer: String): Command? {
        val trimmed = answer.trim()
        if (!trimmed.startsWith("ACTION ") || '\n' in trimmed) return null
        return Commands.parse(trimmed.removePrefix("ACTION "))
    }
}
