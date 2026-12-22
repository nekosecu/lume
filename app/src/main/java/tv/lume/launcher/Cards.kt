package tv.lume.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View

/**
 * A focusable tile that draws itself. Gaining focus scales it and draws a ring: neither changes its
 * size in the layout, so nothing around it ever moves or has to be measured again.
 */
abstract class Card(context: Context, private val cardW: Int, private val cardH: Int, private val below: Int = 0) : View(context) {
    /** Room around the artwork for the ring. */
    val ring = ringSpace(context)
    protected val box = RectF()
    protected val radius = dp(10).toFloat()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(2.5f).toFloat(); color = Look.focus
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = Look.edge }
    private var bitmap: Bitmap? = null
    private var fade: ValueAnimator? = null
    protected var artShown = 0f
        private set

    init {
        isFocusable = true
        isClickable = true
        isLongClickable = true
        box.set(ring.toFloat(), ring.toFloat(), (ring + cardW).toFloat(), (ring + cardH).toFloat())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(cardW + ring * 2, cardH + ring * 2 + below)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        pivotX = w / 2f
        pivotY = box.centerY()
    }

    protected fun tile(color: Int) { fill.color = color; invalidate() }

    /** Fills [into] (the whole tile by default) with [next], trimming whatever doesn't fit its shape. */
    protected fun show(next: Bitmap?, animate: Boolean, into: RectF = box) {
        fade?.cancel()
        bitmap = next
        art.shader = next?.let {
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val scale = maxOf(into.width() / it.width, into.height() / it.height)
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(into.centerX() - it.width * scale / 2, into.centerY() - it.height * scale / 2)
                })
            }
        }
        artBox.set(into)
        if (next != null && animate) {
            fade = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 180
                addUpdateListener { artShown = it.animatedValue as Float; invalidate() }
                start()
            }
        } else artShown = if (next == null) 0f else 1f
        invalidate()
    }

    private val artBox = RectF()

    override fun onDraw(canvas: Canvas) {
        if (artShown < 1f || artBox != box) canvas.drawRoundRect(box, radius, radius, fill)
        if (artShown < 1f) drawEmpty(canvas)
        if (bitmap != null) {
            art.alpha = (artShown * 255).toInt()
            canvas.drawRoundRect(artBox, radius, radius, art)
        }
        if (Look.edge != 0 && artBox != box) canvas.drawRoundRect(box.left + 1, box.top + 1, box.right - 1, box.bottom - 1, radius, radius, edge)
        drawOver(canvas)
        if (isFocused) {
            val out = ring - ringPaint.strokeWidth / 2
            canvas.drawRoundRect(box.left - out, box.top - out, box.right + out, box.bottom + out, radius + out, radius + out, ringPaint)
        }
    }

    /** Under the artwork, until it arrives. */
    protected open fun drawEmpty(canvas: Canvas) {}
    protected open fun drawOver(canvas: Canvas) {}

    override fun onFocusChanged(gained: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gained, direction, previous)
        val scale = if (gained) FOCUS_SCALE else 1f
        animate().scaleX(scale).scaleY(scale).setDuration(130).start()
        translationZ = if (gained) 1f else 0f // the ring draws over its neighbours
        invalidate()
    }

    /** Lets go of the artwork while another app is on screen. */
    open fun release() {}

    /** Asks again for artwork that is missing or was let go. */
    open fun retry() {}

    companion object {
        const val FOCUS_SCALE = 1.05f
        fun ringSpace(context: Context) = context.dp(4.5f)
    }
}

