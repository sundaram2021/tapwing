package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** Only complete, local user utterances reach this grammar. Text payloads stay literal. */
sealed interface PhoneCommand {
    enum class Navigate : PhoneCommand { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }
    data class Scroll(val forward: Boolean) : PhoneCommand
    data object Numbers : PhoneCommand
    data class Grid(val cell: Int? = null) : PhoneCommand
    data object Hide : PhoneCommand
    data object MoveBar : PhoneCommand
    data object Read : PhoneCommand
    data class Confirm(val typing: Boolean, val search: Boolean = false) : PhoneCommand
    data class Target(val label: String, val pointOnly: Boolean) : PhoneCommand
    data class SearchHere(val query: String) : PhoneCommand
    data class Type(val text: String) : PhoneCommand
    data class Launch(val command: Command) : PhoneCommand
    data class Ask(val question: String) : PhoneCommand

    companion object {
        private val here = Regex("""^(?:please +)?search +(?:here|in +this +app)\b(?: +for\b)?""",RegexOption.IGNORE_CASE)
        // A malformed in-app request must never be forwarded to web search or a model.
        fun inAppSearch(raw: String) = here.containsMatchIn(raw.trimStart())
        private val target = Regex("""(tap|press|click|point to|show me where) (.{1,80})""")
        private val ask = Regex("""ask (?:chat ?gpt|chat g p t)[:,]? +(.+)""", RegexOption.IGNORE_CASE)
        private val compound = Regex("""\b(?:then|and (?:tap|press|go|open|launch|type|scroll))\b""")
        fun parse(raw: String): PhoneCommand? {
            if (raw.length !in 1..512 || !safeText(raw)) return null
            val value = raw.trim()
            ask.matchEntire(value)?.let { return Ask(it.groupValues[1]) }
            here.find(value)?.let {
                val rest = value.drop(it.value.length)
                if (!rest.startsWith(' ')) return null
                return rest.trim().takeIf { q -> q.length in 1..300 }?.let(::SearchHere)
            }
            if (value.startsWith("type ", true)) {
                return value.drop(5).trim().takeIf { it.length in 1..300 }?.let(::Type)
            }
            val key = value.lowercase(Locale.ROOT).trimEnd('.', '!', '?').removePrefix("please ")
            return when (key) {
                "home", "go home", "home screen" -> Navigate.HOME
                "back", "go back" -> Navigate.BACK
                "recent apps", "show recents", "switch apps" -> Navigate.RECENTS
                "show notifications", "open notifications" -> Navigate.NOTIFICATIONS
                "quick settings", "open quick settings" -> Navigate.QUICK_SETTINGS
                "scroll up", "page up" -> Scroll(false)
                "scroll down", "page down" -> Scroll(true)
                "move bar", "move the bar", "move voice bar", "move the voice bar" -> MoveBar
                "show numbers", "number buttons" -> Numbers
                "show grid", "grid", "show the grid", "grid dikhao", "ग्रिड दिखाओ" -> Grid()
                "hide grid", "hide numbers", "clear pointer", "dismiss numbers" -> Hide
                "read screen", "read the screen", "read controls" -> Read
                "confirm tap", "confirm typing" -> Confirm(key == "confirm typing")
                "confirm search" -> Confirm(true,true)
                else -> {
                    if (key.startsWith("grid ") || key.startsWith("zoom ") || key.startsWith("cell "))
                        return VoiceGrid.cell(key.substringAfter(' '))?.let { Grid(it) }
                    if (compound.containsMatchIn(key)) {
                        val one = TaskPlan.parse(value)?.singleOrNull() as? Step.Handoff ?: return null
                        return (one.command as? Command.Search)?.let { Launch(it) }
                    }
                    target.matchEntire(key)?.let {
                        return Target(it.groupValues[2].trim(), it.groupValues[1] !in listOf("tap","press","click"))
                    }
                    val step = TaskPlan.parse(value)?.singleOrNull() as? Step.Handoff ?: return null
                    Launch(step.command)
                }
            }
        }

        fun safeText(text: String) = text.none {
            it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
        }
    }
}

