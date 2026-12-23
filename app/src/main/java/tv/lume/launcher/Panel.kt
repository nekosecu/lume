package tv.lume.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.nayuki.qrcodegen.QrCode

/**
 * One choice in a list. [checked] shows On or Off, or a tick when it is [oneOf] several; [keepOpen] redraws
 * the page after OK. [picture] fills a small image in front: square for app icons, or [wide].
 */
class Choice(
    val label: String, val detail: String? = null, val checked: Boolean? = null, val oneOf: Boolean = false, val keepOpen: Boolean = false,
    val wide: Boolean = false, val picture: ((ImageView) -> Unit)? = null, val action: () -> Unit,
)

/** A line of text to be typed at the top of a page. */
class Field(val hint: String, val onDone: (String) -> Unit)

/** A page of the panel, built afresh every time it is shown so it always tells the truth. */
class PanelPage(val title: String, val note: String? = null, val field: Field? = null, val choices: () -> List<Choice>)

private fun rounded(view: View, radius: Float) = GradientDrawable().apply { cornerRadius = view.dp(radius).toFloat() }

/** One line of a list of choices. */
class ChoiceRow(context: Context, choice: Choice) : LinearLayout(context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(46)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        isFocusable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rounded(this@ChoiceRow, 10f).apply { setColor(Look.focus) })
            addState(intArrayOf(), rounded(this@ChoiceRow, 10f).apply { setColor(0) })
        }
        choice.picture?.let { fill ->
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(6).toFloat()) }
                fill(this)
            }, LayoutParams(dp(if (choice.wide) 57 else 30), dp(if (choice.wide) 32 else 30)).apply { marginEnd = dp(12) })
        }
        val label = TextView(context).apply { text = choice.label; textSize = 16f; typeface = Look.medium; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val detail = choice.detail?.let { TextView(context).apply { text = it; textSize = 12.5f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END } }
        addView(LinearLayout(context).apply { orientation = VERTICAL; addView(label); detail?.let(::addView) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val state = choice.checked?.let { on -> context.getString(if (on) R.string.on else R.string.off) }
        val mark = choice.checked?.let { on ->
            TextView(context).apply { text = if (choice.oneOf) (if (on) "✓" else "") else state; textSize = if (choice.oneOf) 18f else 14f; typeface = Look.medium }
                .also { addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) }) }
        }
        fun paint(focused: Boolean) {
            label.setTextColor(if (focused) Look.onFocus else Look.TEXT)
            detail?.setTextColor(if (focused) (Look.onFocus and 0xFFFFFF) or (0xC8 shl 24) else Look.muted)
            mark?.setTextColor(if (focused) Look.onFocus else if (choice.checked == true) Look.accent else Look.faint)
        }
        paint(false)
        contentDescription = listOfNotNull(choice.label, choice.detail, state).joinToString(", ")
        onFocusChangeListener = OnFocusChangeListener { _, has -> paint(has); if (has) onChosen?.invoke() }
        setOnClickListener { onOk?.invoke() }
    }

    var onChosen: (() -> Unit)? = null
    var onOk: (() -> Unit)? = null
}

/** What panels stand on: plain, or thick glass over [frost], the blurred screen behind it, lined up with the real one. */
class Ground(private val view: View, private val radius: Float = 0f) : Drawable() {
    var frost: Bitmap? = null
        set(value) { field = value; invalidateSelf() }
    private val gloss = if (Look.glass) Gloss(view.resources.displayMetrics.density) else null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val shape = android.graphics.Path()
    private val box = RectF()
    private val screen = Rect()

    override fun onBoundsChange(r: Rect) { box.set(r); shape.reset(); shape.addRoundRect(box, radius, radius, android.graphics.Path.Direction.CW) }

    override fun draw(canvas: Canvas) {
        if (gloss == null) { paint.color = Look.panel; canvas.drawPath(shape, paint); return }
        val seen = frost
        if (seen == null) { paint.color = Look.background; canvas.drawPath(shape, paint) } else {
            canvas.save()
            canvas.clipPath(shape)
            val all = view.resources.displayMetrics
            screen.set(-view.left, -view.top, all.widthPixels - view.left, all.heightPixels - view.top)
            paint.alpha = 255
            canvas.drawBitmap(seen, null, screen, paint)
            canvas.restore()
        }
        gloss.draw(canvas, box, radius)
    }

    /** Looks at the screen before the panel covers it, then lets it in. Other styles have nothing to wait for. */
    fun look(then: () -> Unit) {
        val activity = view.context as? android.app.Activity
        if (gloss == null || activity == null) return then()
        Frost.take(activity) { frost = it; then() }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Unused by the system") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The one menu in the launcher: slides in from the right for options and settings. Back goes up a level. */
class Panel(context: Context, private val onClosed: () -> Unit) : FrameLayout(context) {
    private class Level(val page: PanelPage, var focused: Int = -1)

    /** Where the user was when the panel opened, and goes back to. */
    private var from: View? = null

    private val levels = ArrayList<Level>()
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val title = TextView(context).apply {
        setTextColor(Look.TEXT); textSize = 22f; typeface = Look.medium; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }
    private val note = TextView(context).apply { setTextColor(Look.muted); textSize = 13f; setLineSpacing(0f, 1.15f) }
    private val sheet: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = Ground(this, if (Look.glass) dp(24).toFloat() else 0f)
        setPadding(dp(20), dp(28), dp(20), 0)
        addView(title, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(12); marginEnd = dp(12) })
        addView(note, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(12); marginEnd = dp(12); topMargin = dp(8) })
        addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false; clipToPadding = false; isFocusable = false
            setPadding(0, dp(14), 0, dp(28)); addView(list)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    val isOpen get() = levels.isNotEmpty()

