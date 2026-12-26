package io.github.sundaram2021.tapwing

import android.animation.ValueAnimator
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewTreeObserver

/** Keep guidance inside the target, away from its label and the review above it. */
internal interface ReviewTarget

/** Main-thread, local to Tapwing. A drawable overlay cannot receive or dispatch input. */
class ActionPointer(private val root: View) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private var anchor: View? = null
    private val marker = PointerMark(root)
    private val origin = IntArray(2)
    private val location = IntArray(2)
    private val visible = Rect()
    private val dismiss = Runnable { clear() }
    private var scrollPending = false
    private val focusChanged = ViewTreeObserver.OnGlobalFocusChangeListener { _, next ->
        if (next is android.widget.EditText) clear()
    }

    fun point(target: View, hint: String, applied: Boolean = false) {
        show(target, if (applied) hint else "Guide · $hint", if (applied) Feedback.ACTING else Feedback.GUIDE)
    }

    fun point(target: View, hint: String, kind: Feedback) {
        show(target, "${kind.title} · $hint", kind)
    }

    private fun show(target: View, caption: String, kind: Feedback) {
        clear()
        if (kind != Feedback.GUIDE && kind != Feedback.ACTING && kind != Feedback.VERIFIED) return
        var ancestor: View? = target
        var tray: ToolTray? = null
        while (ancestor != root) {
            ancestor = ancestor?.parent as? View ?: return
            if (ancestor is ToolTray) tray = ancestor
        }
        if (tray?.visibility == View.GONE) tray.onReveal()
        if (!target.isAttachedToWindow || !target.isShown) return
        anchor = target
        marker.setMessage(caption, kind != Feedback.GUIDE, kind == Feedback.VERIFIED,
            inline = kind == Feedback.GUIDE && (target is ReviewTarget || target is android.widget.EditText),
            arrowInset = target is ReviewTarget)
        root.overlay.add(marker)
        target.addOnAttachStateChangeListener(this)
        root.addOnAttachStateChangeListener(this)
        root.viewTreeObserver.addOnPreDrawListener(this)
        root.viewTreeObserver.addOnGlobalFocusChangeListener(focusChanged)
        scrollPending = true
        root.invalidate()
        root.postDelayed(dismiss, if (kind == Feedback.GUIDE) 4500L else 1300L)
    }

    override fun onPreDraw(): Boolean {
        val target = anchor ?: return true
        if (!target.isShown || target.windowVisibility != View.VISIBLE) {
            clear()
            return true
        }
        if (scrollPending && target.width > 0 && target.height > 0) {
            scrollPending = false
            visible.set(0, 0, target.width, target.height)
            target.requestRectangleOnScreen(visible, true)
        }
        if (!target.getLocalVisibleRect(visible)) {
            marker.setVisible(false, false)
            return true
        }
        root.getLocationInWindow(origin)
        target.getLocationInWindow(location)
        marker.setBounds(0, 0, root.width, root.height)
        marker.move(location[0] - origin[0] + visible.exactCenterX(),
            location[1] - origin[1] + visible.exactCenterY(), visible.width(), visible.height())
        marker.setVisible(true, false)
        return true
    }

    fun clear() {
        val target = anchor ?: return
        anchor = null
        root.removeCallbacks(dismiss)
        target.removeOnAttachStateChangeListener(this)
        root.removeOnAttachStateChangeListener(this)
        root.viewTreeObserver.removeOnPreDrawListener(this)
        root.viewTreeObserver.removeOnGlobalFocusChangeListener(focusChanged)
        root.overlay.remove(marker)
        marker.setMessage("", false)
    }

    override fun onViewDetachedFromWindow(v: View) = clear()
    override fun onViewAttachedToWindow(v: View) = Unit
}

internal val MINT = 0xffa4f9df.toInt()

internal class PointerMark(private val root: View) : Drawable() {
    private val d = root.resources.displayMetrics.density
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val cursor = Path().apply {
        moveTo(0f, 0f)
        lineTo(22f, 11f)
        lineTo(13f, 13f)
        lineTo(10f, 22f)
        close()
    }
    private val arrow = Path().apply {
        moveTo(22f * d, 29f * d)
        quadTo(6f * d, 23f * d, 0f, 13f * d)
        moveTo(-2f * d, 22f * d)
        lineTo(0f, 13f * d)
        lineTo(9f * d, 16f * d)
    }
    private val type = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff14151a.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, root.resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private var label: StaticLayout? = null

    private var hint = ""
    private var applied = false
    private var verified = false
    private var inline = false
    private var arrowInset = false
    private var started = 0L
    private var animate = false
    private var rx = 9f * d
    private var ry = 9f * d
    private var x = 0f
    private var y = 0f

    fun setMessage(message: String, action: Boolean, confirmed: Boolean = false,
                   inline: Boolean = false, arrowInset: Boolean = false) {
        hint = message.take(480)
        applied = action
        verified = confirmed
        this.inline = inline
        this.arrowInset = arrowInset
        label = null
        started = SystemClock.uptimeMillis()
        animate = message.isNotEmpty() && !verified && ValueAnimator.areAnimatorsEnabled()
        invalidateSelf()
    }

    fun move(left: Float, top: Float, width: Int = 0, height: Int = 0) {
        val radiusX = if (inline) width / 2f else (width * .48f).coerceIn(9f * d, 46f * d)
        val radiusY = if (inline) height / 2f else (height * .48f).coerceIn(9f * d, 24f * d)
        if (x == left && y == top && rx == radiusX && ry == radiusY) return
        rx = radiusX
        ry = radiusY
        x = left
        y = top
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) { label = null }

