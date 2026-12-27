package io.github.sundaram2021.tapwing

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.*
import android.widget.LinearLayout.LayoutParams
import kotlin.math.roundToInt

/** Editor chrome only. The renderer owns the image; the activity owns every action. */
class PosterPanel(private val context: Context) {
    private val ink = 0xff101116.toInt()
    private val surface = 0xff22242c.toInt()
    private val secondary = 0xffc2c6d2.toInt()
    private val white = Color.WHITE
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (density * value).roundToInt()

    private fun shape(fill: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
    }

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = row().apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.add(child: View, width: Int = -1, height: Int = -2,
                                 weight: Float = 0f, gap: Int = 0) {
        addView(child, LayoutParams(width, height, weight).apply { topMargin = dp(gap) })
    }

    private fun label(value: String, size: Int = 14, tint: Int = white) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(tint)
        includeFontPadding = false
    }

    private fun button(value: String, description: String, fill: Int = surface,
                       tint: Int = white): TextView = label(value, 15, tint).apply {
        contentDescription = description
        gravity = Gravity.CENTER
        isFocusable = true
        minWidth = dp(48)
        minHeight = dp(48)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = RippleDrawable(ColorStateList.valueOf(0x558b96b5), shape(fill, 26), null)
    }

    private fun icon(description: String, fill: Int, tint: Int, image: Int) = ImageButton(context).apply {
        contentDescription = description
        minimumHeight = dp(48)
        setImageResource(image)
        setColorFilter(tint)
        background = RippleDrawable(ColorStateList.valueOf(0x558b96b5), shape(fill, 26), null)
    }

    private fun field(prompt: String, lines: Int = 1) = EditText(context).apply {
        hint = prompt
        setTextColor(white)
        setHintTextColor(secondary)
        setTextSize(16f)
        isSingleLine = lines == 1
        maxLines = lines
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        isSaveEnabled = false
        minHeight = dp(48)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = shape(surface, 14)
    }

    val title = field("Poster title", 2)
    val details = field("YYYY-MM-DD HH:mm")
    val location = field("Location")
    val reply = field("Draft a reply", 4)
    val command = field("Ask Tapwing").apply {
        background = null
        imeOptions = imeOptions or EditorInfo.IME_ACTION_SEND
    }
    val preview = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Poster preview"
        setBackgroundColor(0xff191b22.toInt())
    }
    val photo: View = button("Photo", "Choose photo", ink)
    val larger: View = button("+", "Increase title size").apply { textSize = 22f }
    val smaller: View = button("−", "Decrease title size").apply { textSize = 22f }
    val color: View = button("Color", "Change title color")
    val font: View = button("Aa", "Change font").apply { textSize = 19f }
    val calendar: View = button("Add to calendar", "Review in Calendar")
    val share: View = button("Take over", "Take over and choose where to share", MINT, ink)
    val save: View = button("Save", "Save JPEG", white, ink)
    val mic: View = icon("Speak", 0xffabe3ff.toInt(), ink, R.drawable.ic_mic)
    val submit: View = icon("Submit command", surface, white, R.drawable.ic_send)
    val stop: View = icon("Close poster editor", ink, white, R.drawable.ic_close)
    val status = label("", 14, MINT).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }

    private fun LinearLayout.input(name: String, editor: EditText) {
        editor.id = View.generateViewId()
        add(label(name, 13, secondary).apply { labelFor = editor.id }, gap = 16)
        add(editor, gap = 6)
    }

    val root: View = column().apply {
        setBackgroundColor(ink)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isFocusableInTouchMode = true
        setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            } else {
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        add(row().apply {
            setPadding(dp(4), dp(6), dp(12), dp(6))
            add(stop, dp(48))
            add(label("Poster", 18), 0, weight = 1f)
            add(photo, dp(76))
            add(save, dp(80))
        })
        val body = column().apply {
            setPadding(dp(14), 0, dp(14), dp(16))
            val screen = context.resources.configuration
            add(preview, height = dp((screen.screenHeightDp / 2).coerceIn(200, 480)))
            add(row().apply {
                background = shape(surface, 26)
                for (tool in listOf(font, smaller, larger, color)) add(tool, 0, weight = 1f)
            }, gap = 10)
            input("Title", title)
            input("Date and time", details)
            input("Place", location)
            add(calendar, gap = 12)
            input("Reply", reply)
            add(label("Review the draft, then send it yourself in the app you choose.", 14, secondary), gap = 10)
            add(share, gap = 12)
        }
        add(ScrollView(context).apply {
            addView(body)
            isVerticalScrollBarEnabled = true
        }, height = 0, weight = 1f)
        add(status.apply { setPadding(dp(14), 0, dp(14), 0) }, gap = 6)
        add(row().apply {
            setPadding(dp(12), dp(6), dp(12), dp(10))
            add(row().apply {
                background = shape(surface, 30)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                add(command, 0, weight = 1f)
                add(submit, dp(48))
                add(mic, dp(48))
                submit.visibility = View.GONE
                command.onDraftChanged {
                    submit.visibility = if (it.isNullOrBlank()) View.GONE else View.VISIBLE
                }
            })
        })
    }
}
