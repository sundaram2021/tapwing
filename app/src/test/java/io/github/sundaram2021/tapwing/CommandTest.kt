package io.github.sundaram2021.tapwing

import io.github.sundaram2021.tapwing.core.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CommandTest {
    @Test fun offlineControls() {
        assertEquals(Command.Settings("Wi-Fi"), Commands.parse("Open Wi Fi settings"))
        assertEquals(Command.Settings("Bluetooth"),Commands.parse("Bluetooth"))
        assertEquals(Command.Open("Camera"),Commands.parse("open Camera"))
        assertEquals(Command.Search("a & b"),Commands.parse("Search for a & b"))
        assertEquals(Command.Maps("Kolkata"),Commands.parse("directions to Kolkata"))
        assertEquals(Command.Event("Dentist"),Commands.parse("calendar Dentist"))
    }
    @Test fun timers() {
        assertEquals(Command.Timer(300),Commands.parse("Set a timer for 5 minutes"))
        assertEquals(Command.Timer(3600),Commands.parse("1 hour timer"))
        assertEquals(Command.Timer(1),Commands.parse("timer 1 second"))
        assertNull(Commands.parse("timer 0 seconds"))
        assertNull(Commands.parse("timer 99999 hours"))
        assertNull(Commands.parse("10 minutes"))
    }
    @Test fun spokenTimerLengths() {
        assertEquals(Command.Timer(300), Commands.parse("Start a five-minute timer"))
        assertEquals(Command.Timer(10), Commands.parse("Set a timer for ten seconds"))
        assertNull(Commands.parse("timer many minutes"))
        assertNull(Commands.parse("timer minus five minutes"))
    }
    @Test fun midnightAndNoon() {
        assertEquals(Command.Alarm(0,30),Commands.parse("alarm 12:30am"))
        assertEquals(Command.Alarm(12,0),Commands.parse("alarm 12 PM"))
        assertEquals(Command.Alarm(23,59),Commands.parse("alarm for 23:59"))
        assertNull(Commands.parse("alarm 20:72"))
        assertNull(Commands.parse("alarm 24:00"))
        assertNull(Commands.parse("alarm 15am"))
    }
    @Test fun noRawPhoneCodesOrUris() {
        assertEquals(Command.Dial("+12025550123"),Commands.parse("dial +12025550123"))
        assertEquals(Command.Message("5551234","Hello"), Commands.parse("text 5551234 Hello"))
        listOf("dial *123#", "call tel:123", "dial 123;456", "open x\ncall 999", "sms 999", "text boss go").forEach {
            assertNull(Commands.parse(it))
        }
    }
    @Test fun rejectArbitraryOrMultipleOperations() {
        listOf("ACTION shell rm", "ACTION open Camera\nACTION dial 911", "ACTION intent://", "click 10 20",
            "send all messages", "open Camera", "ACTION open "+"x".repeat(700)).forEach {
            assertNull(Proposals.parse(it))
        }
        assertEquals(Command.Settings("Wi-Fi"),Proposals.parse("ACTION Wi-Fi settings"))
    }
    @Test fun canceledAndDuplicateActionsAreInvalid() {
        val clock = Revision()
        val old = clock.next()
        val new = clock.next()
        assertFalse(clock.valid(old))
        assertFalse(clock.consume(old))
        assertTrue(clock.consume(new))
        assertFalse(clock.consume(new))
    }
    @Test fun onlyOneApprovalCanWin() {
        val clock = Revision()
        val id = clock.next()
        val gate = CountDownLatch(1)
        val count = AtomicInteger()
        val contenders = List(8) { thread { gate.await(); if (clock.consume(id)) count.incrementAndGet() } }
        gate.countDown()
        contenders.forEach { it.join() }
        assertEquals(1,count.get())
    }
    @Test fun slowLinksAndSmallHeapsUseSmallFrames() {
        for (link in Link.entries) {
            val low = FrameBudget.forDevice(true,link)
            assertTrue(low.edge <= 576 && low.maxBytes <= 24576)
        }
        assertEquals(24576,FrameBudget.forDevice(false,Link.CONSTRAINED).maxBytes)
        assertTrue(FrameBudget.forDevice(false,Link.NORMAL).edge > 576)
    }
}
