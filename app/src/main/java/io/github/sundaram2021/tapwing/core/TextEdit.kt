package io.github.sundaram2021.tapwing.core

import java.util.Locale

/** Caller text is data only. Reject oversized inputs so replacement cannot truncate a selection. */
object TextEdit {
    const val LIMIT = 4000

    fun accept(text: CharSequence?): String? =
        text?.takeIf { it.length in 1..LIMIT && it.isNotBlank() }?.toString()

    enum class Change(val label: String) {
        CLEAN("Clean up spaces"), BULLETS("Make a bullet list"), UPPER("UPPERCASE"), LOWER("lowercase");

        fun apply(original: String): String = when (this) {
            CLEAN -> original.trim().lines().joinToString("\n") { it.trim().replace(spaces," ") }
            BULLETS -> original.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString("\n") { "• " + it.removePrefix("• ") }
            UPPER -> original.uppercase(Locale.getDefault())
            LOWER -> original.lowercase(Locale.getDefault())
        }
    }

    private val spaces = Regex("""[ \t]+""")
}
