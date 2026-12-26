package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.cloud.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class StreamTest {
    private fun event(type: String, delta: String = "") =
        "data: " + JSONObject().put("type","response.$type").put("delta",delta).toString()+"\n\n"
    private val prefix = event("output_text.delta","ACTION open ")
    @Test fun showEarlyButWaitForComplete() {
        val seen = mutableListOf<String>()
        val stream = Buffer().writeUtf8(prefix+event("output_text.delta","Camera")+event("completed"))
        assertEquals("ACTION open Camera", ChatPlan.events(stream) { seen.add(it) })
        assertTrue(seen.first().startsWith("ACTION"))
    }
    @Test fun truncatedOrRejectedActionsNeverComplete() {
        for (tail in listOf("", "data: {", "data: {\n", "data: [DONE]\n",event("failed"),event("incomplete"))) {
            assertThrows(ConnectionIssue::class.java) {
                ChatPlan.events(Buffer().writeUtf8(prefix+tail)) {}
            }
        }
    }
    @Test fun eachTextPartHasItsOwnDoneEvent() {
        fun part(value: String) = event("output_text.delta", value) +
            """data: {"type":"response.output_text.done","text":"$value"}""" + "\n"
        val stream = part("hello ") + part("world") + event("completed")
        assertEquals("hello world", ChatPlan.events(Buffer().writeUtf8(stream)) {})
    }

    @Test fun veryLongOutputIsBounded() {
        assertThrows(ConnectionIssue::class.java) {
            ChatPlan.events(Buffer().writeUtf8(event("output_text.delta","z".repeat(10001)))) {}
        }
    }
}
