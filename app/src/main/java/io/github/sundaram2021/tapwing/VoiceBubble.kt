package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import io.github.sundaram2021.tapwing.core.Command
import io.github.sundaram2021.tapwing.core.PhoneCommand
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** A microphone session owns these windows. Neither window takes keyboard focus. */
internal class VoiceBubble(
    private val host: Context,
    private val pause: () -> Unit,
    private val resume: () -> Unit,
    private val stop: () -> Unit
) {
    companion object { const val ENABLED = "floatingVoice" }
    private val wm = host.getSystemService(WindowManager::class.java)
    private fun dp(n: Int) = (host.resources.displayMetrics.density * n).roundToInt()
    private val width get() = host.resources.displayMetrics.widthPixels
    private val height get() = host.resources.displayMetrics.heightPixels
    @android.annotation.SuppressLint("RtlHardcoded") // MotionEvent.rawX uses physical screen coordinates.
    private fun params() = WindowManager.LayoutParams(
        -2,-2,if (BuildConfig.SCREEN_CONTROL) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_SECURE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "Tapwing voice"
    }
    private val layout = params().apply { x = this@VoiceBubble.width - dp(70); y = this@VoiceBubble.height / 5 }
    private var paused = false
    private var expanded = false
    private var closed = false
    private var launch: MiniLaunch? = null
    private val pill = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4),dp(4),dp(4),dp(4))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xffe0f9ff.toInt(),0xfff4f8ff.toInt(),0xffd4e2ff.toInt())).apply {
            cornerRadius = dp(30).toFloat()
            setStroke(dp(1),0xff6ab0ff.toInt())
        }
    }
    private fun button(icon: Int, label: String, fill: Int, action: () -> Unit) = ImageButton(host).apply {
        setImageResource(icon)
        contentDescription = label
        setColorFilter(Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
        }
        isFocusable = true
        setOnClickListener { if (!closed) action() }
    }
    private val mic = button(R.drawable.ic_mic,"Starting voice",0xff1948cf.toInt()) {
        if (paused) resume() else expand(!expanded)
    }
    private val status = TextView(host).apply {
        setTextColor(0xff12244a.toInt())
        setPadding(dp(8),0,dp(5),0)
        textSize = 14f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val toggle = button(android.R.drawable.ic_media_pause,"Pause listening",0xff274476.toInt()) {
        if (paused) resume() else pause()
    }
    private val end = button(R.drawable.ic_stop,"Stop",0xffb32342.toInt(),stop)
    private val collapse = Runnable { expand(false) }
    private var dockX = layout.x
    private var dockY = layout.y
    private val slop = ViewConfiguration.get(host).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var baseX = 0
    private var baseY = 0
    private var moved = false

    @android.annotation.SuppressLint("ClickableViewAccessibility") // Taps invoke performClick. A spoken Move bar also works.
    fun open() {
        if (!BuildConfig.SCREEN_CONTROL) check(Settings.canDrawOverlays(host))
        pill.addView(mic,dp(48),dp(48))
        pill.addView(status,(width - dp(180)).coerceIn(dp(48),dp(132)),dp(48))
        pill.addView(toggle,dp(48),dp(48))
        pill.addView(end, LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginStart = dp(4) })
        mic.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pill.removeCallbacks(collapse)
                    downX = e.rawX
                    downY = e.rawY
                    baseX = layout.x
                    baseY = layout.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        dockX = baseX + dx.roundToInt()
                        dockY = baseY + dy.roundToInt()
                        place()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) view.performClick() else expand(false)
                }
                MotionEvent.ACTION_CANCEL -> expand(false)
            }
            true
        }
        expand(false)
        wm.addView(pill,layout)
    }

    private fun place() {
        val w = if (expanded) dp(156) + status.layoutParams.width else dp(56)
        layout.x = dockX.coerceIn(0,(width - w).coerceAtLeast(0))
        layout.y = dockY.coerceIn(0,(height - dp(96)).coerceAtLeast(0))
        if (pill.parent != null && !closed) {
            runCatching { wm.updateViewLayout(pill,layout) }.onFailure { pill.post { if (!closed) stop() } }
        }
    }
    private fun expand(show: Boolean) {
        if (closed) return
        pill.removeCallbacks(collapse)
        expanded = show
        val mode = if (show) View.VISIBLE else View.GONE
        status.visibility = mode
        toggle.visibility = mode
        end.visibility = mode
        place()
        if (show) pill.postDelayed(collapse,5500)
    }
    fun move(): String {
        val bottom = layout.y < height / 2
        dockY = if (bottom) height - dp(116) else dp(10)
        expand(false)
        return if (bottom) "Bar at the bottom." else "Bar at the top."
    }

    fun update(message: String) {
        if (closed) return
        paused = message == "Paused"
        val listening = message == "Listening"
        val text = when {
            paused -> "Paused"
            listening -> "Listening"
            message == "Starting voice controls" -> "Working"
            message == "Asking ChatGPT" -> "Thinking"
            else -> "Speaking"
        }
        status.text = text
        mic.contentDescription = if (paused) "Resume voice" else "$text. Voice controls"
        mic.setImageResource(when {
            paused -> R.drawable.ic_muted
            listening -> R.drawable.ic_mic
            else -> R.drawable.ic_voice
        })
        (mic.background as GradientDrawable).setColor(when {
            paused -> 0xff536176.toInt()
            listening -> 0xff1554e7.toInt()
            else -> 0xff5941c7.toInt()
        })
        toggle.contentDescription = if (paused) "Resume" else "Pause listening"
        toggle.setImageResource(if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        if (paused) expand(false)
    }

    fun displayReply(value: String) {
        expand(true)
        status.text = value.take(96)
    }

    fun available() = !closed && pill.isAttachedToWindow &&
        if (BuildConfig.SCREEN_CONTROL) PhoneAccess.connected === host else Settings.canDrawOverlays(host)

    // A small real launch field. It never covers the screen or accepts data from the app underneath.
    suspend fun prepare(command: Command): Boolean = showAction { done ->
        MiniLaunch(host,command,stop,{ value -> done(value == command) },compact = true)
    }

    suspend fun prepare(navigation: PhoneCommand.Navigate): Boolean = showAction { done ->
        MiniLaunch(host,navigation,stop) { done(true) }
    }

    private suspend fun showAction(build: ((Boolean) -> Unit) -> MiniLaunch): Boolean {
        if (!available() || launch != null) return false
        expand(false)
        val window = params().apply {
            width = (this@VoiceBubble.width - dp(20)).coerceIn(dp(180),dp(380))
            height = dp(82)
            x = (this@VoiceBubble.width - width) / 2
            y = if (layout.y > this@VoiceBubble.height / 2) layout.y - dp(90) else layout.y + dp(62)
        }
        return try {
            withTimeoutOrNull(1200) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    val card = build { valid ->
                        if (continuation.isActive) continuation.resumeWith(Result.success(valid))
                    }
                    launch = card
                    wm.addView(card,window)
                    card.play()
                }
            } == true && available()
        } finally { removeCard() }
    }
    private fun removeCard() {
        val card = launch ?: return
        launch = null
        card.cancel()
        if (card.parent != null) runCatching { wm.removeViewImmediate(card) }
    }
    fun close() {
        closed = true
        pill.removeCallbacks(collapse)
        removeCard()
        if (pill.parent != null) runCatching { wm.removeViewImmediate(pill) }
    }
}
