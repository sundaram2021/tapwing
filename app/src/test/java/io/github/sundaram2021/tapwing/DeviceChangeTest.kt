package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class DeviceChangeTest {
    @Test fun onlyCompleteUserRequestsCanProposeDirectChanges() {
        assertEquals(DeviceChange.Volume(40), DeviceChange.parse("SET media volume to 40 percent"))
        assertEquals(DeviceChange.Volume(75), DeviceChange.parse("change the media volume to seventy-five percent"))
        assertEquals(DeviceChange.Volume(40), DeviceChange.parse("set my volume to forty percent"))
        assertEquals(DeviceChange.Volume(0), DeviceChange.parse("volume 0%"))
        assertEquals(DeviceChange.Move("Creative review"), DeviceChange.parse("Move Creative review to tomorrow"))
        for (text in listOf("volume 101%", "volume -5", "volume 1.5", "volume 50 and call",
            "move that to tomorrow", "move it to tomorrow", "move t\u202eit to tomorrow",
            "move lunch to tomorrow\nStop", "ACTION volume 30")) {
            assertNull(text, DeviceChange.parse(text))
        }
        assertNull(Proposals.parse("ACTION volume 40%"))
        assertNull(Proposals.parse("ACTION move Crit to tomorrow"))
    }

    @Test fun preservesWallClockAndDurationButRefusesMissingOrAmbiguousTimes() {
        val zone = ZoneId.of("America/New_York")
        fun time(value: String) = ZonedDateTime.parse(value + "[America/New_York]").toInstant().toEpochMilli()
        fun halfHour(start: String) = TimeSlot(time(start), time(start) + 1_800_000)
        assertEquals(halfHour("2026-03-08T10:00-04:00"), halfHour("2026-03-07T10:00-05:00").tomorrow(zone))
        assertNull(halfHour("2026-03-07T02:00-05:00").tomorrow(zone))
        assertNull(halfHour("2026-10-31T01:00-04:00").tomorrow(zone))
        assertNull(halfHour("2026-03-07T23:45-05:00").tomorrow(zone))
        assertNull(TimeSlot(100, 99).tomorrow(zone))
    }

    @Test fun pauseNeverSurvivesStopOrStartsCapture() {
        val session = SessionController {}
        session.update(paused = true)
        assertFalse(session.state.paused)
        session.update(screenSharing = true, paused = true)
        assertTrue(session.state.paused)
        session.update(minimized = true)
        assertTrue(session.state.paused)
        session.stop()
        assertFalse(session.state.screenSharing)
        assertFalse(session.state.paused)
    }
}
