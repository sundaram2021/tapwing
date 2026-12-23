package io.github.sundaram2021.tapwing.core

/** A hint for the approved still image only. It is never an Android input event. */
data class Guide private constructor(val x: Float, val y: Float, val instruction: String) {
    companion object {
        private val pattern = Regex("""POINT ([0-9]{1,4}) ([0-9]{1,4}) (.{1,480})""")
        fun parse(value: String): Guide? {
            val (x,y,description) = pattern.matchEntire(value)?.destructured ?: return null
            val left = x.toInt()
            val top = y.toInt()
            if (left !in 0..1000 || top !in 0..1000 || description.isBlank()) return null
            return Guide(left / 1000f, top / 1000f, description.trim())
        }
    }
}