data class Control(
    val name: String, val id: String?, val left: Int, val top: Int, val right: Int, val bottom: Int,
    val editor: Boolean = false, val empty: Boolean = false
)
data class PhoneScreen(val app: String, val window: Int, val controls: List<Control>)

/** Short-lived numbered labels and one-use confirmation, scoped to the whole visible layout. */
class PhoneReview {
    private data class Snapshot(val screen: PhoneScreen, val until: Long)
    private data class Proposal(val snapshot: Snapshot, val index: Int, val text: String?, val search: Int?)
    data class Approved(val index: Int, val text: String?, val search: Int? = null)
    private var numbers: Snapshot? = null
    private var pending: Proposal? = null
    private val spoken = ("zero one two three four five six seven eight nine ten eleven twelve thirteen " +
        "fourteen fifteen sixteen seventeen eighteen nineteen twenty").split(' ')
    private val risky = Regex("""\b(?:done|yes|ok|save|archive|trash|email|forward|unfollow|leave|report|unsubscribe|block|join|follow|like|record|accept|reply|upload|download|donate|order|refund|withdraw|वॉलेट|हटाएँ|हटाएं|भेजें|पोस्ट|कॉल|भुगतान|खरीदें|इंस्टॉल|अनुमति|सेव|send|submit|post|publish|share|pay|transfer|checkout|buy|purchase|order|subscribe|accept|install|allow|grant|approve|confirm|agree|unlock|delete|erase|remove|clear|reset|sign|log|password|passcode|pin|otp|verify|verification|call|dial|emergency|disable|permission|uninstall|enable)\b""")
    private val digits = Regex("""\d{4}""")
    fun permitted(label: String): Boolean {
        val clean = label.trim().lowercase(Locale.ROOT)
        return clean.length in 1..80 && PhoneCommand.safeText(clean) &&
            !risky.containsMatchIn(clean) && !digits.containsMatchIn(clean) && !AppAccess.protectedField(clean,null)
    }

    fun clear() { numbers = null; pending = null }
    fun cancelPending() { pending = null }
    fun number(screen: PhoneScreen, now: Long) {
        clear()
        numbers = Snapshot(screen, now + 30000)
    }

    fun find(screen: PhoneScreen, label: String, now: Long): Int? {
        val key = label.lowercase(Locale.ROOT).removePrefix("number ")
        val n = key.toIntOrNull() ?: spoken.indexOf(key).takeIf { it >= 0 }
        if (n != null) {
            val map = numbers ?: return null
            if (map.screen != screen || now >= map.until) return null
            return (n - 1).takeIf { it in screen.controls.indices }
        }
        if (label.startsWith("number ")) return null
        return screen.controls.indices.singleOrNull { screen.controls[it].name.equals(label, true) }
    }

    fun stage(screen: PhoneScreen, index: Int, text: String?, now: Long, search: Boolean = false): Boolean {
        pending = null
        val control = screen.controls.getOrNull(index) ?: return false
        if (!permitted(control.name)) return false
        if (text != null && (!control.editor || !control.empty || text.isBlank() ||
                text.length > 300 || !PhoneCommand.safeText(text))) return false
        val button = if (search) {
            if (text == null || !control.name.substringBefore(' ').equals("search",true)) return false
            screen.controls.indices.singleOrNull { i ->
                i != index && !screen.controls[i].editor && screen.controls[i].name.equals("search",true)
            } ?: return false
        } else null
        pending = Proposal(Snapshot(screen, now + 15000), index, text,button)
        return true
    }

    fun take(screen: PhoneScreen, now: Long, typing: Boolean, search: Boolean = false): Approved? {
        val proposal = pending
        clear()
        if (proposal == null || now >= proposal.snapshot.until || screen != proposal.snapshot.screen ||
            typing != (proposal.text != null) || search != (proposal.search != null)) return null
        return Approved(proposal.index, proposal.text,proposal.search)
    }
}
