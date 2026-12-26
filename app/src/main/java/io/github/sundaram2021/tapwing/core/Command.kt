package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** Small, closed vocabulary. No arbitrary Intents, URLs, or shell commands from a model. */
sealed interface Command {
    data class Open(val app: String) : Command
    data class Search(val text: String) : Command
    data class Maps(val query: String) : Command
    data class Timer(val seconds: Int) : Command
    data class Alarm(val hour: Int, val minute: Int) : Command
    data class Dial(val number: String) : Command
    data class Message(val number: String, val body: String) : Command
    data class Event(val title: String) : Command
    data class Settings(val page: String) : Command

    fun label(): String = when (this) {
        is Open -> "Open $app"
        is Search -> "Search for $text"
        is Maps -> "Find $query in Maps"
        is Timer -> "Set a timer for " + when {
            seconds % 3600 == 0 -> "${seconds/3600} h"
            seconds % 60 == 0 -> "${seconds/60} min"
            else -> "$seconds sec"
        }
        is Alarm -> "Set alarm for %02d:%02d".format(Locale.ROOT, hour, minute)
        is Dial -> "Dial $number"
        is Message -> "Draft to $number\n$body"
        is Event -> "New calendar draft\n$title"
        is Settings -> "Open $page settings"
    }
}

object Commands {
    private val duration = Regex("""(?:(?:start|set) (?:a |an )?)?(?:timer (?:for )?)?(\d{1,5}|[a-z]+)[ -]*(seconds?|secs?|minutes?|mins?|hours?|hrs?)(?: timer)?""")
    private val counts = listOf("one","two","three","four","five","six","seven","eight","nine","ten",
        "eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen","twenty")
        .mapIndexed { i, word -> word to i + 1 }.toMap() + mapOf("thirty" to 30, "forty" to 40, "fifty" to 50,
            "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    internal fun percentage(value: String): Int? {
        val text = value.lowercase(Locale.ROOT).replace('-', ' ')
        if (text == "one hundred") return 100
        if (text == "zero") return 0
        val tens = counts[text.substringBefore(' ')] ?: return text.toIntOrNull()?.takeIf { it in 0..100 }
        if (' ' !in text) return tens
        val ones = counts[text.substringAfter(' ')] ?: return null
        return if (tens >= 20 && ones < 10) tens + ones else null
    }
    private val clock = Regex("""(?:set (?:an? )?)?alarm (?:for |at )?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""")
    private val phone = Regex("""\+?[0-9][0-9() -]{1,21}[0-9]""")
    private val message = Regex("""(?:text|sms|message) (\+?\d{3,15}) (.+)""", RegexOption.IGNORE_CASE)
    private val pages = mapOf(
        "wifi" to "Wi-Fi", "wi-fi" to "Wi-Fi", "wi fi" to "Wi-Fi",
        "bluetooth" to "Bluetooth", "display" to "display", "sound" to "sound",
        "battery" to "battery", "accessibility" to "accessibility", "settings" to "system"
    )
    private val verbs = listOf("search for ", "search ", "look up ", "find ", "maps ", "directions to ",
        "navigate to ", "calendar ", "new event ", "call ", "dial ", "open ", "launch ")

    /** A miss stays a miss. Never execute an approximate app match or an unfinished transcript. */
    fun parse(raw: String): Command? {
        if (raw.length !in 1..512 || raw.any { it.isISOControl() }) return null
        val value = raw.trim()
        val key = value.lowercase(Locale.ROOT)
        val page = key.removePrefix("open ").removeSuffix(" settings")
        pages[page]?.let { return Command.Settings(it) }
        message.matchEntire(value)?.let { return Command.Message(it.groupValues[1], it.groupValues[2]) }
        if (key.contains("timer")) duration.matchEntire(key)?.let {
            val count = it.groupValues[1]
            val n = count.toIntOrNull() ?: counts[count] ?: return null
            val seconds = n * when (it.groupValues[2].first()) { 'h' -> 3600; 'm' -> 60; else -> 1 }
            return if (seconds in 1..86400) Command.Timer(seconds) else null
        }
        clock.matchEntire(key)?.let {
            var h = it.groupValues[1].toInt()
            val m = it.groupValues[2].toIntOrNull() ?: 0
            val period = it.groupValues[3]
            if (period.isNotEmpty()) {
                if (h !in 1..12) return null
                h = h % 12 + if (period == "pm") 12 else 0
            }
            return if (h in 0..23 && m in 0..59) Command.Alarm(h, m) else null
        }
        val verb = verbs.firstOrNull { key.startsWith(it) } ?: return null
        val tail = value.drop(verb.length).trim().takeIf { it.isNotEmpty() } ?: return null
        return when (verb) {
            "search for ", "search ", "look up " -> Command.Search(tail)
            "maps ", "directions to ", "navigate to ", "find " -> Command.Maps(tail)
            "calendar ", "new event " -> Command.Event(tail)
            "call ", "dial " -> if (phone.matches(tail)) Command.Dial(tail) else null
            else -> if (tail.length <= 80) Command.Open(tail) else null
        }
    }
}
