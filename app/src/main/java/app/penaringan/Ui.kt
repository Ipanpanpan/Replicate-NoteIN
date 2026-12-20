package app.penaringan

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.TextView
import kotlin.math.roundToInt

/** Colours and shapes shared by every screen. Drawn in code, so the app needs no UI library. */
internal object Ui {
    val BACKGROUND = 0xfff5f3ec.toInt()
    val SURFACE = 0xffffffff.toInt()
    val OUTLINE = 0xffe1e5dd.toInt()
    val DESK = 0xffe6eae2.toInt()
    val INK = 0xff1f2421.toInt()
    val MUTED = 0xff5f6d64.toInt()
    val ACCENT = 0xff2f6b52.toInt()
    val ACCENT_SOFT = 0xffe3efe7.toInt()
    val ON_ACCENT = 0xffffffff.toInt()
    val DANGER = 0xffb3362f.toInt()
    val DANGER_SOFT = 0xfffbe9e7.toInt()

    enum class Style { PLAIN, SOFT, FILLED, DANGER }

    fun Context.dp(value: Number) = (value.toFloat() * resources.displayMetrics.density).roundToInt()

    fun Context.rounded(color: Int, radius: Number, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
        if (stroke != null) setStroke(dp(1), stroke)
    }

    fun Context.text(value: String, size: Float, color: Int = INK, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** A button at least 48 dp square, as Android asks for touch targets. */
    fun Context.button(value: String, style: Style = Style.PLAIN, action: () -> Unit) =
        text(value, 14f, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            setButtonStyle(style)
            setOnClickListener { action() }
            isFocusable = true
        }

    fun TextView.setButtonStyle(style: Style) {
        val (fill, ink) = when (style) {
            Style.PLAIN -> 0x00000000 to ACCENT
            Style.SOFT -> ACCENT_SOFT to ACCENT
            Style.FILLED -> ACCENT to ON_ACCENT
            Style.DANGER -> DANGER_SOFT to DANGER
        }
        setTextColor(ink)
        // Inset inside the 48 dp target, so neighbouring buttons do not touch.
        val shape = context.rounded(fill, 12)
        // An inset background replaces the padding with its insets, so put the padding back.
        val start = paddingStart
        val end = paddingEnd
        background = android.graphics.drawable.InsetDrawable(shape, 0, context.dp(4), 0, context.dp(4))
        setPaddingRelative(start, 0, end, 0)
        foreground = RippleDrawable(ColorStateList.valueOf(0x242f6b52), null, shape)
    }

    /** A thin rule between bars. */
    fun Context.divider() = View(this).apply { setBackgroundColor(OUTLINE) }
}

/** A small rounded tile with a letter, so books, imports, and folders are easy to tell apart. */
internal class Badge(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val bounds = RectF()
    private var glyph = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(kind: Kind, title: String) {
        fill.color = kind.background
        letter.color = kind.foreground
        glyph = title.trim().take(1).uppercase().ifEmpty { "•" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        val radius = width * 0.28f
        canvas.drawRoundRect(bounds, radius, radius, fill)
        letter.textSize = height * 0.44f
        val baseline = height / 2f - (letter.descent() + letter.ascent()) / 2f
        canvas.drawText(glyph, width / 2f, baseline, letter)
    }

    enum class Kind(val background: Int, val foreground: Int) {
        FOLDER(0xfffbedc9.toInt(), 0xff8a5a00.toInt()),
        BOOK(0xffdcefe3.toInt(), 0xff2f6b52.toInt()),
        IMPORTED(0xffdde8f7.toInt(), 0xff2557a0.toInt()),
    }
}
