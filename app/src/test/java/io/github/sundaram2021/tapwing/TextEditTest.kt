package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.TextEdit
import io.github.sundaram2021.tapwing.core.TextEdit.Change
import org.junit.Assert.*
import org.junit.Test

class TextEditTest {
    @Test fun selectedTextIsNeverExecutedOrTruncated() {
        assertNull(TextEdit.accept(" "))
        assertNull(TextEdit.accept(null))
        assertNull(TextEdit.accept("x".repeat(4001)))
        assertEquals("open Camera", TextEdit.accept("open Camera"))
        assertEquals(" a ", TextEdit.accept(" a "))
    }

    @Test fun spaceCleanupKeepsParagraphsAndUnicode() {
        assertEquals("Coffee tomorrow\n\nनमस्ते 👋", Change.CLEAN.apply("  Coffee\t tomorrow \r\n\r\n नमस्ते 👋  "))
        assertEquals("TAP",Change.UPPER.apply("tap"))
        assertEquals("tap",Change.LOWER.apply("TAP"))
    }

    @Test fun bulletFormattingIsIdempotent() {
        val list = "• milk\n• oats"
        assertEquals(list,Change.BULLETS.apply("milk\n\n oats"))
        assertEquals(list,Change.BULLETS.apply(list))
    }
}
