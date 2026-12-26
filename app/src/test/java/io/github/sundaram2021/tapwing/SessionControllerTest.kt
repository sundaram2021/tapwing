package io.github.sundaram2021.tapwing

import org.junit.Assert.*
import org.junit.Test

class SessionControllerTest {
    @Test fun stopAndRestartPreserveAccountAndMuteButNeverRestartCapture() {
        val changes = mutableListOf<SessionState>()
        val controller = SessionController { changes.add(it) }
        controller.update(signedIn = true, screenSharing = true)
        controller.update(muted = true)
        controller.update(minimized = true)
        assertTrue(controller.state.screenSharing)
        controller.stop()
        controller.stop()
        assertEquals(4, changes.size)
        assertEquals(SessionState(true,false,true,true,true), changes.last())
        controller.begin()
        assertEquals(SessionState(signedIn = true, muted = true), controller.state)
        assertFalse(controller.canListen)
    }

    @Test fun restoringOrUnmutingDoesNotResumeStoppedWork() {
        val controller = SessionController {}
        controller.update(minimized = true)
        assertFalse(controller.canListen)
        controller.stop()
        controller.update(minimized = false, muted = false)
        assertFalse(controller.canListen)
        controller.begin()
        assertTrue(controller.canListen)
    }
}
