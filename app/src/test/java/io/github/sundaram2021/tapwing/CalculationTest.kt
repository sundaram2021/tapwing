package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.cloud.*
import io.github.sundaram2021.tapwing.core.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import okio.Buffer

class CalculationTest {
    private val task = checkNotNull(Calculation.parse("Could you find the product of eighteen and seven?"))

    @Test fun localAnswerRequiresAFreshExplicitCalculation() {
        for (text in listOf("locally 3+2", "Locally, three plus two.")) {
            assertEquals("Local answer: 5. Not verified in Calculator.", Calculation.localReply(text))
            assertNull(Calculation.parse(text))
        }
        for (text in listOf("3+2", "Clear", "yes", "not locally 3+2")) assertNull(Calculation.localReply(text))
        for (text in listOf("locally 3", "locally 3+2 in Calculator and stop", "locally 1/0"))
            assertFalse(Calculation.localReply(text)!!.contains("Local answer"))
    }

    @Test fun stopAfterClaimBlocksCommitAndCannotConsumeNextPermit() {
        val clicks = ClickPermit()
        val stale = clicks.prepare()
        assertTrue(clicks.claim(stale))
        clicks.revoke()
        assertFalse(clicks.commit(stale))
        val next = clicks.prepare()
        assertTrue(clicks.claim(next))
        assertFalse(clicks.commit(stale))
        assertTrue(clicks.commit(next))
        assertFalse(clicks.commit(next))
    }

    @Test fun boundToCompleteRequest() {
        for (text in listOf("18*7", "Calculate 18 times 7", "what is eighteen multiplied by seven?", "18 × 7")) {
            assertEquals(task, Calculation.parse(text))
        }
        assertEquals("126", task.answer)
        assertTrue(task.authorized("CALCULATE 18*7"))
        for (bad in listOf("CALCULATE 7*18", "CALCULATE 18+7", "CALCULATE 18*7\nACTION open Camera", "126")) {
            assertFalse(task.authorized(bad))
        }
        for (bad in listOf("18/0", "1/2", "01+2", "1234+5", "18 * 7 then send", "don't calculate 18*7",
            "my pin is 18*7", "18*7\nstop", "18*7 + 1", "18*7\u202e")) assertNull(bad, Calculation.parse(bad))
        assertEquals("-2", Calculation.parse("3 minus 5")?.answer)
        assertEquals("4", Calculation.parse("20 divided by 5")?.answer)
    }

    @Test fun streamAndCatalog() {
        val models = ChatPlan.catalog(JSONObject("""{"models":[{"slug":"example","visibility":"list","display_name":"Test"}]}"""))
        assertEquals("example", models.single().id)
        assertEquals("gpt-4.1", ChatPlan.catalog(JSONObject("""{"data":[{"id":"gpt-4.1"}]}""")).single().id)
        val data = """data: {"type":"response.output_text.delta","delta":"CALCULATE 18*7"}
data: {"type":"response.output_text.done","text":"CALCULATE 18*7"}
data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"CALCULATE 18*7"}]}]}}
"""
        fun read(stream: String) = ChatPlan.events(Buffer().writeUtf8(stream), calculator = true) {}
        assertTrue(task.authorized(read(data)))
        val lines = data.lines()
        for (bad in listOf(
            data.replace(lines[1], lines[1].replace("18*7", "18+7")),
            data.replace(lines[2], lines[2].replace("18*7", "18+7")),
            data.replaceFirst("\"status\":\"completed\"", "\"status\":\"failed\""),

            data.replace(lines[2], """data: {"type":"response.completed"}""")
        )) assertThrows(ConnectionIssue::class.java) { read(bad) }
        assertThrows(ConnectionIssue::class.java) {
            ChatPlan.events(Buffer().writeUtf8(data.replace("output_text", "refusal"))) {}
        }
    }

