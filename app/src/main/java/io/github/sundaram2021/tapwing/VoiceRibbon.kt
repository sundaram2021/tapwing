package io.github.sundaram2021.tapwing

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** Abstract session indicator. Never opens a recorder. Idle and reduced-motion states draw once. */
internal class VoiceRibbon(context: Context) : View(context) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val curve = Path()
    private val density = resources.displayMetrics.density
    private val envelope = DoubleArray(97) { sin((it / 96.0) * PI).pow(1.6) }
    var running = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        if (w > 0) brush.shader = LinearGradient(0f,0f,w.toFloat(),0f,
            intArrayOf(0xff71c9fd.toInt(),0xff1378fa.toInt(),0xff3048ee.toInt(),
                0xff7a54f8.toInt(),0xffbca8fb.toInt()), null, Shader.TileMode.CLAMP)
    }
    override fun onDraw(canvas: Canvas) {
        val animate = running && ValueAnimator.areAnimatorsEnabled() && isShown && windowVisibility == VISIBLE
        val time = if (animate) (SystemClock.uptimeMillis() % 6400) * 2 * PI / 6400 else 0.0
        val sy = height * 0.45
        for (i in 0..25) {
            val layer = i / 25.0
            curve.rewind()
            brush.strokeWidth = (if (i == 0 || i == 25) 1.6f else 1.05f) * density
            brush.alpha = if (i == 0 || i == 25) 255 else 150
            for (k in 0..96) {
                val u = k / 96.0
                val wave = sin(u * PI * 3.4 + layer * 3.8 + time) * 0.76 +
                    cos(u * PI * 6.6 - layer * 3.1 - time * 2) * 0.24
                val y = (height / 2.0 + sy * envelope[k] * wave).toFloat()
                if (k == 0) curve.moveTo(0f,y) else curve.lineTo((u * width).toFloat(),y)
            }
            canvas.drawPath(curve,brush)
        }
        if (animate) postInvalidateDelayed(40)
    }
}
