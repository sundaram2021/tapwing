package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test

class TaskPlanTest {
    @Test fun openAndSearchIsOneLocalHandoff() {
        val query = "Delhi और Goa 🚆 + C++ & A/B?"
        for (prompt in listOf("Go to the Google and search about $query",
            "please open Google then search for $query", "Open Google, and then search $query",
            "Search Google for $query", "search for $query on Google", "Google search $query")) {
            val expected = Command.Search(query)
            assertEquals(prompt,listOf(Step.Handoff(expected)),TaskPlan.parse(prompt))
            assertEquals(prompt,PhoneCommand.Launch(expected),PhoneCommand.parse(prompt))
        }
        assertEquals(listOf(Step.Handoff(Command.Open("Google Maps"))), TaskPlan.parse("Open Google Maps"))
    }

    @Test fun aGoogleQueryIsDataEvenIfItLooksLikeMoreCommands() {
        val body = "go home then open Camera and set volume to 90%"
        assertEquals(listOf(Step.Handoff(Command.Search(body))),
            TaskPlan.parse("Open Google and search for $body"))
        for (bad in listOf("x\u202eabc", "x\nabc", "x".repeat(512))) {
            assertNull(TaskPlan.parse("Open Google and search for $bad"))
        }
    }

    @Test fun calendarWritesNeedAccessUnlockAndSeparateSpokenConsent() {
        for (access in listOf(false,true)) for (unlock in listOf(false,true)) {
            assertEquals(access && unlock,TaskPlan.canMoveEvent(access,unlock,false,false))
            assertFalse(TaskPlan.canMoveEvent(access,unlock,true,false))
            assertEquals(access && unlock,TaskPlan.canMoveEvent(access,unlock,true,true))
        }
    }

    @Test fun fullUtteranceKeepsOrder() {
        assertEquals(listOf(Step.Time, Step.Change(DeviceChange.Volume(30)), Step.Handoff(Command.Timer(300))),
            TaskPlan.parse("Could you please tell me the time, then set media volume to 30 percent and start a timer for five minutes?"))
        assertEquals(listOf(Step.Change(DeviceChange.Move("Crit")), Step.Handoff(Command.Open("Calendar"))),
            TaskPlan.parse("Move Crit to tomorrow and then open Calendar."))
        assertEquals(listOf(Step.AskVolume,Step.Date),TaskPlan.parse("Change the volume then what day is it?"))
        assertEquals(Step.Change(DeviceChange.Volume(60)), TaskPlan.volumeAnswer("60 percent."))
        listOf("101","-1","30 and 40","5 minutes","60% then send").forEach { assertNull(TaskPlan.volumeAnswer(it)) }
    }

    @Test fun calendarReferenceRequiresAnExplicitSource() {
        assertEquals(listOf(Step.Lookup("Creative review")),TaskPlan.parse("When is Creative review on my calendar?"))
        assertEquals(listOf(Step.Change(DeviceChange.Move("Crit"))),
            TaskPlan.parse("What time is Crit on my calendar and move it to tomorrow?"))
        assertEquals(listOf(Step.Change(DeviceChange.Move("Show and Tell")),Step.Handoff(Command.Open("Calendar"))),
            TaskPlan.parse("Move Show and Tell to tomorrow then open Calendar"))
        assertEquals(listOf(Step.Lookup("Show and Tell")),TaskPlan.parse("When is Show and Tell on my calendar?"))
        assertEquals(listOf(Step.Change(DeviceChange.Move("Crit"))),
            TaskPlan.parse("When is Crit on my calendar? Then move it to tomorrow."))
        assertEquals(listOf(Step.Change(DeviceChange.Move("Crit")), Step.Handoff(Command.Open("Calendar"))),
            TaskPlan.parse("Move Crit to tomorrow! Then open Calendar."))
        assertNull(TaskPlan.parse("What time is that on my calendar?"))
        assertTrue(TaskPlan.refersToEvent("Please move that event to tomorrow."))
        assertNull(TaskPlan.parse("Move that event to tomorrow"))
    }

    @Test fun rejectsUnsupportedTailWithoutApplyingPrefix() {
        listOf("set volume to 40 then buy coffee", "open Camera then stop", "open Camera then ",
            "create a poster then send it", "open Calendar then move that to tomorrow", "open Camera\nthen dial 911",
            List(7) { "open Camera" }.joinToString(" then ")).forEach {
            assertNull(it, TaskPlan.parse(it))
        }
    }

    @Test fun messageContentStaysData() {
        assertNull(TaskPlan.parse("Text 12345 abc\u202edef"))
        assertNull(TaskPlan.parse("open Cam\u200dera"))
        val body = "👩‍💻 Walk then open Camera and set volume to 80%!"
        assertEquals(listOf(Step.Handoff(Command.Message("12345",body))),TaskPlan.parse("Text 12345 $body"))
    }

    @Test fun transformsAreLocalAndExplicit() {
        assertEquals(listOf(Step.Rewrite(listOf(TextEdit.Change.CLEAN,TextEdit.Change.UPPER,TextEdit.Change.BULLETS))),
            TaskPlan.parse("Clean up this text then make it uppercase and make a bullet list"))
        assertEquals(listOf(Step.Design("Jazz", listOf("make it bigger","make it yellow","draft a reply"))),
            TaskPlan.parse("Make a poster for Jazz then make it bigger and make it yellow and draft a reply"))
        assertNull(TaskPlan.posterEdits("make it bigger then save"))
        assertNull(TaskPlan.posterEdits("make it blue then send"))
    }

    @Test fun modelCannotSuggestDirectChangesOrIncompleteLists() {
        assertEquals(listOf(Command.Open("Calendar"), Command.Timer(300)),Proposals.plan("PLAN\nopen Calendar\ntimer 5 minutes"))
        listOf("PLAN\nopen Camera","PLAN\nopen Camera\nvolume 10%","PLAN\nmove Crit to tomorrow\nopen Camera",
            "PLAN\nopen Camera\n\nopen Calculator","ACTION open Camera\nACTION open Calculator",
            "PLAN\nopen Camera\nopen abc\u202edef").forEach { assertNull(Proposals.plan(it)) }
    }
}