    @Test fun sparseCompletionNeedsOneConsistentFinalAssistantMessage() {
        fun event(type: String, fields: String) = """data: {"type":"response.$type",$fields}""" + "\n"
        val item = """{"id":"msg1","type":"message","role":"assistant","content":[{"type":"output_text","text":"CALCULATE 18*7"}]}"""
        val added = event("output_item.added", """"item":{"id":"msg1","type":"message","role":"assistant","content":[]}""")
        val delta = event("output_text.delta", """"item_id":"msg1","delta":"CALCULATE 18*7"""")
        val done = event("output_item.done", """"item":$item""")
        val sparse = event("completed", """"response":{"id":"resp1"}""")
        val full = event("completed", """"response":{"output":[$item]}""")
        fun read(stream: String) = ChatPlan.events(Buffer().writeUtf8(stream), calculator = true) {}
        for (valid in listOf(added + delta + done + sparse, done + sparse, delta + full, delta + done + full)) {
            assertTrue(task.authorized(read(valid)))
        }
        fun phase(stream: String, phase: String) =
            stream.replace(""""role":"assistant"""", """"role":"assistant","phase":"$phase"""")
        val continuing = event("completed", """"response":{"id":"resp1","end_turn":false}""")
        assertTrue(task.authorized(read(phase(done, "final_answer") + continuing.replace("false", "true"))))
        for (bad in listOf(
            phase(added, "partial_answer") + delta + phase(done, "partial_answer") + continuing,
            delta + phase(done, "commentary") + sparse, delta + phase(done, "partial_answer") + sparse,
            delta + done + continuing, delta + phase(full, "commentary"),
            phase(added, "partial_answer") + delta + done + sparse,
            delta + sparse, added + delta + sparse, delta + done,
            delta + done + done + sparse, delta + done.replace("msg1", "msg2") + sparse,
            delta + done.replace("18*7", "18+7") + sparse, done + full.replace("18*7", "18+7"),
            done + full.replace("msg1", "msg2"), done + full.replace(item, "$item,$item"),
            done.replace("assistant", "user") + sparse, done.replace("output_text", "refusal") + sparse,
            done + event("completed", """"response":{"status":"failed"}"""),
            done + event("completed", """"response":{"output":[]}"""),
            done + event("failed", """"response":{}""") + sparse)) {
            assertThrows(ConnectionIssue::class.java) { read(bad) }
        }
    }

    private class Fake : Keypad {
        var missing: Char? = null
        override val attempted get() = keys.isNotEmpty()
        override suspend fun supports(expected: Display, keys: Set<Char>) =
            expected == shown && keys.none { it == missing }
        var shown = Display(3, "", null)
        var keys = ""
        var changeWindow = false
        var accepted = true
        var result = "126"
        override suspend fun display() = shown
        override suspend fun press(expected: Display, key: Char): Boolean {
            check(expected == shown)
            keys += key
            shown = Display(if (changeWindow) 4 else 3, keys.trimEnd('='), if (key == '=') result else null)
            return accepted
        }
    }

    @Test fun stopRevokesPendingClickEvenAfterAuthorization() {
        val permit = ClickPermit()
        val first = permit.prepare()
        val display = Display(1, "18", null)
        assertFalse(dispatchKey(display, { "multiply" }, { display }, {
            permit.revoke()
            permit.claim(first)
        }, { error("Click after Stop") }))
        val next = permit.prepare()
        assertFalse(permit.claim(first))
        assertTrue(permit.claim(next))
        assertFalse(permit.claim(next))
    }

    @Test fun invalidateAtDispatchBoundary() {
        val expected = Display(3, "18", null)
        for (change in listOf("focus", "window", "formula", "speech", "lock", "cancel", "none")) {
            var authorized = true
            var clicks = 0
            val sent = dispatchKey(expected,
                resolve = { "multiply" },
                display = {
                    when (change) {
                        "focus" -> null
                        "window" -> expected.copy(window = 4)
                        "formula" -> expected.copy(formula = "19")
                        else -> expected.also { authorized = change == "none" }
                    }
                },
                authorized = { authorized },
                click = { clicks++; true })
            assertEquals(change, change == "none", sent)
            assertEquals(change, if (sent) 1 else 0, clicks)
        }
    }

    @Test fun slowColdLaunchDoesNotConsumeKeyEntryDeadline() = runBlocking {
        val pad = Fake()
        val slow = object : Keypad by pad {
            override suspend fun display(): Display {
                if (pad.keys.isEmpty()) delay(6100)
                return pad.shown
            }
        }
        assertEquals("126", task.enter(slow) { true })
        assertEquals("18*7=", pad.keys)
    }

    @Test fun revokedDuringStartupNeverClicks() = runBlocking {
        val pad = Fake()
        var allowed = true
        val loading = object : Keypad by pad {
            override suspend fun display(): Display {
                allowed = false
                return pad.shown
            }
        }
        assertTrue(runCatching { task.enter(loading) { allowed } }.isFailure)
        assertEquals("", pad.keys)
    }

    @Test fun readbackOnlyFromFinalDisplay() = runBlocking {
        val pad = Fake()
        assertEquals("126", task.enter(pad) { true })
        assertEquals("18*7=", pad.keys)
    }

    @Test fun acceptLocaleGroupedInteger() = runBlocking {
        val pad = Fake().apply { result = java.text.NumberFormat.getIntegerInstance().format(1000) }
        assertEquals(pad.result, checkNotNull(Calculation.parse("999+1")).enter(pad) { true })
    }

    @Test fun requireExactlyOneEligibleCalculator() {
        assertEquals("system", chooseCalculator(listOf("system")))
        for (apps in listOf(emptyList(), listOf("first", "second"))) {
            val failure = assertThrows(CalculatorFailure::class.java) { chooseCalculator(apps) }
            assertEquals(if (apps.isEmpty()) CalculatorFailure.MISSING else CalculatorFailure.AMBIGUOUS, failure.hint)
        }
    }

    @Test fun missingKeyOrDraftNeverStartsEntry() = runBlocking {
        for (key in "18*7=") {
            val pad = Fake().apply { missing = key }
            val failure = runCatching { task.enter(pad) { true } }.exceptionOrNull()
            assertEquals(CalculatorFailure.LAYOUT, (failure as CalculatorFailure).hint)
            assertEquals("", pad.keys)
        }
        val draft = Fake().apply { shown = Display(3, "12", null) }
        val failure = runCatching { task.enter(draft) { true } }.exceptionOrNull()
        assertEquals(CalculatorFailure.DRAFT, (failure as CalculatorFailure).hint)
        assertEquals("", draft.keys)
    }

    @Test fun noClickVersusPartialOrUnverifiedEntry() = runBlocking {
        for (n in 0..5) {
            val pad = Fake()
            val error = runCatching { task.enter(pad) { pad.keys.length < n } }.exceptionOrNull()
            assertEquals(if (n == 0) CalculatorFailure.UNAVAILABLE else CalculatorFailure.POSSIBLE_INPUT,
                (error as CalculatorFailure).hint)
        }
    }

    @Test fun formulaWithoutFinalConfirmationTimesOutAfterEquals() = runBlocking {
        val pad = Fake()
        val preview = object : Keypad by pad {
            override suspend fun display() = pad.shown.copy(result = null)
        }
        val failure = runCatching { task.enter(preview) { true } }.exceptionOrNull()
        assertEquals(CalculatorFailure.POSSIBLE_INPUT, (failure as CalculatorFailure).hint)
        assertEquals("18*7=", pad.keys)
    }

    @Test fun neverRetryUnacknowledgedClick() = runBlocking {
        val pad = Fake().apply { accepted = false }
        val error = runCatching { task.enter(pad) { true } }.exceptionOrNull()
        assertEquals(CalculatorFailure.POSSIBLE_INPUT, (error as CalculatorFailure).hint)
        assertEquals("1", pad.keys)
    }

    @Test fun stopAtEveryBoundary() = runBlocking {
        for (n in 0..5) {
            val pad = Fake()
            assertTrue(runCatching { task.enter(pad) { pad.keys.length < n } }.isFailure)
            assertEquals("18*7=".take(n), pad.keys)
        }
    }

    @Test fun preserveDraftAndAbortWindowSwap() = runBlocking {
        val pad = Fake()
        pad.shown = Display(3, "123", null)
        assertTrue(runCatching { task.enter(pad) { true } }.isFailure)
        assertEquals("", pad.keys)
        pad.shown = Display(3, "", null)
        pad.changeWindow = true
        assertTrue(runCatching { task.enter(pad) { true } }.isFailure)
        assertEquals("1", pad.keys)
    }
}
