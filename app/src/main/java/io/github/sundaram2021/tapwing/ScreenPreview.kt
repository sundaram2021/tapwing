package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.Canvas
import android.widget.ImageView
import io.github.sundaram2021.tapwing.core.Guide

/** Draw the model's pointer on top of the view, never into the bitmap that might be sent again. */
class ScreenPreview(context: Context) : ImageView(context) {
    var marker: Guide? = null
        set(value) {
            if (field == value) return
            field = value
            mark.setMessage(value?.instruction.orEmpty(), false)
            invalidate()
        }

    private val mark = PointerMark(this)
    private val center = FloatArray(2)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0) marker = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val guide = marker ?: return
        val bounds = drawable?.bounds ?: return
        center[0] = bounds.width() * guide.x
        center[1] = bounds.height() * guide.y
        imageMatrix.mapPoints(center)
        mark.setBounds(0, 0, width, height)
        mark.move(center[0] + paddingLeft, center[1] + paddingTop)
        mark.draw(canvas)
    }
}
