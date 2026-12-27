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
private const val INK = "#15161C"
private const val ACCENT = "#244FF0"
private const val SKY = "#B7DFFF"
private const val LIGHT = "#E6EBFE"
private const val MUTED = "#545863"
private const val PAPER = "#F5F7FC"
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
    var miniTitle: String? = null
        set(value) {
            field = value
            if (pictureInPicture) updateControls()
        }
    private val pipStatus by lazy(LazyThreadSafetyMode.NONE) {
        text("", 13, WHITE, true).apply {
            // Measure against the visible width from the first PiP frame. setSingleLine()
            // creates a horizontally scrolling layout that can place a centered label offscreen.
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            background = shape("#164CCB", 20)
            pad(10, 4)
            gravity = Gravity.CENTER
        }
    }
    private val pipName by lazy(LazyThreadSafetyMode.NONE) {
        text("Tapwing", 16, INK, true).apply {
            gravity = Gravity.CENTER
            compoundDrawablePadding = 5.dp()
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_wing, 0, 0, 0)
        }
    }
    private val pip by lazy(LazyThreadSafetyMode.NONE) {
        stack().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(color("#D0F1FF"),color("#F3FAFF"),color("#CCDAFF")))
            pad(6, 2)
            gravity = Gravity.CENTER
            add(pipName, FIT)
            add(pipStatus, FIT, top = 2)
        }
    }
    val windowContent = FrameLayout(ctx).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(color("#FCFCFE"),color("#F1F5FF"),color("#FAFAFC")))
        addView(root, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL))
        setOnApplyWindowInsetsListener { view, insets ->
            val gutter = maxOf(16.dp(), (view.width - 480.dp()) / 2)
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
        if (enabled) windowContent.addView(pip, FrameLayout.LayoutParams(MATCH, MATCH))
        else {
            windowContent.removeView(pip)
            miniTitle = null
        }
        root.visibility = if (enabled) View.GONE else View.VISIBLE
        windowContent.requestApplyInsets()
        updateControls()
    }

    private val tray = ToolTray(ctx)
    private val menu = icon(R.drawable.ic_wing, "Tapwing tools and sign-in", SKY, INK)
    private val composer = stack(true)
    internal val bar = stack()
    // A fresh scan target if Switch Access loses its pre-timeout Stop selection.
    val dismissTimeout = control("Listening ended. Dismiss", R.drawable.ic_close).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = View.GONE
    }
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
    private val title = text("Tapwing", 20, INK, true)
    private val welcome = stack()
    private val ribbon = VoiceRibbon(ctx)
    private val hero = text("What can I do?", 30, INK, true)
    private val hint = text("", 16, MUTED)
    val floating = control("Floating voice",R.drawable.ic_mic).apply {
        textSize = 17f
        minHeight = 56.dp()
        setTextColor(color(WHITE))
        compoundDrawablesRelative[0]?.setTint(color(WHITE))
        background = ripple(ACCENT,28)
    }
    val phone = control(if (BuildConfig.SCREEN_CONTROL) "Phone control" else "About Float", R.drawable.ic_settings)
    val examples = text("Voice commands", 15, ACCENT, true)
    private val shortcuts = stack(true)
    private val toolTitle = text("Your tools",22,INK,true)
    private val deck = stack()
    val minimize = icon(R.drawable.ic_minimize, "Minimize", INK, PAPER)
    val restore get() = title
    val quit = icon(R.drawable.ic_close, "Quit Tapwing", INK, PAPER)
    val stop = icon(R.drawable.ic_stop, "Stop", WHITE, "#BF3042")
    val voicePause = icon(android.R.drawable.ic_media_pause, "Pause listening", INK, SKY).apply { isFocusable = true }
    val mute = icon(R.drawable.ic_mic, "Mute", INK, PAPER)
    val connect = text("Sign in with ChatGPT", 15, WHITE, true)
    val options = icon(R.drawable.ic_settings, "Settings and help", INK, PAPER)
    val mic = icon(R.drawable.ic_mic, "Speak", INK, WHITE)
    val send = icon(R.drawable.ic_send, "Send command", WHITE, ACCENT)
    val entry = EditText(ctx)
    val offline = control("Use offline", R.drawable.ic_voice).apply { visibility = View.GONE }
    var offerOffline = false
        set(value) {
            field = value
            updateControls()
        }
    val handsFree = control(ctx.getString(R.string.hands_free), R.drawable.ic_voice)
    val model = text("", 14, ACCENT, true)
    private val details = lazy(LazyThreadSafetyMode.NONE) { Tools() }
    val preview get() = details.value.preview
    val reviewAction get() = details.value.action
    val response get() = details.value.response
    val answer get() = details.value.fullAnswer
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

    init {
        root.isFocusableInTouchMode = true
        root.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        root.add(header)
        scroll.isFillViewport = true
        scroll.isVerticalScrollBarEnabled = false
        deck.gravity = Gravity.CENTER
        deck.pad(2,14)
        scroll.addView(deck)
        deck.add(welcome)
        val ribbonHeight = (ctx.resources.configuration.screenHeightDp - 528).coerceIn(80,152)
        welcome.add(ribbon, MATCH, ribbonHeight)
        hero.gravity = Gravity.CENTER
        hero.letterSpacing = -0.025f
        welcome.add(hero,top=4)
        hint.gravity = Gravity.CENTER
        hint.setLineSpacing(5.dp().toFloat(),1f)
        hint.pad(14,8)
        welcome.add(hint)
        deck.add(result)
        deck.add(toolTitle,top=12)
        deck.add(tray,top=12)
        root.add(scroll, MATCH, 0, 1f)
        root.add(modelSlot)
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_wing,0,0,0)
        title.compoundDrawablePadding = 7.dp()
        title.apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = 48.dp()
            pad(6, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        header.add(title, 0, FIT, 1f)
        header.add(mute, 48, 48)
        header.add(minimize, 48, 48, left = 4)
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
        menu.setOnClickListener { setExpanded(!toolsOpen) }
        header.add(options, 48, 48, left = 4)
        header.add(quit, 48, 48, left = 4)
        connect.apply {
            background = ripple(WHITE, 30, true)
            setTextColor(color(INK))
            gravity = Gravity.CENTER
            pad(12, 14)
            minHeight = 48.dp()
            isFocusable = true
        }
        tray.add(connect,top=10)
        offline.background = ripple("#00000000",28)
        offline.setCompoundDrawables(null,null,null,null)
        offline.setTextColor(color(MUTED))
        modelSlot.add(model, MATCH, 48)
        result.background = shape(WHITE,24,true)
        result.pad(10, 10)
        result.visibility = View.GONE

        handsFree.apply {
            textSize = 17f
            background = ripple(INK,32)
            setTextColor(color(WHITE))
            minHeight = 56.dp()
            setCompoundDrawablesRelativeWithIntrinsicBounds(ctx.getDrawable(R.drawable.ic_voice)!!.mutate().apply {
                setTint(color(WHITE))
            },null,null,null)
            pad(22,12)
        }
        tray.addView(floating,0,LayoutParams(MATCH,FIT))
        tray.addView(handsFree,1,LayoutParams(MATCH,FIT).apply { topMargin = 8.dp() })
        phone.setCompoundDrawables(null,null,null,null)
        phone.setTextColor(color(ACCENT))
        phone.textSize = 15f
        examples.gravity = Gravity.CENTER
        examples.minHeight = 48.dp()
        examples.isFocusable = true
        examples.background = ripple("#00000000",24)
        shortcuts.add(phone,0,FIT,1f)
        shortcuts.add(examples,0,FIT,1f)
        tray.add(shortcuts,top=6)
        tray.add(offline,top=4)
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
        // A delayed selection at Stop's trailing edge must never hit Speak.
        composer.add(mic, 48, 48)
        composer.add(entry,0,FIT,1f)
        composer.add(send, 48, 48)
        composer.add(voicePause, 48, 48, left = 4)
        composer.add(stop, 48, 48, left = 4)
        bar.add(dismissTimeout)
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
        val fullAnswer = text("",18,INK)
        val extra = text("",14,MUTED)

        init {
            val resultHeader = stack(true)
            resultHeader.gravity = Gravity.END
            resultHeader.add(share,48,48)
            resultHeader.add(read,48,48,left=5)
            clear.gravity = Gravity.CENTER
            resultHeader.add(clear,60,48)
            result.add(resultHeader)
            fullAnswer.apply {
                setLineSpacing(4.dp().toFloat(),1f)
                pad(8,12)
                setTextIsSelectable(true)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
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
                isFocusable = true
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

    private var toolsOpen = false
    private fun setExpanded(expanded: Boolean) {
        toolsOpen = expanded
        menu.contentDescription = if (expanded) "Close tools" else "Tapwing tools and sign-in"
        menu.setColorFilter(color(if (expanded) INK else SKY))
        menu.background = ripple(if (expanded) SKY else INK, 30)
        updateControls()
        scroll.scrollTo(0, 0)
    }

    fun reveal(target: View): Boolean {
        if (session?.minimized == true || pictureInPicture) return false
        if (details.isInitialized() && target === response) return false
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
        "Tapwing listens again after each request and acts on authorized commands immediately. Use Pause to take a break or Stop to end the session. Anyone nearby can issue commands.\n\n" +
            (if (BuildConfig.SCREEN_CONTROL) "Enable Calculator access separately for arithmetic. Other apps may still ask you to confirm.\n\n"
             else "Arithmetic runs on this phone. Floating voice can open apps but cannot read or operate their screens.\n\n") +
            "Prefer typing or tapping the mic? You can enable hands-free later in Tapwing tools.",
        onAccept, onDecline)

    fun offerBackgroundListening(onAccept: () -> Unit, onDecline: () -> Unit) = offer(
        "Listen in other apps?",
        "During a hands-free session, Tapwing can keep using the microphone and acting on commands while other apps are open.\n\n" +
            "To end listening, tap Stop in the Tapwing notification. Choose Not now to listen only in Tapwing. " +
            (if (BuildConfig.SCREEN_CONTROL) "Phone control adds app navigation, taps and typing. "
             else "While another app is open, you can ask for the time, date, arithmetic or ChatGPT. Use Floating voice to open apps and search without returning. ") +
            "Say “Ask ChatGPT” before a question to send it to OpenAI when connected. Say Pause to close the microphone. Tap the floating mic or use Resume in Tapwing to listen again.",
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
        voicePause.contentDescription = if (voicePaused) "Resume" else "Pause listening"
        if (active && toolsOpen) setExpanded(false)
        else updateControls()
    }

    fun feedback(kind: Feedback, message: String) {
        phase = kind
        headline = kind.title
        prompt = message
        busy = kind == Feedback.LISTENING || kind == Feedback.THINKING || kind == Feedback.ACTING
        if (busy && toolsOpen) setExpanded(false)
        updateControls()
    }

    fun status(title: String = "", hint: String = "", busy: Boolean = false) {
        phase = Feedback.IDLE
        headline = title
        prompt = ""
        this.busy = busy
        if (busy && toolsOpen) setExpanded(false)
        updateControls()
    }

    var checkingSpeech = false
        set(value) {
            if (field == value) return
            field = value
            if (value && toolsOpen) setExpanded(false) else updateControls()
        }
    var directListening = false
        set(value) {
            if (field == value) return
            field = value
            if (value && toolsOpen) setExpanded(false) else updateControls()
        }

    private val directControls get() = checkingSpeech || directListening
    private val safetyOnly get() = awaitingStop || directControls

    var awaitingStop = false
        private set

    fun holdStop(hold: Boolean) {
        awaitingStop = hold
        updateControls()
    }

    private var busy = false
    private var session: SessionState? = null

    fun renderSession(state: SessionState) {
        if (state.stopped && details.isInitialized()) preview.marker = null
        session = state
        if (!state.stopped && !voiceActive) awaitingStop = false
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
        connect.text = if (state.signedIn) "Connect to ChatGPT" else "Sign in with ChatGPT"
        updateControls()
    }

    private fun updateControls() {
        val state = session ?: return
        val expanded = toolsOpen
        val normal = !state.minimized && !safetyOnly
        val active = safetyOnly || voiceActive || busy || phase == Feedback.QUESTION ||
            phase == Feedback.GUIDE || (!state.stopped && hasResult)
        val idle = !busy && !voiceActive && !checkingSpeech && (!hasResult || state.stopped)
        val tools = normal && (expanded || idle)
        tray.visibility = if (tools) View.VISIBLE else View.GONE
        toolTitle.visibility = if (normal && expanded) View.VISIBLE else View.GONE
        welcome.visibility = if (!state.minimized && !awaitingStop && !expanded && (directControls || idle || voiceActive && !hasResult || busy && !hasResult ||
            voiceActive && (phase == Feedback.IDLE || phase == Feedback.LISTENING)))
            View.VISIBLE else View.GONE
        ribbon.running = (directControls || busy && !voicePaused) && welcome.visibility == View.VISIBLE
        hero.text = when {
            directControls -> if (checkingSpeech) "Checking voice…" else headline.ifEmpty { "Listening" }
            voicePaused -> "Voice paused"
            busy || voiceActive -> headline.ifEmpty { "Listening" }.takeIf { it.length < 28 } ?: "Hands-free"
            state.stopped -> "Session ended"
            else -> "What can I do?"
        }
        hint.text = when {
            directControls -> "Choose Mute or Stop to finish."
            voicePaused -> "Choose Resume when you’re ready."
            voiceActive -> "Say “pause” for a break or “stop” to finish."
            busy -> "Use Stop to cancel this request."
            else -> "Choose Floating voice to keep listening while you use other apps."
        }
        result.visibility = if (normal && hasResult && (expanded || !state.stopped && (!voiceActive ||
                phase == Feedback.QUESTION || phase == Feedback.GUIDE || phase == Feedback.ERROR))) View.VISIBLE else View.GONE
        deck.gravity = if (result.visibility == View.VISIBLE || expanded)
            Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER
        modelSlot.visibility = if (normal && !voiceActive) View.VISIBLE else View.GONE
        header.visibility = if (safetyOnly && !state.minimized) View.GONE else View.VISIBLE
        minimize.visibility = if (state.minimized || expanded || busy) View.GONE else View.VISIBLE
        options.visibility = if (normal && !busy) View.VISIBLE else View.GONE
        quit.visibility = if (expanded && !active) View.VISIBLE else View.GONE
        scroll.visibility = if (!state.minimized && !awaitingStop) View.VISIBLE else View.GONE
        // The direct Speak view is decorative. Keep the live status and the two safety actions in the scan.
        scroll.importantForAccessibility = if (safetyOnly) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val inlineMute = directControls && !state.minimized && !awaitingStop
        val muteHost = if (inlineMute) composer else header
        if (mute.parent !== muteHost) {
            (mute.parent as ViewGroup).removeView(mute)
            muteHost.addView(mute, if (inlineMute) composer.indexOfChild(voicePause) else 1)
        }
        // Keep the editor's layout space so Stop stays under a delayed selection.
        entry.visibility = when {
            state.minimized -> View.GONE
            safetyOnly -> View.INVISIBLE
            else -> View.VISIBLE
        }
        menu.visibility = if (safetyOnly) View.INVISIBLE else View.VISIBLE
        offline.visibility = if (offerOffline && !safetyOnly) View.VISIBLE else View.GONE
        title.text = when {
            !state.minimized -> "Tapwing"
            state.muted -> "Muted"
            headline.isNotBlank() -> headline
            else -> "Restore"
        }
        if (pictureInPicture) {
            pipStatus.text = when {
                state.stopped -> "Stopped"
                busy && headline == "Listening" -> "Listening"
                miniTitle != null -> miniTitle
                state.muted -> "Muted"
                hasResult -> "Task open"
                else -> "Ready"
            }
        }
        title.contentDescription = if (state.minimized) "Restore Tapwing" else null
        val showMute = inlineMute || busy || state.muted || expanded
        stop.visibility = if (active) View.VISIBLE else View.GONE
        bar.visibility = if (state.minimized) View.GONE else View.VISIBLE
        voicePause.visibility = if (voiceActive && !state.minimized && !directControls) View.VISIBLE else View.GONE
        voicePause.isEnabled = !state.muted
        voicePause.alpha = if (state.muted) 0.5f else 1f
        dismissTimeout.visibility = if (awaitingStop) View.VISIBLE else View.GONE
        val message = when {
            awaitingStop && phase == Feedback.IDLE -> ""
            phase == Feedback.QUESTION -> (if (state.muted) "Muted. " else "") + prompt.ifBlank { "Your input" }
            voicePaused && state.muted && phase == Feedback.IDLE && !busy -> "Open tools and Unmute to resume"
            voicePaused && phase == Feedback.IDLE && !busy -> "Paused"
            phase == Feedback.LISTENING -> if (voiceActive && prompt == "Ready — what should I do?") prompt else "Listening"
            phase == Feedback.ERROR || phase == Feedback.GUIDE || phase == Feedback.VERIFIED ->
                prompt.ifBlank { headline }
            headline.isNotBlank() -> headline
            state.muted -> "Muted"
            else -> ""
        }
        if (line.text != message) line.text = message
        line.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        if (details.isInitialized()) {
            response.visibility = if (!safetyOnly && state.stopped && message.isEmpty() && !voiceActive &&
                response.text.isNotBlank()) View.VISIBLE else View.GONE
            reviewAction.visibility = if (!safetyOnly && hasResult && !expanded && reviewAction.text.isNotBlank()) View.VISIBLE else View.GONE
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
        mic.visibility = if (!safetyOnly && available && singleRequest && !busy && session?.muted != true && !typing) View.VISIBLE else View.GONE
        send.visibility = if (!safetyOnly && available && typing) View.VISIBLE else View.GONE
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
        if (toolsOpen) setExpanded(false)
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

    fun attachment(bitmap: Bitmap?, snippet: String?) = with(details.value) {
        preview.marker = null
        preview.setImageBitmap(bitmap)
        preview.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        extra.text = snippet
        extra.visibility = if (snippet == null) View.GONE else View.VISIBLE
    }

    fun clearSpeechSetup() {
        if (details.isInitialized() && reviewAction.text in listOf("Speech setup", "Retry speech")) show("")
    }

    fun reset() {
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
