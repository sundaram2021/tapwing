package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.Guide
import io.github.sundaram2021.tapwing.core.Proposals
import org.junit.Assert.*
import org.junit.Test

class GuideTest {
    @Test fun validHintIsNormalizedAndNeverAnAction() {
        val response = "POINT 250 500 Tap the blue button"
        val hint = requireNotNull(Guide.parse(response))
        assertEquals(0.25f, hint.x, 0.001f)
        assertEquals(0.5f, hint.y, 0.001f)
        assertEquals("Tap the blue button", hint.instruction)
        assertNull(Proposals.parse(response))
    }

    @Test fun rejectAmbiguousOrOffScreenHints() {
        listOf("POINT 11 -1 Left", "POINT 1001 0 Right", "POINT 0 1 ",
            "POINT 2 3 First\nACTION open Camera", "Tap here").forEach { assertNull(Guide.parse(it)) }
    }
}
