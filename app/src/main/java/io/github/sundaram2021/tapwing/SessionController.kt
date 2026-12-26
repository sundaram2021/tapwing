package io.github.sundaram2021.tapwing

data class SessionState(
    val signedIn: Boolean = false,
    val screenSharing: Boolean = false,
    val muted: Boolean = false,
    val stopped: Boolean = false,
    val minimized: Boolean = false,
    val paused: Boolean = false
)

/** Activity-owned; all transitions, including service notifications, run on the main thread. */
class SessionController(private val onChange: (SessionState) -> Unit) {
    var state = SessionState()
        private set

    fun update(
        signedIn: Boolean = state.signedIn,
        screenSharing: Boolean = state.screenSharing,
        muted: Boolean = state.muted,
        stopped: Boolean = state.stopped,
        minimized: Boolean = state.minimized,
        paused: Boolean = state.paused
    ) {
        val next = SessionState(signedIn, screenSharing, muted, stopped, minimized, screenSharing && paused)
        if (next == state) return
        state = next
        onChange(next)
    }

    fun stop() = update(stopped = true, screenSharing = false)
    fun begin() = update(stopped = false, minimized = false)
    val canListen get() = !state.muted && !state.minimized && !state.stopped
}