    override fun draw(canvas: Canvas) {
        if (!isVisible) return
        val width = bounds.width()
        val height = bounds.height()
        val right = x < width / 2f
        val down = y < height / 2f
        canvas.save()
        canvas.translate(x, y)
        val elapsed = if (animate && callback != null) SystemClock.uptimeMillis() - started else 400L
        if (inline) {
            drawInline(canvas, elapsed)
            canvas.restore()
            return
        }
        canvas.scale(if (right) 1f else -1f, if (down) 1f else -1f)
        if (verified) {
            canvas.scale(if (right) 1f else -1f, if (down) 1f else -1f)
            drawVerified(canvas)
        } else {
            val remaining = (1f - elapsed / 140f).coerceAtLeast(0f)
            val offset = remaining * remaining
            if (remaining > 0f) {
                if (applied) canvas.translate(24f * d * offset, 14f * d * offset)
                invalidateSelf()
            }
            if (applied) drawAction(canvas) else drawGuide(canvas, offset)
        }
        canvas.restore()
        if (hint.isBlank()) return
        val limit = minOf(width - 32f * d, 232f * d).toInt()
        if (limit < 48f * d) return
        val text = hint
        val caption = label ?: StaticLayout.Builder.obtain(text, 0, text.length, type,
            (type.measureText(text).toInt() + 1).coerceIn(1, limit))
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .build().also { label = it }
        val w = caption.width + 24f * d
        val h = caption.height + 16f * d
        val left = (if (right) x else x - w).coerceIn(0f, width - w)
        val distance = if (applied) 34f * d else ry + 23f * d
        val top = if (down) y + distance else y - distance - h
        if (top < 0 || top + h > height) return
        canvas.save()
        canvas.translate(left, top)
        brush.style = Paint.Style.FILL
        brush.color = 0x6614151a
        canvas.drawRoundRect(-d, -d, w + d, h + d, 11f * d, 11f * d, brush)
        brush.color = if (applied && !verified) Color.WHITE else MINT
        canvas.drawRoundRect(0f, 0f, w, h, 10f * d, 10f * d, brush)
        canvas.translate(12f * d, 8f * d)
        caption.draw(canvas)
        canvas.restore()
    }

    private fun drawInline(canvas: Canvas, elapsed: Long) {
        if (rx < 10f * d || ry < 10f * d) return
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = 2f * d
        brush.color = MINT
        val inset = 3f * d
        val corner = minOf(ry - inset, if (arrowInset) 23f * d else 6f * d)
        canvas.drawRoundRect(-rx + inset, -ry + inset, rx - inset, ry - inset, corner, corner, brush)
        if (!arrowInset || rx < 62f * d || ry < 18f * d) return
        val progress = (elapsed / 140f).coerceAtMost(1f)
        if (progress < 1f) invalidateSelf()
        canvas.translate(-rx + (13f + 6f * progress) * d, -6f * d)
        canvas.scale(.55f * d, .55f * d)
        brush.style = Paint.Style.FILL
        canvas.drawPath(cursor, brush)
    }

    private fun drawVerified(canvas: Canvas) {
        canvas.scale(d, d)
        brush.style = Paint.Style.FILL
        brush.color = 0xff14151a.toInt()
        canvas.drawCircle(0f, 0f, 13f, brush)
        brush.color = MINT
        canvas.drawCircle(0f, 0f, 11f, brush)
        brush.color = 0xff14151a.toInt()
        brush.strokeWidth = 2.5f
        canvas.drawLine(-5f, 0f, -1f, 4f, brush)
        canvas.drawLine(-1f, 4f, 6f, -4f, brush)
    }

    private fun drawGuide(canvas: Canvas, offset: Float) {
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = 4f * d
        brush.color = 0xff14151a.toInt()
        canvas.drawOval(-rx, -ry, rx, ry, brush)
        canvas.save()
        canvas.translate(16f * d * offset, ry - 9f * d + 8f * d * offset)
        canvas.drawPath(arrow, brush)
        canvas.restore()
        brush.strokeWidth = 2f * d
        brush.color = MINT
        canvas.drawOval(-rx, -ry, rx, ry, brush)
        canvas.save()
        canvas.translate(16f * d * offset, ry - 9f * d + 8f * d * offset)
        canvas.drawPath(arrow, brush)
        canvas.restore()
    }

    private fun drawAction(canvas: Canvas) {
        val progress = if (animate) ((SystemClock.uptimeMillis() - started) / 400f)
            .coerceIn(0f, 1f) else 1f
        canvas.scale(d, d)
        brush.style = Paint.Style.STROKE
        if (progress < 1f) {
            brush.strokeWidth = 3f
            brush.color = 0xff538bff.toInt()
            brush.alpha = (220 * (1f - progress)).toInt()
            canvas.drawCircle(0f, 0f, 8f + 16f * progress, brush)
            invalidateSelf()
        }
        brush.color = Color.WHITE
        brush.strokeWidth = 4f
        canvas.drawCircle(0f, 0f, 7f, brush)
        canvas.translate(5f, 5f)
        canvas.drawPath(cursor, brush)
        canvas.translate(-5f, -5f)
        brush.color = 0xff2457e6.toInt()
        brush.strokeWidth = 2f
        canvas.drawCircle(0f, 0f, 7f, brush)
        brush.style = Paint.Style.FILL
        canvas.drawCircle(0f, 0f, 4f, brush)
        canvas.translate(5f, 5f)
        canvas.drawPath(cursor, brush)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