    init {
        visibility = View.GONE
        // Glass that lets nothing through is no glass: under it the screen is dimmed less, and the sheet floats.
        setBackgroundColor(if (Look.glass) 0x40000000 else 0x8C000000.toInt())
        addView(sheet, LayoutParams(dp(348), LayoutParams.MATCH_PARENT, Gravity.END).apply { if (Look.glass) setMargins(0, dp(14), dp(14), dp(14)) })
    }

    /** [still] is for a screen that was just rebuilt with the panel open: it is simply there again. */
    fun open(page: PanelPage, still: Boolean = false) {
        val first = !isOpen
        if (first) from = rootView.findFocus()
        levels += Level(page)
        draw()
        if (!first) return
        visibility = View.VISIBLE
        val ground = sheet.background as Ground
        animate().cancel()
        if (still) {
            // Just rebuilt: the screen behind has to be drawn once before there is anything to see through the glass.
            if (Look.glass) { alpha = 0f; postDelayed({ ground.look { alpha = 1f } }, 60) }
            return
        }
        alpha = 0f
        sheet.translationX = dp(60).toFloat()
        ground.look {
            if (isOpen) {
                animate().alpha(1f).setDuration(150).withEndAction(null).start()
                sheet.animate().translationX(0f).setDuration(180).start()
            }
        }
    }

    fun back() {
        if (levels.size <= 1) return close()
        levels.removeAt(levels.lastIndex)
        draw()
    }

    fun close() {
        if (!isOpen) return
        levels.clear()
        val back = from
        from = null
        if (back == null || !back.isAttachedToWindow || !back.requestFocus()) onClosed()
        animate().alpha(0f).setDuration(120).withEndAction { if (!isOpen) { visibility = View.GONE; list.removeAllViews() } }.start()
    }

    /** Redraws the page in place, for something that changed while it is open. Not while the user is typing. */
    fun refresh() { if (isOpen && levels.last().page.field == null) draw() }

    /** Puts an answer where the user is looking, in place of the page's note. */
    fun say(text: String, strong: Boolean) {
        if (!isOpen) return
        note.text = text; note.visibility = View.VISIBLE
        note.setTextColor(if (strong) Look.TEXT else Look.muted)
    }

    private fun draw() {
        val level = levels.last()
        title.text = level.page.title
        note.text = level.page.note
        note.setTextColor(Look.muted)
        note.visibility = if (level.page.note == null) View.GONE else View.VISIBLE
        val choices = level.page.choices()
        // Starts on what is chosen now, not at the top.
        if (level.focused < 0) level.focused = choices.indexOfFirst { it.oneOf && it.checked == true }
        val want = level.focused.coerceIn(0, (choices.size - 1).coerceAtLeast(0))
        list.removeAllViews()
        val field = level.page.field?.let(::input)
        field?.let { list.addView(it, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) }) }
        val rows = choices.mapIndexed { i, choice ->
            ChoiceRow(context, choice).also { row ->
                row.onChosen = { level.focused = i }
                row.onOk = { press(choice, level) }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
            }
        }
        (field ?: rows.getOrNull(want))?.requestFocus()
    }

    private fun press(choice: Choice, level: Level) {
        val depth = levels.size
        choice.action()
        // The action may have opened a deeper page or closed the panel itself.
        if (isOpen && levels.size == depth && levels.last() === level) if (choice.keepOpen) draw() else close()
    }

    private fun input(field: Field) = EditText(context).apply {
        hint = field.hint; textSize = 15f; setTextColor(Look.TEXT); setHintTextColor(Look.faint); isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        setPadding(dp(14), 0, dp(14), 0)
        background = rounded(this, 10f).apply { setColor(0x40000000); setStroke(dp(2), Look.focus) }
        setOnEditorActionListener { _, _, _ ->
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            text.toString().trim().takeIf { it.isNotEmpty() }?.let(field.onDone)
            true
        }
    }

    /** Focus can't wander out from under the panel. */
    override fun focusSearch(focused: View?, direction: Int): View? = FocusFinder.getInstance().findNextFocus(list, focused, direction) ?: focused
}

/** A QR code of about [px] pixels a side; whole pixels per square, so cameras read it at once. */
fun drawCode(text: String, px: Int): Bitmap {
    val qr = QrCode.encodeText(text, QrCode.Ecc.LOW)
    val each = (px / qr.size).coerceAtLeast(2)
    val bitmap = Bitmap.createBitmap(qr.size * each, qr.size * each, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val ink = Paint().apply { color = 0xFF0B0D12.toInt() }
    for (y in 0 until qr.size) for (x in 0 until qr.size) if (qr.getModule(x, y)) canvas.drawRect(x * each * 1f, y * each * 1f, (x + 1f) * each, (y + 1f) * each, ink)
    return bitmap
}
