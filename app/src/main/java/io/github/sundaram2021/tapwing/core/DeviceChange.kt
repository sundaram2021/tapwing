package io.github.sundaram2021.tapwing.core

import java.time.Instant
import java.time.ZoneId

/** Direct changes are parsed only from the user's own final input, never model proposals. */
sealed interface DeviceChange {
    data class Volume(val percent: Int) : DeviceChange
    data class Move(val title: String) : DeviceChange

    companion object {
        private val volume = Regex("""(?:(?:set|change) )?(?:the |my )?(?:media )?volume (?:to )?(\d{1,3}|[a-z]+(?:[ -][a-z]+)??)(?:%| percent)?""", RegexOption.IGNORE_CASE)
        private val move = Regex("""move (.{1,80}) to tomorrow""", RegexOption.IGNORE_CASE)
        fun parse(text: String): DeviceChange? {
            if (text.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
            volume.matchEntire(text)?.let {
                return Commands.percentage(it.groupValues[1])?.let(::Volume)
            }
            val title = move.matchEntire(text)?.groupValues?.get(1)?.trim() ?: return null
            return if (title.lowercase() in setOf("", "it", "that", "this", "that event", "this event")) null else Move(title)
        }
    }
}

data class TimeSlot(val start: Long, val end: Long) {
    fun tomorrow(zone: ZoneId): TimeSlot? {
        val from = Instant.ofEpochMilli(start).atZone(zone)
        val until = Instant.ofEpochMilli(end).atZone(zone)
        if (end <= start || from.toLocalDate() != until.toLocalDate()) return null
        val next = from.toLocalDateTime().plusDays(1)
        if (zone.rules.getValidOffsets(next).size != 1) return null
        val moved = next.atZone(zone)
        val finish = moved.plus(java.time.Duration.ofMillis(end - start))
        if (finish.toLocalDateTime() != until.toLocalDateTime().plusDays(1)) return null
        return TimeSlot(moved.toInstant().toEpochMilli(), finish.toInstant().toEpochMilli())
    }
}
