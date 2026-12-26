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
private const val INK = "#14151A"
private const val ACCENT = "#244AD1"
private const val LIGHT = "#E6EBFE"
private const val MUTED = "#545863"
private const val PAPER = "#F5F6FA"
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
        if (outline) setStroke(1.dp(), color("#DEE1E9"))
    }
    private fun ripple(c: String, radius: Int, outline: Boolean = false) =
        RippleDrawable(ColorStateList.valueOf(0x2214151A), shape(c, radius, outline), null)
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
    private fun control(label: String, image: Int) = text(label, 14, INK, true).apply {
        background = ripple(PAPER, 24)
        gravity = Gravity.CENTER
        minHeight = 48.dp()
        compoundDrawablePadding = 6.dp()
        val glyph = ctx.getDrawable(image)!!.mutate().apply { setTint(color(INK)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(glyph, null, null, null)
        pad(8, 6)
        isFocusable = true
    }

    val root = stack()
    private var pictureInPicture = false
    private val pipStatus by lazy(LazyThreadSafetyMode.NONE) {
        text("", 13, WHITE, true).apply {
            background = shape(ACCENT, 20)
            pad(10, 4)
            gravity = Gravity.CENTER
        }
    }
    private val liveSlot = FrameLayout(ctx).apply { visibility = View.GONE }
    private var live: ImageView? = null
    private val pipName by lazy(LazyThreadSafetyMode.NONE) {
        text("Tapwing", 16, INK, true).apply {
            gravity = Gravity.CENTER
            compoundDrawablePadding = 5.dp()
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_wing, 0, 0, 0)
        }
    }
    private val pip by lazy(LazyThreadSafetyMode.NONE) {
        stack().apply {
            setBackgroundColor(color(PAPER))
            gravity = Gravity.CENTER
            add(pipName, FIT)
            add(pipStatus, FIT, top = 4)
        }
    }
    val windowContent = FrameLayout(ctx).apply {
        addView(root, FrameLayout.LayoutParams(MATCH, FIT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        setOnApplyWindowInsetsListener { view, insets ->
            val gutter = maxOf(10.dp(), (resources.displayMetrics.widthPixels - 420.dp()) / 2)
            @Suppress("DEPRECATION")
            if (pictureInPicture) view.setPadding(0, 0, 0, 0)
            else view.setPadding(insets.systemWindowInsetLeft + gutter, insets.systemWindowInsetTop + 12.dp(),
                insets.systemWindowInsetRight + gutter, insets.systemWindowInsetBottom + 8.dp())
            insets
        }
    }

    fun setPictureInPicture(enabled: Boolean) {
        if (pictureInPicture == enabled) return
        pictureInPicture = enabled
        live?.let { placeLive(it) }
        if (enabled) windowContent.addView(pip, FrameLayout.LayoutParams(MATCH, MATCH))
        else windowContent.removeView(pip)
        root.visibility = if (enabled) View.GONE else View.VISIBLE
        windowContent.requestApplyInsets()
        updateControls()
    }

    private val panel = stack()
    val pause = text("Pause", 14, WHITE, true).apply {
        background = ripple(ACCENT, 24)
        gravity = Gravity.CENTER
        pad(10, 6)
        minHeight = 48.dp()
        isFocusable = true
        visibility = View.GONE
    }
    private val title = text("Tapwing", 17, INK, true)
    val minimize = icon(R.drawable.ic_minimize, "Minimize", INK, PAPER)
    val restore get() = title
    val quit = icon(R.drawable.ic_close, "Quit Tapwing", INK, PAPER)
    val stop = icon(R.drawable.ic_stop, "Stop", WHITE, INK)
    val mute = icon(R.drawable.ic_mic, "Mute", INK, PAPER)
    val connect = text("Sign in with ChatGPT", 15, WHITE, true)
    val options = icon(R.drawable.ic_settings, "Settings and help", INK, PAPER)
    val mic = icon(R.drawable.ic_mic, "Speak", INK)
    val send = icon(R.drawable.ic_send, "Send command", WHITE, INK)
    val screen = control("Share screen", R.drawable.ic_share)
    val photo = icon(R.drawable.ic_photo, "Add image", INK, PAPER)
    val poster: View = object : TextView(ctx) {
        override fun setOnClickListener(listener: OnClickListener?) {
            super.setOnClickListener(listener)
            visibility = if (listener == null) View.GONE else View.VISIBLE
        }
    }.apply {
        text = "Create a poster"
        textSize = 15f
        setTextColor(color(WHITE))
        gravity = Gravity.CENTER
        minHeight = 48.dp()
        isFocusable = true
        background = ripple(INK, 26)
        visibility = View.GONE
    }
    val entry = EditText(ctx)
    val handsFree = control(ctx.getString(R.string.hands_free), R.drawable.ic_voice)
    val model = text("", 14, ACCENT, true)
    private val details = lazy(LazyThreadSafetyMode.NONE) { TaskPanel() }
    val preview get() = details.value.preview
    val reviewAction get() = details.value.action
    val response get() = details.value.response
    var onClear: () -> Unit = {}
    var onPreview: () -> Unit = {}
    var onText: () -> Unit = {}
    var onRead: () -> Unit = {}
    var onShare: () -> Unit = {}
    private val scroll = ScrollView(ctx)
    private val result = stack()
    private val welcome = stack()
    private var headline = ""
    private val subtitle = text("", 14, MUTED)
    private val local = text("Try “timer 5 minutes” on device", 14, MUTED)
    var example: (String) -> Unit = {}

    init {
        root.background = shape(PAPER, 30)
        root.pad(10, 8)
        title.apply {
            letterSpacing = -0.025f
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = 6.dp()
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_wing, 0, 0, 0)
            minHeight = 48.dp()
            pad(2, 0)
        }
        val header = stack(true)
        header.add(title, 0, FIT, 1f)
        header.add(options, 48, 48)
        header.add(mute, 48, 48)
        header.add(pause, FIT)
        header.add(stop, 48, 48, left = 5)
        header.add(minimize, 48, 48)
        header.add(quit, 48, 48)
        root.add(header)
        root.add(panel, MATCH, FIT, 1f)
        model.apply {
            gravity = Gravity.CENTER
            pad(6, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            isFocusable = true
        }

        val content = stack().apply { gravity = Gravity.CENTER }
        scroll.apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(content, ViewGroup.LayoutParams(MATCH, FIT))
        }
        panel.add(scroll, MATCH, FIT, 1f)
        welcome.pad(6, 8)
        connect.apply {
            background = ripple(ACCENT, 30)
            gravity = Gravity.CENTER
            pad(12, 14)
            minHeight = 48.dp()
            isFocusable = true
        }
        welcome.add(connect)
        content.add(model, MATCH, 48)
        content.add(welcome)
        subtitle.apply {
            pad(8, 6)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        content.add(subtitle)
        content.add(liveSlot, MATCH, 176)
        result.apply { pad(8, 4); visibility = View.GONE }
        content.add(result)

        local.apply {
            gravity = Gravity.CENTER
            minHeight = 48.dp()
            background = ripple(PAPER, 22)
            isFocusable = true
            setOnClickListener { example("timer 5 minutes") }
        }
        welcome.add(local)
        val tools = stack(true).apply { gravity = Gravity.CENTER }
        tools.add(screen, 0, FIT, 1f)
        tools.add(photo, 48, 48)
        tools.add(handsFree, 0, FIT, 1f)
        content.add(tools)
        content.add(poster, top = 4)
        val composer = stack(true).apply { background = shape(WHITE, 32, true); pad(7, 7) }
        entry.apply {
            hint = "Type a command"
            setHintTextColor(color("#626671"))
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
        composer.add(mic, 48, 48)
        composer.add(send, 48, 48)
        panel.add(composer, top = 4)
    }

    // Result-only controls, text selection and the bitmap view stay off the launch path.
    private inner class TaskPanel {
        val heading = text("", 16, INK, true)
        val clear = text("Clear",14,ACCENT,true)
        val preview = ScreenPreview(ctx)
        val action = text("",15,WHITE,true)
        val read = icon(R.drawable.ic_read,"Read response",ACCENT,LIGHT)
        val share = icon(R.drawable.ic_export,"Share response",ACCENT,LIGHT)
        val response = text("",16)
        val extra = text("",14,MUTED)

        init {
            val resultHeader = stack(true)
            resultHeader.add(heading, 0, FIT, 1f)
            resultHeader.add(share,48,48)
            resultHeader.add(read,48,48,left=5)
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
            extra.visibility = View.GONE
            extra.maxLines = 4
            result.add(extra,top=6)
            response.setTextIsSelectable(true)
            result.add(response,top=9)
            action.apply {
                background = ripple(INK,26)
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

    private fun updateWelcome() {
        val idle = session?.screenSharing != true && result.visibility == View.GONE && headline.isBlank()
        welcome.visibility = if (idle && connect.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }

    fun status(title: String = "", hint: String = "", busy: Boolean = false) {
        headline = title
        subtitle.visibility = if (hint.isBlank()) View.GONE else View.VISIBLE
        subtitle.text = hint
        updateWelcome()
        this.busy = busy
        updateControls()
    }

    private var busy = false
    private var session: SessionState? = null

    fun renderSession(state: SessionState) {
        if (state.paused || state.stopped || !state.screenSharing) liveFrame(null)
        if ((state.paused || state.stopped) && details.isInitialized()) preview.marker = null
        session = state
        panel.visibility = if (state.minimized) View.GONE else View.VISIBLE
        title.isClickable = state.minimized
        title.isFocusable = state.minimized
        minimize.visibility = panel.visibility
        mute.setImageResource(if (state.muted) R.drawable.ic_muted else R.drawable.ic_mic)
        mute.contentDescription = if (state.muted) "Unmute" else "Mute"
        screen.text = if (state.screenSharing) "Review frame" else "Share screen"
        pause.visibility = if (state.screenSharing) View.VISIBLE else View.GONE
        pause.text = if (state.paused) "Resume" else "Pause"
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(if (state.screenSharing) 0 else R.drawable.ic_wing, 0, 0, 0)
        connect.text = if (state.signedIn) "Connect to ChatGPT" else "Sign in with ChatGPT"
        updateWelcome()
        updateControls()
    }

    private fun updateControls() {
        val state = session ?: return
        val active = busy || state.screenSharing || (!state.stopped && result.visibility == View.VISIBLE)
        title.text = when {
            state.screenSharing -> when {
                state.paused -> "Paused"
                state.minimized -> "Sharing"
                else -> "Viewing locally"
            }
            state.muted -> "Muted"
            headline.isNotBlank() -> headline
            state.minimized -> "Restore"
            else -> "Tapwing"
        }
        if (pictureInPicture) {
            pipStatus.text = when {
                state.screenSharing -> when {
                    state.paused -> "Paused"
                    state.muted -> "Sharing · Muted"
                    else -> "Viewing locally"
                }
                state.stopped -> "Stopped"
                busy -> headline
                state.muted -> "Muted"
                result.visibility == View.VISIBLE -> "Task open"
                else -> "Ready"
            }
        }
        title.contentDescription = if (state.minimized) "Restore Tapwing" else null
        val showMute = busy || state.screenSharing || state.muted
        options.visibility = if (state.minimized || showMute) View.GONE else View.VISIBLE
        quit.visibility = if (state.screenSharing || (active && !state.minimized)) View.GONE else View.VISIBLE
        stop.visibility = if (active) View.VISIBLE else View.GONE
        mute.visibility = if (showMute) View.VISIBLE else View.GONE
        mic.visibility = if (busy || state.muted) View.GONE else View.VISIBLE
        handsFree.isEnabled = !state.muted
        handsFree.alpha = if (state.muted) 0.5f else 1f
    }

    fun account(name: String, label: String?) {
        model.visibility = if (label == null) View.GONE else View.VISIBLE
        model.text = label
        model.contentDescription = "$name model: $label"
        connect.visibility = if (label == null) View.VISIBLE else View.GONE
        entry.hint = if (label == null) "Type a command" else "Ask ChatGPT"
        updateWelcome()
    }

    fun show(message: String, speakable: Boolean = false, button: String? = null, approval: Boolean = false, onClick: () -> Unit = {}) = with(details.value) {
        if (result.visibility != View.VISIBLE) {
            result.visibility = View.VISIBLE
            updateWelcome()
            updateControls()
        }
        preview.marker = null
        val compact = session?.stopped == true && button == null && !speakable
        heading.text = when {
            approval -> "Review"
            compact -> message
            else -> ""
        }
        response.visibility = if (compact) View.GONE else View.VISIBLE
        response.text = message
        read.visibility = if (speakable) View.VISIBLE else View.GONE
        share.visibility = read.visibility
        action.visibility = if (button == null) View.GONE else View.VISIBLE
        action.text = button
        action.isEnabled = button != null
        if (button != null) action.setOnClickListener {
            if (approval) {
                if (!it.isEnabled) return@setOnClickListener
                it.isEnabled = false
                it.setOnClickListener(null)
            }
            onClick()
        } else action.setOnClickListener(null)
    }

    // A single borrowed frame moves with the panel. Never paint guidance onto live pixels.
    fun liveFrame(bitmap: Bitmap?) {
        if (bitmap == null || session?.paused == true || session?.stopped == true) {
            val view = live ?: return
            view.setImageDrawable(null)
            (view.parent as? ViewGroup)?.removeView(view)
            live = null
            liveSlot.visibility = View.GONE
            if (pictureInPicture) pipName.visibility = View.VISIBLE
            return
        }
        val view = live ?: ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Local screen preview"
            live = this
            placeLive(this)
        }
        view.setImageBitmap(bitmap)
    }

    private fun placeLive(view: ImageView) {
        (view.parent as? ViewGroup)?.removeView(view)
        liveSlot.visibility = if (pictureInPicture) View.GONE else View.VISIBLE
        pipName.visibility = if (pictureInPicture) View.GONE else View.VISIBLE
        if (pictureInPicture) pip.addView(view, 0, LayoutParams(MATCH, 0, 1f))
        else liveSlot.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun attachment(bitmap: Bitmap?, snippet: String?) = with(details.value) {
        preview.marker = null
        preview.setImageBitmap(bitmap)
        preview.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        extra.text = snippet
        extra.visibility = if (snippet == null) View.GONE else View.VISIBLE
    }

    fun reset() {
        liveFrame(null)
        if (details.isInitialized()) {
            show("")
            attachment(null,null)
        }
        result.visibility = View.GONE
        entry.text.clear()
        scroll.scrollTo(0,0)
        status()
    }
}
