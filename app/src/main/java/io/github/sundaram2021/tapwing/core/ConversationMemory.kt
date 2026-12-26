package io.github.sundaram2021.tapwing.core

/** Session-owned RAM only. Submit completed plain chat, never shared content or auth data. */
class ConversationMemory {
    private val turns = ArrayDeque<Exchange>()
    private var latest: Exchange? = null

    val history: List<Exchange> @Synchronized get() = turns.toList()
    val previous: Exchange? @Synchronized get() = latest

    @Synchronized fun remember(question: String, reply: String) {
        // An excluded turn must not silently fall back to unrelated earlier context.
        latest = null
        if (!eligible(question) || !eligible(reply)) return
        val turn = Exchange(question.prefix(320), reply.prefix(640))
        if (turns.size == 8) turns.removeFirst()
        turns.addLast(turn)
        latest = turn
    }

    @Synchronized fun clear() {
        turns.clear()
        latest = null
    }

    private fun String.prefix(limit: Int): String =
        trim().take(limit).dropLastWhile { it.isHighSurrogate() }

    private fun eligible(text: String) =
        text.length <= 10_000 && text.isNotBlank() && !sensitive.containsMatchIn(text)

    private companion object {
        // Defense in depth, not a substitute for excluding sensitive sources at the caller.
        val sensitive = Regex(
            """\b(password|passcode|passwd|pin|otp|secret|token|bearer|authorization|""" +
                """api[ _-]?key|(?:access|refresh|id)[ _-]?token|client[ _-]?secret|""" +
                """verification code|private key|data:image|base64)\b|""" +
                """\b(sk-|gh[pousr]_|github_pat_|eyJ)|[?&]code=|[A-Za-z0-9_+/=-]{40,}""",
            RegexOption.IGNORE_CASE
        )
    }
}