/** A film or series: its poster, its rating in the corner, and its name if the poster can't be shown. */
class PosterCard(context: Context, private val w: Int, h: Int) : Card(context, w, h) {
    private var title: Title? = null
    private var request: Images.Request? = null
    private var needsArt = false
    private var showRating = true
    private var nameLayout: StaticLayout? = null
    private val nameWidth = w - dp(16)
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.muted; textSize = dp(13).toFloat(); typeface = Look.medium }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD90B0D12.toInt() }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = dp(11).toFloat(); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val star = android.graphics.Path()
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.GOLD }

    init {
        val r = dp(5).toFloat()
        for (i in 0 until 10) {
            val a = Math.PI / 5 * i - Math.PI / 2
            val d = if (i % 2 == 0) r else r * 0.45f
            val x = (Math.cos(a) * d).toFloat(); val y = (Math.sin(a) * d).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
    }

    /** Null while the row is still loading. */
    fun bind(next: Title?, ratings: Boolean) {
        showRating = ratings
        if (next != null && next == title && !needsArt) return invalidate()
        val samePoster = next != null && next.poster == title?.poster && next.id == title?.id && !needsArt
        title = next
        contentDescription = next?.let { t -> listOfNotNull(t.name, t.years, t.ratingText?.let { "${t.ratedBy} $it" }).joinToString(", ") } ?: context.getString(R.string.loading)
        nameLayout = next?.let {
            StaticLayout.Builder.obtain(it.name, 0, it.name.length, namePaint, nameWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).build()
        }
        tile(if (next == null) Look.panel else Look.card)
        if (!samePoster) loadArt()
    }

    private fun loadArt() {
        request?.cancel()
        removeCallbacks(again)
        show(null, false)
        needsArt = false
        val url = title?.poster ?: return
        // The catalogue's small poster is 300 px wide: plenty at 1080p, soft on a 4K interface.
        val sized = if (w > 320) url.replace("metahub.space/poster/small/", "metahub.space/poster/medium/") else url
        Images.cached(sized, w)?.let { return show(it, false) }
        request = Images.load(sized, w, onFail = {
            needsArt = it == Images.Failure.OFFLINE
            if (needsArt) postDelayed(again, 15_000)
        }) { show(it, true) }
    }

    private val again = Runnable { if (needsArt && isAttachedToWindow) loadArt() }

    override fun retry() { if (needsArt) loadArt() }

    override fun release() {
        request?.cancel()
        if (title?.poster != null) { show(null, false); needsArt = true }
    }

    override fun drawEmpty(canvas: Canvas) {
        val text = nameLayout ?: return
        // Leaves quickly as the poster comes in, rather than showing through it.
        namePaint.alpha = (0xB8 * (1f - artShown * 2).coerceAtLeast(0f)).toInt()
        canvas.save()
        canvas.translate(box.left + (box.width() - nameWidth) / 2, box.centerY() - text.height / 2f)
        text.draw(canvas)
        canvas.restore()
    }

    override fun drawOver(canvas: Canvas) {
        val score = title?.ratingText?.takeIf { showRating } ?: return
        val h = dp(19).toFloat()
        val textW = scorePaint.measureText(score)
        val right = box.right - dp(6); val top = box.top + dp(6)
        val left = right - textW - dp(23)
        canvas.drawRoundRect(left, top, right, top + h, h / 3, h / 3, badgePaint)
        canvas.save()
        canvas.translate(left + dp(11), top + h / 2)
        canvas.drawPath(star, starPaint)
        canvas.restore()
        canvas.drawText(score, left + dp(18), top + h / 2 - (scorePaint.ascent() + scorePaint.descent()) / 2, scorePaint)
    }
}

/** An app: its TV banner, or its icon on a plain tile of the same shape, with the name underneath. */
class AppCard(context: Context, w: Int, h: Int, private val labelHeight: Int) : Card(context, w, h, labelHeight) {
    private var label = ""
    private var shown: CharSequence = ""
    private val iconBox = RectF()
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(12.5f).toFloat(); typeface = Look.medium; textAlign = Paint.Align.CENTER }
    private var hint: String? = null

    init {
        val icon = h * 0.62f
        iconBox.set(box.centerX() - icon / 2, box.centerY() - icon / 2, box.centerX() + icon / 2, box.centerY() + icon / 2)
    }

    fun bind(app: AppEntry) {
        text(app.label)
        tile(if (app.isBanner || Look.style != Style.FLAT) Look.card else app.tint)
        show(app.art, false, if (app.isBanner) box else iconBox)
    }

    /** The tile at the end of the pinned apps that leads to the rest. */
    fun bindAllApps(icon: Bitmap) {
        text(context.getString(R.string.all_apps))
        tile(Look.card)
        show(icon, false, iconBox)
    }

    /** While it is being moved along the row, the name gives way to what the arrows do. */
    fun moving(on: Boolean) { hint = if (on) context.getString(R.string.moving) else null; invalidate() }

    private fun text(value: String) {
        label = value
        contentDescription = value
        shown = TextUtils.ellipsize(value, labelPaint, box.width(), TextUtils.TruncateAt.END)
    }

    override fun drawOver(canvas: Canvas) {
        labelPaint.color = if (isFocused) Look.TEXT else Look.muted
        val y = height - labelHeight / 2f - (labelPaint.ascent() + labelPaint.descent()) / 2 + dp(1)
        val text = hint ?: shown
        canvas.drawText(text, 0, text.length, box.centerX(), y, labelPaint)
    }
}
