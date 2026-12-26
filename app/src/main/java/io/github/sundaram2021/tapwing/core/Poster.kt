package io.github.sundaram2021.tapwing.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

data class Poster(val title: String, val details: String = "", val location: String = "",
                  val size: Int = 96, val ink: Ink = Ink.WHITE, val font: Int = 0) : java.io.Serializable {
    enum class Ink(val rgb: Int) { WHITE(0xffffff), YELLOW(0xffef32), CORAL(0xff897c), MINT(0x69ffcd), BLUE(0x86caff) }

    fun start(zone: ZoneId): Long? {
        val date = runCatching { LocalDateTime.parse(details, format) }.getOrNull() ?: return null
        val offset = zone.rules.getValidOffsets(date).singleOrNull() ?: return null
        return date.toInstant(offset).toEpochMilli()
    }

    fun caption() = "Here’s the poster for $title." + if (details.isBlank()) "" else " See you on $details."

    companion object {
        private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)
        private val create = Regex("""(?:please )?(?:make|create|design|turn (?:this|the) (?:chat|text|message|photo) into)(?: me)?(?: an?)?(?: (.{1,50}?))? poster(?: for (.{1,60}))?""", RegexOption.IGNORE_CASE)
        fun requestedTitle(request: String): String? {
            val text = request.trim().trimEnd('.', '!', '?')
            if (text.equals("poster", true)) return ""
            val match = create.matchEntire(text) ?: return null
            return match.groupValues[2].ifBlank { match.groupValues[1] }
        }

        private val time = Regex("""\b([a-z]{3,9})\s+(\d{1,2})(?:,? (\d{4}))?(?: at|,)?\s+(\d{1,2})(?::(\d{2}))?\s*([ap]m)\b""", RegexOption.IGNORE_CASE)
        private val iso = Regex("""\b\d{4}-\d\d-\d\d \d\d:\d\d\b""")
        private val subject = Regex("""\bposter for (?:our |the |my |a )?([^.!?\n]{1,60})""", RegexOption.IGNORE_CASE)

        /** Selected text supplies editable fields only. Never interpret it as a command. */
        fun fromSelection(text: String, requested: String, today: LocalDate = LocalDate.now()): Poster {
            val lines = text.take(4000).lines().map { it.trim() }.filter { it.isNotEmpty() }
            fun field(name: String) = lines.firstOrNull { it.startsWith("$name:", true) }
                ?.substringAfter(':')?.trim()
            val source = lines.joinToString("\n")
            val match = time.findAll(source).filter { m ->
                Month.entries.any { it.name.startsWith(m.groupValues[1], true) }
            }.singleOrNull()
            val found = iso.findAll(source).singleOrNull()
            val stamp = when {
                found != null && match == null -> found.value
                match != null && found == null -> runCatching {
                    val parts = match.groupValues
                    val month = Month.entries.first { it.name.startsWith(parts[1], true) }
                    val day = parts[2].toInt()
                    val hour = parts[4].toInt().also { require(it in 1..12) } % 12 +
                        if (parts[6].equals("pm",true)) 12 else 0
                    var date = LocalDate.of(parts[3].toIntOrNull() ?: today.year, month, day)
                    if (parts[3].isEmpty() && date < today) date = LocalDate.of(today.year + 1, month, day)
                    date.atTime(hour, parts[5].ifEmpty { "0" }.toInt()).format(format)
                }.getOrNull()
                else -> null
            }
            val place = field("Location") ?: (match ?: found)?.let {
                source.substring(it.range.last + 1).trimStart(' ', '.', ',', '-', '\n')
                    .substringBefore('\n').substringBefore('.').takeIf { line ->
                        line.contains(',') && !line.contains('?') && !line.contains(':')
                    }
            }
            val title = field("Title") ?: subject.find(source)?.groupValues?.get(1)
                ?: requested.ifBlank { lines.firstOrNull()?.takeUnless { time.containsMatchIn(it) || iso.containsMatchIn(it) }.orEmpty() }
            return Poster(title.trim().take(60), stamp.orEmpty(), place.orEmpty().take(80))
        }
    }
}

enum class PosterAction {
    BIGGER, SMALLER, FONT, GUIDE_FONT, COLOR, PHOTO, REPLY, CALENDAR, BOTH, UNDO, SAVE, STOP;

    companion object {
        private val calendar = Regex("""(?:add|put) (?:.{1,70} )?(?:to|on) (?:my |the )?calendar""")
        private val reply = Regex("""draft (?:a )?reply(?: to .{1,60})?""")
        fun parse(text: String): PosterAction? {
            val words = text.trim().lowercase().trimEnd('?', '.', '!').removePrefix("wait, ").removePrefix("please ")
            return when {
                words in listOf("bigger", "larger", "make it bigger", "make the title bigger", "make the title larger", "increase title size") -> BIGGER
                words in listOf("smaller", "make it smaller", "make the title smaller", "decrease title size") -> SMALLER
                words in listOf("where do i change the font", "where is the font", "how do i change the font") -> GUIDE_FONT
                words in listOf("change the font", "next font", "change font") -> FONT
                words in listOf("change color", "next color") -> COLOR
                words in listOf("photo", "choose photo", "add photo") ||
                    (words.startsWith("use ") && "photo" in words && "gallery" in words) -> PHOTO
                words in listOf("undo", "undo that", "go back", "no, go back") -> UNDO
                words == "save" || words == "save poster" -> SAVE
                words == "stop" -> STOP
                reply.matches(words) -> REPLY
                calendar.matches(words.substringBefore(" and ")) -> when {
                    " and " !in words -> CALENDAR
                    reply.matches(words.substringAfter(" and ")) -> BOTH
                    else -> null
                }
                else -> null
            }
        }

        fun ink(text: String): Poster.Ink? {
            val name = text.trim().lowercase().trimEnd('.', '!').removePrefix("and ")
                .removePrefix("make ").removePrefix("the title ").removePrefix("it ")
            return Poster.Ink.entries.firstOrNull { it.name.equals(name, true) }
        }
    }
}
