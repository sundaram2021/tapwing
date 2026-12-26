package io.github.sundaram2021.tapwing

import android.app.AlertDialog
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
import android.text.Editable
import android.text.TextWatcher
import kotlin.math.roundToInt

private const val MATCH = -1
private const val FIT = -2
private const val INK = "#14151A"
private const val ACCENT = "#244AD1"
private const val SKY = "#ABE3FF"
private const val LIGHT = "#E6EBFE"
private const val MUTED = "#545863"
private const val PAPER = "#F5F6FA"
private const val WHITE = "#FFFFFF"
private fun color(hex: String) = Color.parseColor(hex)
private fun Context.px(dp: Int) = if (dp < 0) dp else (dp * resources.displayMetrics.density).roundToInt()

internal fun EditText.onDraftChanged(update: (Editable?) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = update(s)
    })
}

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
        addView(root, FrameLayout.LayoutParams(MATCH, FIT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setOnApplyWindowInsetsListener { view, insets ->
            val gutter = maxOf(12.dp(), (resources.displayMetrics.widthPixels - 380.dp()) / 2)
            @Suppress("DEPRECATION")
            if (pictureInPicture) view.setPadding(0, 0, 0, 0)
            else if (android.os.Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or
                    WindowInsets.Type.displayCutout())
                view.setPadding(safe.left + gutter, safe.top + 8.dp(), safe.right + gutter, safe.bottom + 12.dp())
            } else view.setPadding(insets.systemWindowInsetLeft + gutter, insets.systemWindowInsetTop + 12.dp(),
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

    private val tray = ToolTray(ctx)
    private val menu = icon(R.drawable.ic_wing, "Tapwing tools and sign-in", SKY, INK)
    private val composer = stack(true)
    private val bar = stack()
    private val line = text("", 14, SKY, true).apply {
        gravity = Gravity.CENTER
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = View.GONE
        pad(16, 2)
    }
    private val header = stack(true)
    private val modelSlot = stack()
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
    val stop = icon(R.drawable.ic_stop, "Stop", INK, WHITE)
    val voicePause = icon(android.R.drawable.ic_media_pause, "Pause listening", INK, SKY)
    val mute = icon(R.drawable.ic_mic, "Mute", INK, PAPER)
    val connect = text("Sign in with ChatGPT", 15, WHITE, true)
    val options = icon(R.drawable.ic_settings, "Settings and help", INK, PAPER)
    val mic = icon(R.drawable.ic_mic, "Speak", INK, SKY)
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
    private val details = lazy(LazyThreadSafetyMode.NONE) { Tools() }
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
    private var headline = ""
    private var prompt = ""
    private var voiceActive = false
    private var voicePaused = false
    private val local = text("Try “timer 5 minutes” on device", 14, MUTED)
    var example: (String) -> Unit = {}

    init {
        root.isFocusableInTouchMode = true
        scroll.background = shape(PAPER, 24)
        scroll.pad(12, 8)
        scroll.addView(stack().apply {
            add(header)
            add(modelSlot)
            add(liveSlot, MATCH, 176)
            add(result)
            add(tray)
        })
        root.add(scroll, MATCH, FIT, 1f)
        title.apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = 48.dp()
            pad(6, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        header.add(title, 0, FIT, 1f)
        header.add(mute, 48, 48)
        header.add(pause, FIT)
        header.add(minimize, 48, 48)
        model.apply {
            gravity = Gravity.CENTER
            pad(6, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            isFocusable = true
        }

        tray.orientation = LinearLayout.VERTICAL
        tray.onReveal = { setExpanded(true) }
        menu.setOnClickListener { setExpanded(tray.visibility != View.VISIBLE) }
        header.add(options, 48, 48)
        header.add(quit, 48, 48)
        connect.apply {
            background = ripple(ACCENT, 30)
            gravity = Gravity.CENTER
            pad(12, 14)
            minHeight = 48.dp()
            isFocusable = true
        }
        tray.add(connect)
        modelSlot.add(model, MATCH, 48)
        result.pad(4, 4)
        result.visibility = View.GONE

        local.apply {
            gravity = Gravity.CENTER
            minHeight = 48.dp()
            background = ripple(PAPER, 22)
            isFocusable = true
            setOnClickListener { example("timer 5 minutes") }
        }
        val media = stack(true)
        media.add(screen, 0, FIT, 1f)
        media.add(photo, 48, 48)
        tray.add(media, top = 6)
        tray.add(handsFree)
        tray.add(poster, top = 4)
        tray.add(local)
        bar.apply {
            background = shape(INK, 32, true)
            elevation = 5.dp().toFloat()
            pad(5, 5)
        }
        entry.apply {
            hint = "Ask Tapwing"
            setHintTextColor(color("#CBD0DB"))
            setTextColor(color(WHITE))
            highlightColor = color("#475888")
            if (android.os.Build.VERSION.SDK_INT >= 29) textCursorDrawable?.setTint(color(SKY))
            onDraftChanged { updateInput() }
            setTextSize(16f)
            background = null
            isSingleLine = true
            minHeight = 48.dp()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(2000))
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            pad(9,12)
        }
        composer.add(menu, 48, 48)
        composer.add(entry,0,FIT,1f)
        composer.add(mic, 48, 48)
        composer.add(send, 48, 48)
        composer.add(voicePause, 48, 48, left = 4)
        composer.add(stop, 48, 48, left = 4)
        bar.add(line)
        bar.add(composer)
        root.add(bar)
        status()
        setExpanded(false)
        updateInput()
    }

    private inner class Tools {
        val clear = text("Clear",14,ACCENT,true)
        val preview = ScreenPreview(ctx)
        val action: TextView = object : TextView(ctx), ReviewTarget {}
        val read = icon(R.drawable.ic_read,"Read response",ACCENT,LIGHT)
        val share = icon(R.drawable.ic_export,"Share response",ACCENT,LIGHT)
        val response = text("",14,WHITE).apply {
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
            pad(16, 2)
        }
        val extra = text("",14,MUTED)

        init {
            val resultHeader = stack(true)
            resultHeader.gravity = Gravity.END
            resultHeader.add(share,48,48)
            resultHeader.add(read,48,48,left=5)
            clear.gravity = Gravity.CENTER
            resultHeader.add(clear,60,48)
            result.add(resultHeader)
            val fullAnswer = text("",14,INK)
            result.add(fullAnswer)
            response.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    fullAnswer.text = s
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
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
            bar.addView(response, 0, LayoutParams(MATCH, FIT))
            action.apply {
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(color(INK))
                background = ripple(SKY,26)
                gravity = Gravity.CENTER
                minHeight = 48.dp()
                pad(36,12)
                visibility = View.GONE
            }
            bar.addView(action, bar.indexOfChild(composer), LayoutParams(MATCH, FIT))
            clear.setOnClickListener { onClear() }
            preview.setOnClickListener { onPreview() }
            extra.setOnClickListener { onText() }
            read.setOnClickListener { onRead() }
            share.setOnClickListener { onShare() }
        }
    }

    private fun setExpanded(expanded: Boolean) {
        tray.visibility = if (expanded) View.VISIBLE else View.GONE
        menu.contentDescription = if (expanded) "Close tools" else "Tapwing tools and sign-in"
        menu.setColorFilter(color(if (expanded) INK else SKY))
        menu.background = ripple(if (expanded) SKY else INK, 30)
        updateControls()
        scroll.scrollTo(0, 0)
    }

    fun reveal(target: View): Boolean {
        if (session?.minimized == true || pictureInPicture) return false
        var parent: View = target
        var inTray = false
        while (parent !== root) {
            if (parent === tray) inTray = true
            parent = parent.parent as? View ?: return false
        }
        setExpanded(inTray || target === options || target === quit || target === minimize || target === model)
        return target.isShown
    }

    private var phase = Feedback.IDLE

    fun offerHandsFree(onAccept: () -> Unit, onDecline: () -> Unit) = offer(
        "Enable hands-free voice?",
        "Tapwing listens again after each request and acts on authorized commands immediately. Use Pause to take a break or Stop to end the session.\n\n" +
            "Android permissions and screen sharing need separate approval. Other apps may still ask you to confirm.\n\n" +
            "Prefer typing or tapping the mic? You can enable hands-free later in Tapwing tools.",
        onAccept, onDecline)

    fun offerBackgroundListening(onAccept: () -> Unit, onDecline: () -> Unit) = offer(
        "Listen in other apps?",
        "During a hands-free session, Tapwing can keep using the microphone and acting on commands while other apps are open.\n\n" +
            "To end listening, tap Stop in the Tapwing notification. Choose Not now to listen only in Tapwing. Sharing your screen never turns on the microphone.",
        onAccept, onDecline)

    private fun offer(title: String, message: String, onAccept: () -> Unit, onDecline: () -> Unit): AlertDialog =
        AlertDialog.Builder(ctx).setTitle(title).setMessage(message)
            .setPositiveButton("Enable") { _, _ -> onAccept() }
            .setNegativeButton("Not now") { _, _ -> onDecline() }
            .setOnCancelListener { onDecline() }
            .show()

    fun voiceMode(active: Boolean, paused: Boolean = false) {
        voiceActive = active
        voicePaused = active && paused
        if (voicePaused) status("Paused")
        voicePause.setImageResource(if (voicePaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        voicePause.contentDescription = if (voicePaused) "Resume listening" else "Pause listening"
        if (active && tray.visibility == View.VISIBLE) setExpanded(false)
        else updateControls()
    }

    fun feedback(kind: Feedback, message: String) {
        phase = kind
        headline = kind.title
        prompt = message
        busy = kind == Feedback.LISTENING || kind == Feedback.THINKING || kind == Feedback.ACTING
        if (busy && tray.visibility == View.VISIBLE) setExpanded(false)
        updateControls()
    }

    fun status(title: String = "", hint: String = "", busy: Boolean = false) {
        phase = Feedback.IDLE
        headline = title
        prompt = ""
        this.busy = busy
        if (busy && tray.visibility == View.VISIBLE) setExpanded(false)
        updateControls()
    }

    private var busy = false
    private var session: SessionState? = null

    fun renderSession(state: SessionState) {
        if (state.paused || state.stopped || !state.screenSharing) liveFrame(null)
        if ((state.paused || state.stopped) && details.isInitialized()) preview.marker = null
        session = state
        if (state.minimized) setExpanded(false)
        val host = if (state.minimized) header else composer
        if (stop.parent !== host) {
            (stop.parent as ViewGroup).removeView(stop)
            host.add(stop, 48, 48, left = 4)
        }
        title.isClickable = state.minimized
        title.isFocusable = state.minimized
        mute.setImageResource(if (state.muted) R.drawable.ic_muted else R.drawable.ic_mic)
        mute.contentDescription = if (state.muted) "Unmute" else "Mute"
        screen.text = if (state.screenSharing) "Review frame" else "Share screen"
        pause.visibility = if (state.screenSharing) View.VISIBLE else View.GONE
        pause.text = if (state.paused) "Resume" else "Pause"
        connect.text = if (state.signedIn) "Connect to ChatGPT" else "Sign in with ChatGPT"
        updateControls()
    }

    private fun updateControls() {
        val state = session ?: return
        val expanded = tray.visibility == View.VISIBLE
        result.visibility = if (hasResult && expanded) View.VISIBLE else View.GONE
        modelSlot.visibility = if (expanded) View.VISIBLE else View.GONE
        val active = voiceActive || busy || state.screenSharing || phase == Feedback.QUESTION || phase == Feedback.GUIDE ||
            (!state.stopped && hasResult)
        header.visibility = if (state.minimized || expanded) View.VISIBLE else View.GONE
        minimize.visibility = if (state.minimized) View.GONE else View.VISIBLE
        options.visibility = if (expanded) View.VISIBLE else View.GONE
        quit.visibility = if (expanded && !active) View.VISIBLE else View.GONE
        scroll.visibility = header.visibility
        entry.visibility = if (state.minimized) View.GONE else View.VISIBLE
        title.text = when {
            !state.minimized && headline.isNotBlank() -> headline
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
                else -> "Tapwing"
            }
        }
        title.contentDescription = if (state.minimized) "Restore Tapwing" else null
        val showMute = busy || state.screenSharing || state.muted
        stop.visibility = if (active) View.VISIBLE else View.GONE
        bar.visibility = if (state.minimized) View.GONE else View.VISIBLE
        voicePause.visibility = if (voiceActive && !state.minimized) View.VISIBLE else View.GONE
        voicePause.isEnabled = !state.muted
        voicePause.alpha = if (state.muted) 0.5f else 1f
        val message = when {
            phase == Feedback.QUESTION -> prompt.ifBlank { "Your input" }
            voicePaused && state.muted && phase == Feedback.IDLE && !busy -> "Open tools and Unmute to resume"
            voicePaused && phase == Feedback.IDLE && !busy -> "Paused"
            phase == Feedback.LISTENING -> if (voiceActive && prompt == "Ready — what should I do?") prompt else "Listening"
            phase == Feedback.ERROR || phase == Feedback.GUIDE || phase == Feedback.VERIFIED ->
                prompt.ifBlank { headline }
            headline.isNotBlank() -> headline
            state.screenSharing -> if (state.paused) "Sharing paused" else "Sharing screen"
            state.muted -> "Muted"
            else -> ""
        }
        if (line.text != message) line.text = message
        line.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        if (details.isInitialized()) {
            response.visibility = if (hasResult && message.isEmpty() && !voiceActive &&
                response.text.isNotBlank()) View.VISIBLE else View.GONE
            reviewAction.visibility = if (hasResult && !expanded && reviewAction.text.isNotBlank()) View.VISIBLE else View.GONE
        }
        mute.visibility = if (showMute) View.VISIBLE else View.GONE
        updateInput()
        handsFree.isEnabled = !state.muted
        handsFree.alpha = if (state.muted) 0.5f else 1f
    }

    private fun updateInput() {
        val typing = !entry.text.isNullOrBlank()
        val available = session?.minimized != true
        val singleRequest = !voiceActive || voicePaused
        mic.visibility = if (available && singleRequest && !busy && session?.muted != true && !typing) View.VISIBLE else View.GONE
        send.visibility = if (available && typing) View.VISIBLE else View.GONE
    }

    fun account(name: String, label: String?) {
        model.visibility = if (label == null) View.GONE else View.VISIBLE
        model.text = label
        model.contentDescription = "$name model: $label"
        connect.visibility = if (label == null) View.VISIBLE else View.GONE
        entry.hint = if (label == null) "Ask Tapwing" else "Ask ChatGPT"
    }

    private var hasResult = false

    fun showHandoff(previous: String) {
        val guidance = "Check the result in the other app."
        show(if (previous.isEmpty()) guidance else "$previous\n$guidance")
        if (previous.isNotEmpty()) status(guidance)
    }

    fun show(message: String, speakable: Boolean = false, button: String? = null, approval: Boolean = false, onClick: () -> Unit = {}) = with(details.value) {
        hasResult = true
        if (tray.visibility == View.VISIBLE) setExpanded(false)
        preview.marker = null
        response.text = message
        read.visibility = if (speakable) View.VISIBLE else View.GONE
        share.visibility = read.visibility
        action.text = button
        updateControls()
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
        hasResult = false
        result.visibility = View.GONE
        setExpanded(false)
        entry.text.clear()
        scroll.scrollTo(0,0)
        status()
    }
}

internal class ToolTray(context: Context) : LinearLayout(context) {
    lateinit var onReveal: () -> Unit
}
