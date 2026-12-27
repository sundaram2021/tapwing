package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** Only a completed, local user request can start a live action. A query is never parsed recursively. */
sealed interface LiveRequest {
    data class Search(val app: String?, val query: String, val playFirst: Boolean = false) : LiveRequest
    data object Incomplete : LiveRequest

    companion object {
        private fun pattern(s: String) = Regex(s,RegexOption.IGNORE_CASE)
        private val polite = pattern("""^(?:(?:please|can you|could you|would you|ज़रा|जरा) +)+""")
        private val openSearch = pattern("""^(?:open|launch|go to) (?:the )?(.{1,64}?)(?: app)?(?:,? (?:and then |and |then )?)(?:do (?:a )?)?search\b(?: (?:for|about)\b)? *(.*)$""")
        private val explicit = pattern("""^search (?:in|on) (.{1,64}?) (?:for|about) (.+)$""")
        private val named = pattern("""^(?:search (?:on )?(you ?tube|google)(?: for| about)?|(you ?tube|google) search(?: for| about)?) +(.*)$""")
        private val suffix = pattern("""^search(?: for| about)? (.+?) (?:on|in) (.{1,64})$""")
        private val here = pattern("""^search (?:here|in this app)(?: for)?(?: (.*))?$""")
        private val hindi = pattern("""^(.{1,64}?) (?:(?:खोलो|खोल कर|खोलकर|khol(?:o|kar)|open karo) (?:और |aur |and )?)?(?:(?:पर|पे|par|pe) )?(.+?) (?:सर्च|search|खोज)(?: करो| karo| कर दो| kar do|ो)$""")
        private val play = pattern("""(?:,? (?:and then|then|and) (?:play|open) (?:the )?(?:first|1st) (?:video|result|one)| (?:aur pehla video chalao|और पहला वीडियो चलाओ))$""")
        private val key = pattern("""(?:and |then |,|;|\b(?:open|type|send|tap|press)\b)""")
        private fun name(raw: String): String = when(raw.trim().lowercase(Locale.ROOT)) {
            "यूट्यूब","यू ट्यूब","you tube","youtube" -> "YouTube"
            "गूगल","google" -> "Google"
            "व्हाट्सएप","व्हाट्सऐप","whats app","whatsapp" -> "WhatsApp"
            else -> raw.trim()
        }

        fun parse(raw: String): LiveRequest? {
            val s = raw.trim().replaceFirst(polite,"").trimEnd('.', '!', '।')
            if (s.length > 512 || !PhoneCommand.safeText(s)) return null
            if (s.startsWith("ask ",true) || s.startsWith("type ",true) || s.startsWith("tap ",true)) return null
            fun search(app: String?, value: String): LiveRequest {
                val where = app?.let(::name)
                val first = where == "YouTube" && play.containsMatchIn(value)
                val q = (if (first) value.replaceFirst(play,"") else value).trim()
                if (q.length !in 1..300 || q.equals("for",true) ||
                    where != null && (where.isEmpty() || key.containsMatchIn(where))) return Incomplete
                return Search(where,q,first)
            }
            here.matchEntire(s)?.let { return search(null,it.groupValues[1]) }
            openSearch.matchEntire(s)?.let {
                // An installed app may itself end in the word Search.
                if (it.groupValues[2].isEmpty() && s.endsWith(" search",true) &&
                    !s.endsWith(" and search",true) && !s.endsWith(" then search",true)) return null
                return search(it.groupValues[1],it.groupValues[2])
            }
            explicit.matchEntire(s)?.let { return search(it.groupValues[1],it.groupValues[2]) }
            suffix.matchEntire(s)?.let { return search(it.groupValues[2],it.groupValues[1]) }
            named.matchEntire(s)?.let {
                return search(it.groupValues[1].ifEmpty { it.groupValues[2] },it.groupValues[3])
            }
            val first = play.find(s)
            hindi.matchEntire(first?.let { s.take(it.range.first) } ?: s)?.let {
                return search(it.groupValues[1],it.groupValues[2] + first?.value.orEmpty())
            }
            return null
        }

        private val opening = pattern("""^(.{1,60}?) (?:खोलो|खोल दो|kholo|khol do|open karo)$""")
        private val pressing = pattern("""^(.{1,80}?) (?:पर |पे |pe |par )?(?:टैप करो|क्लिक करो|tap karo|click karo)$""")
        private val type = pattern("""^(?:लिखो|टाइप करो|likho|type karo) (.+)$""")
        private val openEnglish = pattern("""^(?:open|launch|go to) (you ?tube|google|whats app|यूट्यूब|गूगल)(?: app)?$""")
        fun normalize(raw: String): String {
            val s = raw.trim().replaceFirst(polite,"").trimEnd('.', '!', '।')
            if (s.length !in 1..512 || !PhoneCommand.safeText(raw)) return raw
            if (s.startsWith("type ",true) || s.startsWith("ask ",true) || s.startsWith("search ",true)) return raw
            when (s.lowercase(Locale.ROOT)) {
                "पीछे जाओ","वापस जाओ","piche jao","peeche jao","wapas jao" -> return "go back"
                "होम","होम पर जाओ","home pe jao","home jao" -> return "go home"
                "नीचे जाओ","नीचे स्क्रॉल करो","neeche jao","niche jao","scroll neeche" -> return "scroll down"
                "ऊपर जाओ","ऊपर स्क्रॉल करो","upar jao","scroll upar" -> return "scroll up"
                "नंबर दिखाओ","numbers dikhao","number dikhao" -> return "show numbers"
                "समय बताओ","टाइम बताओ","time batao","kitne baje hain","कितने बजे हैं" -> return "what time is it"
                "रुको","ruko","सुनना रोको" -> return "pause"
                "बंद करो","बंद कर दो","band karo","band kar do" -> return "stop"
            }
            type.matchEntire(s)?.let { return "type " + it.groupValues[1] }
            pressing.matchEntire(s)?.let { return "tap " + it.groupValues[1] }
            (opening.matchEntire(s) ?: openEnglish.matchEntire(s))?.let { return "open " + name(it.groupValues[1]) }
            return raw
        }

        private val question = pattern("""^(?:what(?:'s| is| are| does| can| do| was)|why|how|when|who|where|explain|tell me about|क्या|क्यों|कैसे|कौन|कब|कहाँ|kya|kaise|kyun|kaun|kab)\b""")
        fun isQuestion(text: String) = text.length in 3..512 && PhoneCommand.safeText(text) &&
            question.containsMatchIn(text.trim())
    }
}
