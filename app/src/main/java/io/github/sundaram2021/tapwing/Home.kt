package io.github.sundaram2021.tapwing

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import android.widget.LinearLayout.LayoutParams
import kotlin.math.roundToInt

private const val MATCH = -1
private const val FIT = -2
private const val INK = "#122142"
private const val BLUE = "#264DDB"
private const val LIGHT = "#EDF2FF"
private const val MUTED = "#53627B"
private const val WHITE = "#FFFFFF"
private fun color(hex: String) = Color.parseColor(hex)
private fun Context.px(dp: Int) = if (dp < 0) dp else (dp * resources.displayMetrics.density).roundToInt()

/** Flat Android views keep cold startup and per-frame allocation small on Android Go devices. */
class Home(private val ctx: Context) {
    private fun Int.dp() = ctx.px(this)
    private fun View.pad(x: Int, y: Int) = setPadding(x.dp(), y.dp(), x.dp(), y.dp())
    private fun shape(c: String, radius: Int, outline: Boolean = false) = GradientDrawable().apply {
        setColor(color(c))
        cornerRadius = radius.dp().toFloat()
        if (outline) setStroke(1.dp(), color("#DDE3EF"))
    }
    private fun ripple(c: String, radius: Int, outline: Boolean = false) =
        RippleDrawable(ColorStateList.valueOf(0x282F57DE), shape(c, radius, outline), null)
    private fun stack(horizontal: Boolean = false) = LinearLayout(ctx).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
    }
    private fun LinearLayout.add(child: View, width: Int = MATCH, height: Int = FIT,
                                 weight: Float = 0f, top: Int = 0, left: Int = 0) {
        addView(child, LayoutParams(width.dp(), height.dp(), weight).apply {
            topMargin = top.dp()
            marginStart = left.dp()
        })
    }
    private fun text(value: String, size: Int, c: String = INK, strong: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color(c))
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
        setLineSpacing(2.dp().toFloat(), 1f)
    }
    private fun icon(drawable: Int, title: String, c: String = INK, fill: String = WHITE) =
        ImageButton(ctx).apply {
            contentDescription = title
            setImageResource(drawable)
            setColorFilter(color(c))
            background = ripple(fill, 30)
        }
    private fun chip(value: String, img: Int) = text(value,14,INK,true).apply {
        background = ripple(WHITE,16,true)
        gravity = Gravity.CENTER_VERTICAL
        pad(13,14)
        minHeight = 52.dp()
        compoundDrawablePadding = 9.dp()
        val d = ctx.getDrawable(img)!!.mutate()
        d.setTint(color(BLUE))
        setCompoundDrawablesWithIntrinsicBounds(d, null, null, null)
        isFocusable = true
    }

    val root = stack()
    val providers = text("On device",14,INK,true)
    val options = icon(R.drawable.ic_settings, "Settings and help", INK, "#F4F6FA")
    val mic = icon(R.drawable.ic_mic, "Speak", WHITE, BLUE)
    val send = icon(R.drawable.ic_send,"Send command", WHITE, BLUE)
    val screen = chip("Share screen", R.drawable.ic_share)
    val photo = chip("Add image", R.drawable.ic_photo)
    val entry = EditText(ctx)
    val handsFree = text("Hands-free mode",14,"#9FF3D6",true)
    val model = text("",13,BLUE,true)
    private val details = lazy(LazyThreadSafetyMode.NONE) { TaskPanel() }
    val preview get() = details.value.preview
    val response get() = details.value.response
    var onClear: () -> Unit = {}
    var onPreview: () -> Unit = {}
    var onText: () -> Unit = {}
    var onRead: () -> Unit = {}
    var onShare: () -> Unit = {}
    private val scroll = ScrollView(ctx)
    private val result = stack()
    private val headline = text("What can I do?",26,WHITE,true)
    private val subtitle = text("Speak or type a command",14,"#CBD8FA")
    private val live = text("ON DEVICE",11,"#9FF3D6",true)
    private val examples = stack()
    private val note = text("Choose ChatGPT, Claude or Gemini",14,BLUE,true)
    private val suggestions = listOf(
        "5 min timer" to R.drawable.ic_timer, "Open camera" to R.drawable.ic_apps,
        "Wi-Fi settings" to R.drawable.ic_wifi, "Find a café" to R.drawable.ic_map
    )
    var example: (String) -> Unit = {}

    init {
        root.setBackgroundColor(color("#F4F6FA"))
        root.setOnApplyWindowInsetsListener { v, inset ->
            @Suppress("DEPRECATION")
            v.setPadding(inset.systemWindowInsetLeft + 18.dp(), inset.systemWindowInsetTop + 8.dp(),
                inset.systemWindowInsetRight + 18.dp(), inset.systemWindowInsetBottom + 10.dp())
            inset
        }
        val header = stack(true)
        header.add(ImageView(ctx).apply { setImageResource(R.drawable.ic_app) }, 32,32)
        header.add(text("Tapwing",21,INK,true).apply { letterSpacing = -0.03f },0,FIT,1f,left=9)
        providers.apply {
            background = ripple(WHITE,22,true)
            gravity = Gravity.CENTER
            compoundDrawablePadding = 4.dp()
            setCompoundDrawablesWithIntrinsicBounds(null,null,ctx.getDrawable(R.drawable.ic_more),null)
            pad(11,10)
        }
        header.add(providers,FIT,48)
        header.add(options,44,48,left=2)
        root.add(header)
        val content = stack()
        scroll.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(content, ViewGroup.LayoutParams(MATCH,FIT))
        }
        root.add(scroll,MATCH,0,1f)
        val panel = stack().apply { background = shape("#10204A",26); pad(16,14) }
        live.letterSpacing = 0.16f
        panel.add(live,FIT)
        val sound = FrameLayout(ctx)
        sound.addView(Wave(ctx), FrameLayout.LayoutParams(MATCH,84.dp(), Gravity.CENTER))
        sound.addView(mic, FrameLayout.LayoutParams(66.dp(),66.dp(),Gravity.CENTER))
        panel.add(sound,MATCH,86,top=3)
        headline.gravity = Gravity.CENTER
        panel.add(headline,FIT,top=6)
        subtitle.gravity = Gravity.CENTER
        panel.add(subtitle,FIT,top=6)
        handsFree.apply {
            gravity = Gravity.CENTER
            background = ripple("#193566",22)
            pad(19,10)
            isFocusable = true
        }
        panel.add(handsFree,FIT,48,top=12)
        content.add(panel,top=14)
        model.apply { gravity = Gravity.CENTER; background = ripple(LIGHT,14); pad(8,12); visibility = View.GONE }
        content.add(model,top=8)
        val inputs = stack(true)
        inputs.add(screen,0,FIT,1f)
        inputs.add(photo,0,FIT,1f,left=10)
        content.add(inputs, top=12)
        result.apply { background = shape(WHITE,19,true); pad(15,11); visibility=View.GONE }
        content.add(result,top=14)
        examples.add(text("Quick actions",17,INK,true))
        suggestions.chunked(2).forEach { pair ->
            val row = stack(true)
            pair.forEachIndexed { ix, (title,image) ->
                val command = when (title) {
                    "5 min timer" -> "timer 5 minutes"
                    "Find a café" -> "maps cafés nearby"
                    else -> title
                }
                row.add(chip(title,image).apply { setOnClickListener { example(command) } },
                    0,FIT,1f,left=10*ix)
            }
            examples.add(row,top=10)
        }
        content.add(examples,top=21)
        note.apply {
            pad(0,15)
            gravity = Gravity.CENTER
            minHeight = 48.dp()
            setOnClickListener { providers.performClick() }
        }
        content.add(note)
        val composer = stack(true).apply { background = shape(WHITE,25,true); pad(8,7) }
        entry.apply {
            hint = "Ask Tapwing…"
            setHintTextColor(color("#62708A"))
            setTextColor(color(INK))
            setTextSize(16f)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(2000))
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            pad(9,12)
        }
        composer.add(entry,0,FIT,1f)
        composer.add(send,48,48)
        root.add(composer, top=8)
    }

    // Result-only controls, text selection and the bitmap view stay off the launch path.
    private inner class TaskPanel {
        val clear = text("Clear",14,BLUE,true)
        val preview = ScreenPreview(ctx)
        val action = text("",15,WHITE,true)
        val read = icon(R.drawable.ic_read,"Read response",BLUE,LIGHT)
        val share = icon(R.drawable.ic_export,"Share response",BLUE,LIGHT)
        val response = text("",16)
        val extra = text("",14,MUTED)

        init {
            val resultHeader = stack(true)
            resultHeader.add(text("Current task",14,MUTED,true),0,FIT,1f)
            resultHeader.add(share,44,44)
            resultHeader.add(read,44,44,left=5)
            clear.gravity = Gravity.CENTER
            resultHeader.add(clear,60,48)
            result.add(resultHeader)
            preview.apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                maxHeight = 176.dp()
                visibility = View.GONE
                contentDescription = "Selected frame. Tap to inspect"
            }
            result.add(preview)
            extra.maxLines = 4
            result.add(extra,top=6)
            response.setTextIsSelectable(true)
            result.add(response,top=9)
            action.apply {
                background = ripple(BLUE,13)
                gravity = Gravity.CENTER
                pad(10,14)
                visibility = View.GONE
            }
            result.add(action, top=12)
            clear.setOnClickListener { onClear() }
            preview.setOnClickListener { onPreview() }
            extra.setOnClickListener { onText() }
            read.setOnClickListener { onRead() }
            share.setOnClickListener { onShare() }
        }
    }

    fun status(title: String = "What can I do?", hint: String = "Speak or type a command", busy: Boolean = false) {
        headline.text = title
        subtitle.text = hint
        mic.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_mic)
        mic.contentDescription = if (busy) "Stop" else "Speak"
        send.setImageResource(if (busy) R.drawable.ic_stop else R.drawable.ic_send)
        send.contentDescription = if (busy) "Stop" else "Send command"
    }

    fun account(name: String, label: String?) {
        providers.text = name
        live.text = name.uppercase()
        model.visibility = if (label == null) View.GONE else View.VISIBLE
        model.text = label
        note.text = if (name == "On device") "Choose ChatGPT, Claude or Gemini" else "Switch provider"
    }

    fun show(message: String, speakable: Boolean = false, button: String? = null, onClick: () -> Unit = {}) = with(details.value) {
        examples.visibility = View.GONE
        result.visibility = View.VISIBLE
        preview.marker = null
        response.text = message
        read.visibility = if (speakable) View.VISIBLE else View.GONE
        share.visibility = read.visibility
        action.visibility = if (button == null) View.GONE else View.VISIBLE
        action.text = button
        action.setOnClickListener { onClick() }
    }

    fun attachment(bitmap: Bitmap?, snippet: String?) = with(details.value) {
        preview.setImageBitmap(bitmap)
        preview.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        extra.text = snippet
        extra.visibility = if (snippet == null) View.GONE else View.VISIBLE
    }

    fun reset() {
        if (details.isInitialized()) {
            show("")
            attachment(null,null)
        }
        examples.visibility = View.VISIBLE
        result.visibility = View.GONE
        entry.text.clear()
        scroll.scrollTo(0,0)
        status()
    }
}

/** Static decoration, no animation loop or GPU work while idle. */
private class Wave(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = intArrayOf(5,10,20,8,15,30,43,20,10,26,58,39,25,14,31,16)
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val x = width / 2f
        val y = height / 2f
        paint.color = color("#253C78")
        c.drawCircle(x,y,41*d,paint)
        paint.color = color("#4161AB")
        c.drawCircle(x,y,36*d,paint)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 2.8f*d
        for (i in wave.indices) {
            val offset = 50*d + i*(x-56*d)/wave.size
            paint.color = if (i % 4 == 0) color("#7BF0D4") else color("#7299FD")
            paint.alpha = 245-i*10
            val h = wave[wave.lastIndex-i]*d/2
            c.drawLine(x+offset,y-h,x+offset,y+h,paint)
            c.drawLine(x-offset,y-h,x-offset,y+h,paint)
        }
    }
}
