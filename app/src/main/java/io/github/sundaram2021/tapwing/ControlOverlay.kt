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
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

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
    private var gridBounds: Control? = null
    private var highlighted = -1
    private var arrival: CancellableContinuation<Boolean>? = null
    private var gesture = 0
    private var lastX = -1f
    private var lastY = -1f
    internal var renderedActions = 0
        private set
    private fun completeFrame() {
        val waiting = arrival ?: return
        arrival = null
        if (waiting.isActive) {
            renderedActions++
            waiting.resumeWith(Result.success(true))
        }
    }
    private val badges = object : View(service) {
        var targets = emptyList<Control>()
        private val origin = IntArray(2)
        private val pointer = MiniPointer(resources.displayMetrics.density)
        var start = 0L
        var fromBottom = false
        var originX = -1f
        var originY = -1f
        var actionOnly = false
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(origin)
            val radius = dp(13).toFloat()
            if (width < radius * 2 || height < radius * 2) return
            val grid = gridBounds
            if (grid != null) {
                val w = (grid.right-grid.left)/3f
                val h = (grid.bottom-grid.top)/3f
                for (cell in 0..8) {
                    val x = grid.left - origin[0] + cell%3*w
                    val y = grid.top - origin[1] + cell/3*h
                    brush.style = Paint.Style.STROKE
                    brush.strokeWidth = dp(2).toFloat()
                    brush.color = Color.WHITE
                    canvas.drawRect(x,y,x+w,y+h,brush)
                    brush.strokeWidth = dp(1).toFloat()
                    brush.color = 0xff143ba6.toInt()
                    canvas.drawRect(x,y,x+w,y+h,brush)
                    brush.style = Paint.Style.FILL
                    canvas.drawCircle(x+w/2,y+h/2,dp(17).toFloat(),brush)
                    brush.color = Color.WHITE
                    canvas.drawText((cell+1).toString(),x+w/2,y+h/2-(brush.descent()+brush.ascent())/2,brush)
                }
                return
            }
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
                if (actionOnly) return@forEachIndexed
                brush.color = Color.WHITE
                canvas.drawCircle(x,y,radius,brush)
                brush.color = 0xff1647c6.toInt()
                canvas.drawCircle(x,y,radius - dp(2),brush)
                brush.color = Color.WHITE
                canvas.drawText((i + 1).toString(),x,y - (brush.descent() + brush.ascent()) / 2,brush)
            }
            val target = targets.getOrNull(highlighted) ?: return
            val left = (target.left - origin[0]).coerceAtLeast(0)
            val top = (target.top - origin[1]).coerceAtLeast(0)
            val right = (target.right - origin[0]).coerceAtMost(width)
            val bottom = (target.bottom - origin[1]).coerceAtMost(height)
            if (left >= right || top >= bottom) return
            val x = left + (right - left) * .58f
            val y = top + (bottom - top) * .52f
            val duration = if (gesture != 0) 174f else if (actionOnly) 83f else 128f
            val time = android.os.SystemClock.uptimeMillis()
            if (start == 0L) start = time
            val t = if (android.animation.ValueAnimator.areAnimatorsEnabled())
                ((time - start) / duration).coerceIn(0f,1f) else 1f
            val phase = t * t * (3 - 2 * t)
            val startX = if (originX in 0f..width.toFloat()) originX else width * .5f
            val startY = if (originY in 0f..height.toFloat()) originY else
                (if (fromBottom) height - dp(64) else dp(64)).toFloat()
            lastX = when (gesture) {
                0 -> startX + (x - startX) * phase
                -2, 2 -> x + gesture / 2f * (right-left) * (.30f - .60f * phase)
                else -> x
            }
            lastY = when (gesture) {
                0 -> startY + (y - startY) * phase
                -1, 1 -> y + gesture * (bottom-top) * (.30f - .60f * phase)
                else -> y
            }
            // Keep the press visible on the target, including for a zero-distance hop.
            val landing = if (actionOnly) ((time-start-duration)/62f).coerceIn(0f,1f) else 1f
            if (actionOnly && t == 1f && landing < 1f) {
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = dp(3).toFloat()
                brush.color = Color.argb(((1f-landing)*240).toInt(),12,111,255)
                canvas.drawCircle(lastX,lastY,dp(12) + dp(17)*landing,brush)
                brush.style = Paint.Style.FILL
            }
            pointer.draw(canvas,lastX,lastY,if (t == 1f) 1f-landing else 4 * t * (1 - t))
            if (t < 1f || (landing < 1f && android.animation.ValueAnimator.areAnimatorsEnabled())) postInvalidateOnAnimation()
            else if (actionOnly && arrival != null) {
                // Complete on the next frame so the target has actually been drawn.
                val pending = arrival
                postOnAnimation { if (pending === arrival) completeFrame() }
            }
        }
    }

    /** Gate dispatch on a rendered, current target. A detached window or expired frame fails closed. */
    suspend fun reach(target: Control, direction: Int = 0, hold: Boolean = false): Boolean {
        if (!hold || arrival != null) hide() else badges.removeCallbacks(expire)
        gesture = direction
        var drawn = false
        try {
            drawn = withTimeoutOrNull(1050) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    arrival = continuation
                    present(listOf(target),0,true)
                }
            } == true
            return drawn
        } finally { if (!hold || !drawn) hide() }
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
    fun showGrid(): Control {
        hide()
        val b = if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
            else Rect(0,0,service.resources.displayMetrics.widthPixels,service.resources.displayMetrics.heightPixels)
        val bounds = Control("Grid",null,b.left,b.top,b.right,b.bottom)
        gridBounds = bounds
        present(emptyList(),-1,false)
        return bounds
    }
    fun show(controls: List<Control>, focus: Int = -1) {
        hide()
        present(controls,focus,false)
    }
    private fun present(controls: List<Control>, focus: Int, action: Boolean) {
        highlighted = focus
        badges.actionOnly = action
        badges.originX = lastX
        badges.originY = lastY
        badges.start = 0L
        badges.fromBottom = pillParams.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
        badges.targets = controls
        if (badges.parent == null) wm.addView(badges,params(false))
        badges.invalidate()
        badges.postDelayed(expire,30000)
    }
    fun hide() {
        val pending = arrival
        arrival = null
        gesture = 0
        gridBounds = null
        badges.removeCallbacks(expire)
        if (badges.parent != null) runCatching { wm.removeViewImmediate(badges) }
        badges.targets = emptyList()
        if (pending?.isActive == true) pending.resumeWith(Result.success(false))
    }
    fun close() {
        hide()
        if (pill.parent != null) runCatching { wm.removeViewImmediate(pill) }
    }
}
