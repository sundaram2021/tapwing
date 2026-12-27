package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** A bounded, explicitly dictated sequence in one foreground app. A payload always ends parsing. */
internal data class ScreenRoute(val app: String?, val steps: List<Action>) {
    sealed interface Action
    data class Tap(val label: String, val hold: Boolean = false) : Action
    data class Edit(val text: String) : Action
    data class Scroll(val direction: String) : Action
    data class Approve(val label: String) : Action

    companion object {
        private val start = Regex("""^(?:please |could you |can you |would you )+""",RegexOption.IGNORE_CASE)
        private val split = Regex(""",? +(?:then|and then|and|फिर|phir|aur|और) +(?=(?:tap|long press|press|click|select|scroll|swipe|type|focus|hold|likho|लिखो|टैप करो) )""",RegexOption.IGNORE_CASE)
        private val launch = Regex("""(?:open|launch|go to) (?:the )?(.{1,64}?)(?: app)?""",RegexOption.IGNORE_CASE)
        private val tap = Regex("""(tap|press|click|select|focus|long press|hold|टैप करो) (?:on )?(.{1,80})""")
        private val scroll = Regex("""(scroll|swipe) (left|right|up|down)""")
        private val invalid = Regex("""\b(?:then|and (?:open|launch|tap|type|delete|send|pay|post|call|confirm))\b|[;,]""")
        private val numbers = Regex("""(?:number )?(?:\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty)""")
        val consequential = setOf("send","send message","send email","post","publish","share","call","dial",
            "delete","delete message","delete photo","remove","save","archive","move to trash","submit",
            "like","follow","unfollow","reply","forward","record","upload","download","join","leave","done","ok","yes",
            "भेजें","पोस्ट करें","हटाएं","हटाएँ","कॉल करें","सेव करें")
        private val review = PhoneReview()

        fun parse(raw: String): ScreenRoute? {
            if (raw.length !in 1..512 || !PhoneCommand.safeText(raw)) return null
            var rest = raw.trim().replaceFirst(start,"")
            val approval = rest.lowercase(Locale.ROOT).trimEnd('.','!','।').removePrefix("confirm ")
            if (rest.startsWith("confirm ",true) && (approval in consequential ||
                    approval !in setOf("tap","typing","search") && review.permitted(approval) && !invalid.containsMatchIn(approval)))
                return ScreenRoute(null,listOf(Approve(approval)))
            val direct = rest.lowercase(Locale.ROOT).trimEnd('.','!','।').removeSuffix(" it")
            if (direct in consequential) return ScreenRoute(null,listOf(Tap(direct)))
            var app: String? = null
            val steps = mutableListOf<Action>()
            while (true) {
                if (steps.size == 5) return null
                if (rest.startsWith("type ",true) || rest.startsWith("likho ",true) || rest.startsWith("लिखो ")) {
                    if (app == null && steps.isEmpty()) return null
                    val text = rest.substringAfter(' ').trim()
                    if (text.length !in 1..300) return null
                    steps.add(Edit(text))
                    break
                }
                val join = split.find(rest)
                val part = LiveRequest.normalize(rest.take(join?.range?.first ?: rest.length).trim())
                val key = part.lowercase(Locale.ROOT).trimEnd('.','!','।')
                val opening = launch.matchEntire(part)
                val button = tap.matchEntire(key)
                val move = scroll.matchEntire(key)
                if (invalid.containsMatchIn(key)) return null
                when {
                    opening != null && app == null && steps.isEmpty() && join != null -> {
                        app = opening.groupValues[1].trim()
                        if (app.isEmpty() || key.contains(" search ") || key.endsWith(" and search")) return null
                    }
                    button != null -> {
                        val label = button.groupValues[2].trim()
                        val hold = button.groupValues[1] in listOf("hold","long press")
                        if (numbers.matches(label)) return null // Only the expiring numbered map can resolve these.
                        if (label in consequential) {
                            if (hold || join != null) return null
                        } else if (!review.permitted(label)) return null
                        steps.add(Tap(label,hold))
                    }
                    move != null -> {
                        val direction = move.groupValues[2]
                        steps.add(Scroll(if (move.groupValues[1] != "swipe") direction else when (direction) {
                            "left" -> "right"
                            "right" -> "left"
                            "up" -> "down"
                            else -> "up"
                        }))
                    }
                    else -> return null
                }
                if (join == null) break
                rest = rest.drop(join.range.last + 1)
            }
            return if (steps.isEmpty()) null else ScreenRoute(app,steps)
        }
    }
}

/** Map a spoken cell to actual exposed controls, never an unverified screen coordinate. */
internal object VoiceGrid {
    private val words = "zero one two three four five six seven eight nine".split(" ")
    fun cell(value: String): Int? = (value.toIntOrNull() ?: words.indexOf(value)).takeIf { it in 1..9 }
    fun select(controls: List<Control>, bounds: Control, cell: Int): List<Int> {
        val width = bounds.right - bounds.left
        val height = bounds.bottom - bounds.top
        if (width <= 0 || height <= 0 || cell !in 1..9) return emptyList()
        return controls.indices.filter { i ->
            val c = controls[i]
            val x = (c.left+c.right)/2 - bounds.left
            val y = (c.top+c.bottom)/2 - bounds.top
            x in 0 until width && y in 0 until height && 1 + x*3/width + 3*(y*3/height) == cell
        }
    }
}

/** Speech recognition often inserts spaces in compound app names. Never guess by substring. */
internal object AppNames {
    private val separators = Regex("""[ _-]+""")
    fun matches(label: String, requested: String): Boolean {
        if (label.isBlank() || requested.isBlank() || !PhoneCommand.safeText(label) || !PhoneCommand.safeText(requested))
            return false
        val key = requested.replace(separators,"")
        return key.isNotEmpty() && label.replace(separators,"").equals(key,true)
    }
}
