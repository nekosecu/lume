package tv.lume.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * The focused title's picture, in the top right corner, melting into whatever background there is to the
 * left and below. The melting is done once per picture: the view keeps its result until it changes.
 */
class Backdrop(context: Context) : View(context) {
    private val m = context.metrics()
    private val area = RectF()
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fromLeft = Paint()
    private val fromBelow = Paint()
    private val fromAbove = Paint()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        listOf(fromLeft, fromBelow).forEach { it.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        fromAbove.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }

    /** Down to a little below where the rows begin, and 16:9. */
    val tall = minOf(dp(m.rowsTop + 40f).toFloat(), dp(m.width) * 0.78f * 9 / 16).toInt()
    val wide = tall * 16 / 9
    private var front: Bitmap? = null
    private var back: Bitmap? = null
    private var mix = 1f
    private var fade: ValueAnimator? = null
    private var request: Images.Request? = null
    private var url: String? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        area.set(0f, 0f, w.toFloat(), h.toFloat())
        val solid = 0xFF shl 24
        fromLeft.shader = LinearGradient(0f, 0f, w * 0.6f, 0f, intArrayOf(0, 0, 0x4F shl 24, solid), floatArrayOf(0f, 0.03f, 0.38f, 1f), Shader.TileMode.CLAMP)
        fromBelow.shader = LinearGradient(0f, h.toFloat(), 0f, h * 0.45f, intArrayOf(0, 0, solid), floatArrayOf(0f, 0.02f, 1f), Shader.TileMode.CLAMP)
        // Keeps the clock and the settings button readable over a bright sky.
        fromAbove.shader = LinearGradient(0f, 0f, 0f, dp(m.contentTop * 1.3f).toFloat(), 0xB0 shl 24, 0, Shader.TileMode.CLAMP)
    }

    /** Waits for the focus to settle, so moving along a row doesn't flash or download every picture passed. */
    fun show(next: String?) {
        if (next == url) return
        url = next
        request?.cancel()
        removeCallbacks(preview); removeCallbacks(full)
        if (next == null) { arrived = null; return swap(null) }
        val ready = Images.cached(next, fullWidth())
        if (ready != null) { arrived = next; return swap(ready) }
        postDelayed(preview, 140)
        postDelayed(full, 480)
    }

    /** The address whose picture is on screen, sharp or not. Nobody else's picture may stay under a new title. */
    private var arrived: String? = null

    private fun fullWidth() = area.width().toInt().coerceIn(480, 1920)

    /** A 15 KB version first: on screen in a blink, and soft edges hide that it isn't sharp yet. */
    private val preview = Runnable {
        val small = url?.let { it.replace("/background/medium/", "/background/small/").replace("/t/p/w1280/", "/t/p/w300/") }?.takeIf { it != url } ?: return@Runnable
        val wanted = url
        request = Images.load(small, 480) { arrived = wanted; swap(it) }
    }
    private val full = Runnable {
        val wanted = url ?: return@Runnable
        val earlier = request
        request = Images.load(wanted, fullWidth(), onFail = { if (url == wanted && arrived != wanted) swap(null) }) {
            earlier?.cancel()
            arrived = wanted
            swap(it)
        }
    }

    private fun swap(next: Bitmap?) {
        if (next === front) return
        fade?.cancel()
        back = if (mix > 0.5f) front else back
        front = next
        mix = 0f
        fade = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener { mix = it.animatedValue as Float; if (mix == 1f) back = null; invalidate() }
            start()
        }
    }

    fun release() { fade?.cancel(); removeCallbacks(preview); removeCallbacks(full); request?.cancel(); front = null; back = null; url = null; mix = 1f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        if (front == null && back == null) return
        back?.let { picture.alpha = if (front == null) ((1 - mix) * 255).toInt() else 255; draw(canvas, it) }
        front?.let { picture.alpha = (mix * 255).toInt(); draw(canvas, it) }
        canvas.drawRect(area.left, 0f, area.right, dp(m.contentTop * 1.3f).toFloat(), fromAbove)
        canvas.drawRect(area, fromLeft)
        canvas.drawRect(area, fromBelow)
    }

    private val from = android.graphics.Rect()

    private fun draw(canvas: Canvas, bitmap: Bitmap) {
        // Trimmed to 16:9, never stretched.
        val scale = minOf(bitmap.width / area.width(), bitmap.height / area.height())
        val w = (area.width() * scale).toInt(); val h = (area.height() * scale).toInt()
        from.set((bitmap.width - w) / 2, 0, (bitmap.width + w) / 2, h)
        canvas.drawBitmap(bitmap, from, area, picture)
    }
}
