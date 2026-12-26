package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.ConversationMemory
import io.github.sundaram2021.tapwing.core.Exchange
import org.junit.Assert.*
import org.junit.Test

class ConversationMemoryTest {
    private val memory = ConversationMemory()

    @Test fun evictsWholeTurnsInOrder() {
        repeat(20) { memory.remember("question $it", "answer $it") }
        assertEquals((12..19).map { Exchange("question $it", "answer $it") }, memory.history)
        assertEquals(memory.history.last(), memory.previous)
    }

    @Test fun boundsBothSidesWithoutSplittingSurrogatePairs() {
        val question = "ask ".repeat(79) + "why"
        val reply = "say ".repeat(160)
        memory.remember("  $question\uD83D\uDE00", reply + "more")
        assertEquals(Exchange(question, reply), memory.previous)
    }

    @Test fun clearResetsOnlyThisSessionAndAllowsReuse() {
        memory.remember("first", "one")
        val snapshot = memory.history
        assertTrue(ConversationMemory().history.isEmpty())
        memory.clear()
        memory.clear()
        assertTrue(memory.history.isEmpty())
        assertNull(memory.previous)
        memory.remember("second", "two")
        assertEquals(listOf(Exchange("first", "one")), snapshot)
        assertEquals(listOf(Exchange("second", "two")), memory.history)
    }

    @Test fun excludesBothSidesEvenWhenSensitiveMarkerIsBeyondPreview() {
        val excluded = listOf(" ", "a ".repeat(5001), "data:image/png;base64,example",
            "Bearer example", "access_token=example", "sk-example", "my API key",
            "a ".repeat(400) + "PASSWORD: example")
        memory.remember("first", "one")
        for (text in excluded) {
            memory.remember(text, "answer")
            assertNull(memory.previous)
            memory.remember("question", text)
            assertNull(memory.previous)
        }
        assertEquals(listOf(Exchange("first", "one")), memory.history)
    }
}
