package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View

enum class Feedback(val title: String) {
    IDLE(""), LISTENING("Listening"), THINKING("Thinking"), GUIDE("Guide"),
    ACTING("Working"), QUESTION("Your input"), VERIFIED("Verified"), ERROR("Couldn’t finish")
}

/** Presentation only. The host supplies current local coordinates and owns invalidation. */
class TargetCursor(context: Context) : View(context) {
    private val mark = PointerMark(this)
    private val target = Rect()

    init {
        mark.callback = this
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(bounds: Rect, kind: Feedback, label: String) {
        if (bounds.isEmpty || (kind != Feedback.GUIDE && kind != Feedback.ACTING && kind != Feedback.VERIFIED)) {
            clear()
            return
        }
        target.set(bounds)
        val caption = if (label.isBlank()) kind.title else "${kind.title} · $label"
        mark.setMessage(caption, kind != Feedback.GUIDE, kind == Feedback.VERIFIED)
        mark.move(target.exactCenterX(), target.exactCenterY(), target.width(), target.height())
        invalidate()
    }

    fun clear() {
        target.setEmpty()
        mark.setMessage("", false)
        invalidate()
    }

    override fun verifyDrawable(who: android.graphics.drawable.Drawable) = who === mark || super.verifyDrawable(who)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 || oldh > 0) clear()
        mark.setBounds(0, 0, w, h)
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!target.isEmpty && mark.bounds.contains(target)) mark.draw(canvas)
    }
}
