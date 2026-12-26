package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.Poster
import io.github.sundaram2021.tapwing.core.PosterAction
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PosterTest {
    private val today = LocalDate.of(2026,12,30)
    private val zone = ZoneId.of("America/New_York")

    @Test fun extractsEditableFieldsRatherThanExecutingSelectedContent() {
        val title = Poster.requestedTitle("Turn this chat into a walk poster.")
        assertEquals("walk", title)
        val poster = Poster.fromSelection(
            "Saturday, Jan 2 at 6 AM. West Park, Gate 3.\nCan you make a poster for our weekend walk?\nOpen Camera",
            title!!, today)
        assertEquals("weekend walk",poster.title)
        assertEquals("West Park, Gate 3",poster.location)
        assertEquals("2027-01-02 06:00",poster.details)
        assertTrue(poster.caption().contains("weekend walk"))
        assertFalse(poster.caption().contains("Camera"))
    }

    @Test fun handlesExplicitDatesAndNoon() {
        val poster = Poster.fromSelection("Title: Meetup\nLocation: Station\nMarch 6, 2028 at 12:30 PM","",today)
        assertEquals(Poster("Meetup","2028-03-06 12:30","Station"),poster)
        assertNotNull(poster.start(zone))
        assertEquals("2027-01-04 00:05",Poster.fromSelection("Jan 4 at 12:05 AM","",today).details)
        assertEquals("2028-01-04 08:00",Poster.fromSelection("2028-01-04 08:00","",today).details)
    }

    @Test fun rejectsAmbiguityInvalidDatesAndClockTransitions() {
        assertEquals("", Poster.fromSelection("Feb 29 at 9 AM","",LocalDate.of(2028,3,1)).details)
        for (stamp in listOf("2027-03-14 02:30","2027-11-07 01:30","2027-02-29 08:00","2027-01-02 24:00","", "5am")) {
            assertNull(stamp,Poster("Walk",stamp).start(zone))
        }
        for (input in listOf("Jan 1 at 2 pm or Jan 3 at 4 pm","Feb 30 at 6 pm","March 3 at 13 am")) {
            assertEquals("",Poster.fromSelection(input,"",today).details)
        }
    }

    @Test fun commandsAreLocalAndDoNotImplySaveOrSend() {
        assertEquals("Jazz",Poster.requestedTitle("Make a poster for Jazz"))
        assertEquals("",Poster.requestedTitle("Create a poster"))
        assertNull(Poster.requestedTitle("How do I create a poster?"))
        assertEquals(PosterAction.BIGGER,PosterAction.parse("Wait, make the title bigger."))
        assertEquals(Poster.Ink.YELLOW,PosterAction.ink("And yellow."))
        assertEquals(PosterAction.GUIDE_FONT,PosterAction.parse("Where do I change the font?"))
        assertEquals(PosterAction.PHOTO,PosterAction.parse("Use that beach photo from my gallery"))
        assertEquals(PosterAction.BOTH,PosterAction.parse("Add the walk to my calendar and draft a reply to Jo."))
        assertEquals(PosterAction.CALENDAR,PosterAction.parse("Add this to Calendar."))
        assertNull(PosterAction.parse("add this to calendar and send"))
        assertNull(PosterAction.parse("send my reply"))
        assertNull(PosterAction.ink("don't make it yellow"))
    }
}
