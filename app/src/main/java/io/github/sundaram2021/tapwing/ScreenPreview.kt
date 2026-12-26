package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.widget.ImageView
import io.github.sundaram2021.tapwing.core.Guide

/** Draw the model's pointer on top of the view, never into the bitmap that might be sent again. */
class ScreenPreview(context: Context) : ImageView(context) {
    var marker: Guide? = null
        set(value) {
            if (field == value) return
            field = value
            label = null
            invalidate()
        }

    private val d = resources.displayMetrics.density
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * d
    }
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        quadTo(2f * d, -d, 5f * d, d)
        lineTo(21f * d, 9f * d)
        quadTo(26f * d, 12f * d, 20f * d, 14f * d)
        lineTo(14f * d, 15f * d)
        lineTo(12f * d, 21f * d)
        quadTo(10f * d, 26f * d, 7f * d, 21f * d)
        lineTo(d, 5f * d)
        quadTo(-d, 2f * d, 0f, 0f)
        close()
    }
    private val type = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff14151a.toInt()
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private var label: StaticLayout? = null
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
        val x = center[0] + paddingLeft
        val y = center[1] + paddingTop
        val right = x < width / 2f
        val down = y < height / 2f
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(if (right) 1f else -1f, if (down) 1f else -1f)
        brush.style = Paint.Style.FILL
        brush.color = 0xff14151a.toInt()
        canvas.drawPath(arrow, brush)
        brush.style = Paint.Style.STROKE
        brush.color = Color.WHITE
        canvas.drawPath(arrow, brush)
        canvas.restore()

        val limit = minOf(width - 32f * d, 232f * d).toInt()
        if (limit < 48f * d) return
        val text = guide.instruction
        val caption = label ?: StaticLayout.Builder.obtain(text, 0, text.length, type,
            (type.measureText(text).toInt() + 1).coerceIn(1, limit))
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .build().also { label = it }
        val w = caption.width + 24f * d
        val h = caption.height + 16f * d
        val left = (if (right) x else x - w).coerceIn(0f, width - w)
        val top = if (down) y + 32f * d else y - 32f * d - h
        if (top < 0 || top + h > height) return
        canvas.save()
        canvas.translate(left, top)
        brush.style = Paint.Style.FILL
        brush.color = 0x6614151a
        canvas.drawRoundRect(-d, -d, w + d, h + d, 11f * d, 11f * d, brush)
        brush.color = Color.WHITE
        canvas.drawRoundRect(0f, 0f, w, h, 10f * d, 10f * d, brush)
        canvas.translate(12f * d, 8f * d)
        caption.draw(canvas)
        canvas.restore()
    }
}
