package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.widget.ImageView
import io.github.sundaram2021.tapwing.core.Guide

/** Draw the model's pointer on top of the view, never into the bitmap that might be sent again. */
class ScreenPreview(context: Context) : ImageView(context) {
    var marker: Guide? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val center = FloatArray(2)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val guide = marker ?: return
        val bounds = drawable?.bounds ?: return
        center[0] = bounds.width() * guide.x
        center[1] = bounds.height() * guide.y
        imageMatrix.mapPoints(center)
        val d = resources.displayMetrics.density
        val x = center[0] + paddingLeft
        val y = center[1] + paddingTop
        brush.strokeWidth = 5f * d
        brush.color = Color.WHITE
        canvas.drawCircle(x, y, 13f * d, brush)
        brush.strokeWidth = 3f * d
        brush.color = Color.rgb(36,74,209)
        canvas.drawCircle(x, y, 13f * d, brush)
    }
}
