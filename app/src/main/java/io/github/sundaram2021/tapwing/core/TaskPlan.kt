package io.github.sundaram2021.tapwing.core

/** Parsed only from a submitted request. Never feed attachments, partial speech or model output here. */
sealed interface Step {
    data class Lookup(val title: String) : Step
    data class Handoff(val command: Command) : Step
    data class Change(val change: DeviceChange) : Step
    data class Design(val subject: String, val edits: List<String>) : Step
    data class Rewrite(val edits: List<TextEdit.Change>) : Step
    data object AskVolume : Step
    data object Time : Step
    data object Date : Step

    fun summary() = when (this) {
        is Lookup -> "Look up $title today"
        is Handoff -> command.label()
        is Change -> when (change) {
            is DeviceChange.Volume -> "Media volume ${change.percent}%"
            is DeviceChange.Move -> "Move ${change.title} to tomorrow"
        }
        is Design -> "Create a poster"
        is Rewrite -> edits.joinToString(" → ") { it.label }
        AskVolume -> "Choose media volume"
        Time -> "Local time"
        Date -> "Today’s date"
    }
}

object TaskPlan {
    fun canMoveEvent(calendarGranted: Boolean, unlocked: Boolean, spoken: Boolean, voiceWrites: Boolean) =
        calendarGranted && unlocked && (!spoken || voiceWrites)

    private val polite = Regex("""^(?:(?:could|would|can) you |please |first )+""", RegexOption.IGNORE_CASE)
    private val separator = Regex("""(?:[,;.]? (?:and then|then) |; |,? and (?=(?:please |open |launch |set |start |move |make |turn |change |show |tell |what |draft |add |put |clean |search |find |use |create |volume |timer |alarm )))""", RegexOption.IGNORE_CASE)
    private val freeText = Regex("""^(?:text|sms|message|search|look up|find|maps|directions to|navigate to|calendar|new event) """, RegexOption.IGNORE_CASE)
    // Match an explicit Google search before splitting clauses. The rest is literal data.
    private val google = Regex(
        """^(?:(?:go to|open|launch) (?:the )?google(?: app)?,? (?:and then |and |then )?search(?: for| about)?|search (?:on )?google (?:for|about)|google search(?: for| about)?) +(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val onGoogle = Regex("""^search(?: for| about)? +(.+?) +on google[.!]?$""", RegexOption.IGNORE_CASE)
    private val lookup = Regex("""(?:what time is|when is|show me) (.{1,80}?) (?:on my calendar|on my calendar today|in my calendar)""", RegexOption.IGNORE_CASE)
    private val relativeMove = Regex("""move (?:that|this|it|that event|this event) to tomorrow[.!?]?""", RegexOption.IGNORE_CASE)
    fun refersToEvent(text: String) = relativeMove.matches(clean(text))


    fun volumeAnswer(text: String): Step.Change? {
        val answer = text.trim().trimEnd('.', '!')
        return (DeviceChange.parse("volume $answer") as? DeviceChange.Volume)?.let(Step::Change)
    }

    private fun clean(text: String) = text.trim().replaceFirst(polite, "")
    private fun clauses(text: String): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        for (match in separator.findAll(text)) {
            val clause = clean(text.substring(start, match.range.first)).trimEnd('.', '!', '?')
            if (clause.startsWith("move ", true) && !clause.endsWith(" to tomorrow", true)) continue
            if (clause.startsWith("when is ", true) && !lookup.matches(clause)) continue
            parts.add(clause)
            start = match.range.last + 1
            if (parts.size == 6) break
        }
        return parts + clean(text.substring(start))
    }

    fun posterEdits(text: String): List<String>? {
        val parts = clauses(text)
        if (parts.size !in 1..6) return null
        for (part in parts) {
            val action = PosterAction.parse(part)
            if (PosterAction.ink(part) != null) continue
            when (action) {
                PosterAction.BIGGER, PosterAction.SMALLER, PosterAction.FONT, PosterAction.COLOR,
                PosterAction.UNDO, PosterAction.REPLY -> Unit
                else -> return null
            }
        }
        return parts
    }

    fun parse(raw: String): List<Step>? {
        if (raw.length !in 1..2000 || raw.any { it.isISOControl() }) return null
        val text = clean(raw)
        if (raw.any { Character.getType(it) == Character.FORMAT.toInt() }) {
            if (raw.any { it != '\u200d' && Character.getType(it) == Character.FORMAT.toInt() }) return null
            val message = Commands.parse(text) as? Command.Message ?: return null
            return listOf(Step.Handoff(message))
        }
        val search = google.matchEntire(text) ?: onGoogle.matchEntire(text)
        if (search != null) {
            val query = search.groupValues[1].trim()
            if (text.length > 512 || query.isEmpty()) return null
            return listOf(Step.Handoff(Command.Search(query)))
        }
        // A conjunction in a message body or a query isn't authorization for a second action.
        if (freeText.containsMatchIn(text)) return Commands.parse(text)?.let { listOf(Step.Handoff(it)) }
        if (text.endsWith(" then",true) || text.endsWith(" and",true)) return null
        val parts = clauses(text)
        if (parts.size !in 1..6) return null
        val steps = mutableListOf<Step>()
        for ((index, part) in parts.withIndex()) {
            val phrase = part.trimEnd('.', '!', '?')
            val rest = parts.drop(index + 1)
            lookup.matchEntire(phrase)?.let {
                val title = it.groupValues[1].trim()
                val move = DeviceChange.parse("move $title to tomorrow") as? DeviceChange.Move ?: return null
                if (rest.isEmpty()) return steps + Step.Lookup(title)
                if (rest.size == 1 && refersToEvent(rest.single())) return steps + Step.Change(move)
                return null
            }
            Poster.requestedTitle(phrase)?.let { title ->
                val edits = if (rest.isEmpty()) emptyList() else posterEdits(rest.joinToString(" then ")) ?: return null
                return steps + Step.Design(title, edits)
            }
            if (edit(phrase) != null) {
                return steps + Step.Rewrite((listOf(phrase) + rest).map { edit(it) ?: return null })
            }
            if (freeText.containsMatchIn(part) && rest.isNotEmpty()) return null
            val step = when (phrase.lowercase()) {
                "what time is it", "tell me the time", "what's the time", "show me the time" -> Step.Time
                "what day is it", "tell me the date", "what's the date", "show me the date" -> Step.Date
                "set volume", "set media volume", "change media volume", "change the volume", "set the volume" -> Step.AskVolume
                else -> DeviceChange.parse(phrase)?.let(Step::Change)
                    ?: Commands.parse(if (freeText.containsMatchIn(part)) part else phrase)?.let(Step::Handoff)
                    ?: return null
            }
            steps.add(step)
        }
        return steps
    }

    private fun edit(text: String) = when (text.lowercase().trimEnd('.', '!')) {
        "clean up spaces", "clean up this text", "clean up the text", "clean it up" -> TextEdit.Change.CLEAN
        "make a bullet list", "make it a bullet list", "turn it into a bullet list" -> TextEdit.Change.BULLETS
        "make it uppercase", "uppercase", "make this uppercase" -> TextEdit.Change.UPPER
        "make it lowercase", "lowercase", "make this lowercase" -> TextEdit.Change.LOWER
        else -> null
    }
}
