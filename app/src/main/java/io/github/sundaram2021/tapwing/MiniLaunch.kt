package io.github.sundaram2021.tapwing

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import io.github.sundaram2021.tapwing.core.Command
import kotlin.math.roundToInt

/** Coordinates are supplied by the host view. This draws feedback and never injects input. */
internal class MiniPointer(private val scale: Float) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private val arrow = Path().apply {
        moveTo(0f,0f)
        lineTo(4f,23f)
        lineTo(10f,17f)
        lineTo(16f,27f)
        lineTo(21f,24f)
        lineTo(15f,14f)
        lineTo(24f,12f)
        close()
    }

    fun draw(canvas: Canvas, x: Float, y: Float, press: Float = 0f) {
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        pen.style = Paint.Style.FILL
        pen.color = 0x343584ff
        canvas.drawCircle(0f,0f,10f + 9f * press,pen)
        pen.style = Paint.Style.STROKE
        pen.color = 0xff3178ed.toInt()
        pen.strokeWidth = 1.6f
        canvas.drawCircle(0f,0f,9f + 9f * press,pen)
        val size = 1f - .16f * press
        canvas.scale(size,size)
        pen.strokeWidth = 4.2f
        pen.color = 0xff173da5.toInt()
        canvas.drawPath(arrow,pen)
        pen.style = Paint.Style.FILL
        pen.color = Color.WHITE
        canvas.drawPath(arrow,pen)
        canvas.restoreToCount(save)
    }
}

internal fun Command.miniTitle() = when (this) {
    is Command.Search -> "Google Search"
    is Command.Maps -> "Maps"
    is Command.Open -> "Open app"
    else -> null
}

/** One short, cancellable interaction with Tapwing's own field and submit button. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic only. Each request must supply its own callbacks.
internal class MiniLaunch(
    context: Context, private val command: Command,
    stop: () -> Unit, private val send: (Command) -> Unit, private val compact: Boolean = false
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(n: Int) = (density * n).roundToInt()
    private val pointer = MiniPointer(density)
    private val query = when (command) {
        is Command.Search -> command.text
        is Command.Maps -> command.query
        else -> null
    }
    private val typing = if (query == null) 0 else (72 + query.length * 3).coerceAtMost(132)
    private val travel = 94
    private val duration = travel + typing + 78
    private var elapsed = 0
    private var started = 0L
    private var active = true
    private val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16),dp(7),dp(8),dp(7))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xffe4f8ff.toInt(),Color.WHITE,0xffdceaff.toInt())).apply {
            cornerRadius = dp(40).toFloat()
            setStroke(dp(2),0xff4794ff.toInt())
        }
    }
    private val field = EditText(context).apply {
        isSaveEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        showSoftInputOnFocus = false
        setSingleLine()
        keyListener = null
        isFocusableInTouchMode = true
        isLongClickable = false
        isCursorVisible = false
        background = null
        textSize = 18f
        setTextColor(0xff101c3b.toInt())
        setHintTextColor(0xff4c6184.toInt())
        hint = "Search"
        contentDescription = command.miniTitle()
        setPadding(dp(9),0,dp(9),0)
        if (command is Command.Open) setText(command.app)
    }
    private val submit = ImageButton(context).apply {
        contentDescription = command.miniTitle()
        setImageResource(R.drawable.ic_send)
        rotation = 90f
        setColorFilter(Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xff2456eb.toInt())
        }
        setOnClickListener {
            if (!active) return@setOnClickListener
            if (query != null && field.text.toString() != query) return@setOnClickListener
            cancel()
            send(when (command) {
                is Command.Search -> Command.Search(field.text.toString())
                is Command.Maps -> Command.Maps(field.text.toString())
                else -> command
            })
        }
    }
    init {
        isClickable = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (!compact) setBackgroundColor(0xfff6f8ff.toInt())
        if (!compact) addView(TextView(context).apply {
            text = command.miniTitle()
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
            setTextColor(0xff25467d.toInt())
            gravity = Gravity.CENTER
        }, LayoutParams(-2,dp(36),Gravity.CENTER).apply { bottomMargin = dp(59) })
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_wing)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        },dp(30),dp(30))
        row.addView(field,LinearLayout.LayoutParams(0,dp(50),1f))
        row.addView(submit,dp(50),dp(50))
        addView(row,LayoutParams(-1,-2,Gravity.CENTER))
        if (!compact) addView(Button(context).apply {
            setText(R.string.stop_launch)
            isAllCaps = false
            textSize = 16f
            setTextColor(0xff922139.toInt())
            background = GradientDrawable().apply {
                setColor(0xffffe8ed.toInt())
                cornerRadius = dp(26).toFloat()
            }
            setOnClickListener { cancel(); stop() }
        },LayoutParams(dp(116),dp(50),Gravity.CENTER).apply { topMargin = dp(90) })
    }

    // A fixed frame budget avoids a delay per character. Don't split UTF-16 surrogate pairs.
    internal fun renderAt(ms: Int) {
        elapsed = ms.coerceIn(0,duration)
        if (query != null && elapsed >= travel) {
            val offset = (elapsed - travel).coerceAtMost(typing)
            var count = (query.length * offset / typing)
            if (count in 1 until query.length && query[count].isLowSurrogate()) count--
            if (count != field.length()) {
                field.setText(query.substring(0,count))
                field.setSelection(count)
            }
        }
        invalidate()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!active || !isAttachedToWindow) return
            val now = SystemClock.uptimeMillis()
            if (started == 0L) started = now
            renderAt((now - started).toInt())
            if (elapsed == duration) submit.performClick() else postOnAnimation(this)
        }
    }

    fun play() = postOnAnimation(tick)
    fun cancel() {
        active = false
        removeCallbacks(tick)
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val buttonX = row.left + submit.x + submit.width / 2f
        val y = row.top + submit.y + submit.height / 2f
        val start = if (query == null) buttonX else row.left + field.x + field.width * .20f
        fun ease(a: Float): Float {
            val t = a.coerceIn(0f,1f)
            return t * t * (3 - 2 * t)
        }
        val arrive = ease(elapsed.toFloat() / travel)
        val glide = ease((elapsed - typing).toFloat() / travel)
        val x = width * .20f * (1 - arrive) + start * (arrive - glide) + buttonX * glide
        val end = ease((elapsed - travel - typing) / 78f)
        pointer.draw(canvas,x,y + dp(if (compact) 20 else 82) * (1 - arrive) + dp(8) * (arrive - glide),
            4 * end * (1 - end))
    }
}
