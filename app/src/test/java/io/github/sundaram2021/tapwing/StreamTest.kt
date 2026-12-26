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
    @Test fun providerGuidanceSurvivesPartialCalculatorOutput() {
        val partial = event("output_text.delta", "CALCULATE 18*7")
        fun failed(json: String) = assertThrows(ConnectionIssue::class.java) {
            ChatPlan.events(Buffer().writeUtf8(partial + "data: $json\n\n"), calculator = true) {}
        }
        val limit = failed("""{"type":"response.failed","response":{"status":"failed",
            "error":{"code":"subscription_sharing_usage_limit_exceeded"}}}""".replace("\n", ""))
        assertEquals(Recovery.USAGE_LIMIT, limit.recovery)
        assertTrue(limit.hint.contains("Usage in ChatGPT settings"))
        assertEquals(Recovery.RETRY_LATER, failed(
            """{"type":"error","code":"subscription_sharing_usage_unavailable"}""").recovery)
        assertEquals(Recovery.CHANGE_MODEL, failed(
            """{"type":"response.error","error":{"code":"model_not_found"}}""").recovery)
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
