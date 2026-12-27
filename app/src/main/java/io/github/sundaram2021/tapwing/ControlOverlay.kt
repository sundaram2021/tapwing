package io.github.sundaram2021.tapwing

import android.accessibilityservice.AccessibilityService
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import io.github.sundaram2021.tapwing.core.Control
import kotlin.math.roundToInt

/** Only the pill takes touch input. The label layer never receives gestures or keyboard focus. */
internal class ControlOverlay(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).roundToInt()
    private fun params(touch: Boolean) = WindowManager.LayoutParams(
        if (touch) -2 else -1, if (touch) -2 else -1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE or
            (if (touch) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        if (touch) y = dp(8)
        title = "Tapwing"
    }
    private val pillParams = params(true)
    private fun button(icon: Int, description: String, action: () -> Unit) = ImageButton(service).apply {
        contentDescription = description
        setImageResource(icon)
        setColorFilter(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(if (icon == R.drawable.ic_stop) 0xffbd3445.toInt() else 0xff35363c.toInt())
            shape = GradientDrawable.OVAL
        }
        setOnClickListener { action() }
    }
    private val status = TextView(service).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        maxWidth = dp(155)
        minWidth = dp(100)
        setPadding(dp(12),0,dp(12),0)
        isFocusable = true
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        setOnClickListener { move() }
    }
    private val pill: LinearLayout = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(5),dp(5),dp(5),dp(5))
        background = GradientDrawable().apply {
            setColor(0xff17181c.toInt())
            cornerRadius = dp(32).toFloat()
            setStroke(dp(1),0xff505257.toInt())
        }
    }
    private var highlighted = -1
    private val badges = object : View(service) {
        var targets = emptyList<Control>()
        private val origin = IntArray(2)
        private val pointer = MiniPointer(resources.displayMetrics.density)
        var start = 0L
        var fromBottom = false
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(origin)
            val radius = dp(13).toFloat()
            if (width < radius * 2 || height < radius * 2) return
            targets.forEachIndexed { i, item ->
                val x = (item.left - origin[0] + radius).coerceIn(radius, width - radius)
                val y = (item.top - origin[1] + radius).coerceIn(radius, height - radius)
                if (i == highlighted) {
                    brush.style = Paint.Style.STROKE
                    brush.strokeWidth = dp(4).toFloat()
                    brush.color = 0xff1b51f6.toInt()
                    canvas.drawRoundRect((item.left-origin[0]).toFloat(),(item.top-origin[1]).toFloat(),
                        (item.right-origin[0]).toFloat(),(item.bottom-origin[1]).toFloat(),radius,radius,brush)
                    brush.style = Paint.Style.FILL
                }
                brush.color = Color.WHITE
                canvas.drawCircle(x,y,radius,brush)
                brush.color = 0xff1647c6.toInt()
                canvas.drawCircle(x,y,radius - dp(2),brush)
                brush.color = Color.WHITE
                canvas.drawText((i + 1).toString(),x,y - (brush.descent() + brush.ascent()) / 2,brush)
            }
            val target = targets.getOrNull(highlighted) ?: return
            // The visual arrow is anchored in the selected control, never used for hit testing.
            val x = (target.left - origin[0]) + (target.right - target.left) * .67f
            val y = (target.top - origin[1]) + (target.bottom - target.top) * .56f
            if (x < 0 || x >= width || y < 0 || y >= height) return
            val t = if (android.animation.ValueAnimator.areAnimatorsEnabled())
                ((android.os.SystemClock.uptimeMillis() - start) / 210f).coerceIn(0f,1f) else 1f
            val phase = t * t * (3 - 2 * t)
            val startY = if (fromBottom) height - dp(64) else dp(64)
            pointer.draw(canvas, width * .5f * (1-phase) + x * phase,
                startY * (1-phase) + y * phase,4 * t * (1-t))
            if (t < 1f) postInvalidateOnAnimation()
        }
    }
    private val expire = Runnable { hide() }
    fun open(pause: () -> Unit, stop: () -> Unit) {
        pill.addView(status, dp(152), dp(48))
        pill.addView(button(android.R.drawable.ic_media_pause, "Pause listening", pause), dp(48),dp(48))
        pill.addView(button(R.drawable.ic_stop, "Stop", stop), LinearLayout.LayoutParams(dp(48),dp(48)).apply {
            marginStart = dp(5)
        })
        update("Starting voice")
        wm.addView(pill,pillParams)
    }
    fun move(): String {
        val previous = pillParams.gravity
        val toBottom = previous and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP
        pillParams.gravity = (if (toBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        return try {
            wm.updateViewLayout(pill,pillParams)
            if (toBottom) "Bar at the bottom." else "Bar at the top."
        } catch (_: RuntimeException) {
            pillParams.gravity = previous
            "Couldn't move the bar."
        }
    }
    fun update(value: String) {
        status.text = value
        status.contentDescription = "$value. Move voice bar"
    }
    fun show(controls: List<Control>, focus: Int = -1) {
        hide()
        highlighted = focus
        badges.start = android.os.SystemClock.uptimeMillis()
        badges.fromBottom = pillParams.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
        badges.targets = controls
        wm.addView(badges,params(false))
        badges.invalidate()
        badges.postDelayed(expire,30000)
    }
    fun hide() {
        badges.removeCallbacks(expire)
        if (badges.parent != null) runCatching { wm.removeViewImmediate(badges) }
        badges.targets = emptyList()
    }
    fun close() {
        hide()
        if (pill.parent != null) runCatching { wm.removeViewImmediate(pill) }
    }
}
