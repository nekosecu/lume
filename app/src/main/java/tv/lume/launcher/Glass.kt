package tv.lume.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy

/**
 * What makes a shape look like glass rather than like a grey box: light caught along the upper left edge and, fainter,
 * along the lower right one, a second line inside it where the edge bends, and a slant of light over the face.
 */
class Gloss(density: Float) {
    private val face = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val slant = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * density }
    private val bend = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * density }
    private val at = RectF()

    fun draw(canvas: Canvas, box: RectF, radius: Float) {
        if (at != box) fit(box)
        canvas.drawRoundRect(box, radius, radius, face)
        canvas.drawRoundRect(box, radius, radius, slant)
        rim(canvas, box, radius)
    }

    /** Only the edge, for a picture lying under glass. */
    fun rim(canvas: Canvas, box: RectF, radius: Float) {
        if (at != box) fit(box)
        line(canvas, box, radius, edge.strokeWidth + bend.strokeWidth / 2, bend)
        line(canvas, box, radius, edge.strokeWidth / 2, edge)
    }

    private fun line(canvas: Canvas, b: RectF, radius: Float, inside: Float, paint: Paint) {
        val r = (radius - inside).coerceAtLeast(0f)
        canvas.drawRoundRect(b.left + inside, b.top + inside, b.right - inside, b.bottom - inside, r, r, paint)
    }

    private fun fit(b: RectF) {
        at.set(b)
        // At 45 degrees whatever the shape, so that a long bar and a square tile are lit by the same lamp.
        val d = (b.width() + b.height()) / 2
        fun across(colours: IntArray, stops: FloatArray) = LinearGradient(b.left, b.top, b.left + d, b.top + d, colours, stops, Shader.TileMode.CLAMP)
        fun white(alpha: Int) = alpha shl 24 or 0xFFFFFF
        face.shader = LinearGradient(0f, b.top, 0f, b.bottom, white(0x26), white(0x0E), Shader.TileMode.CLAMP)
        slant.shader = across(intArrayOf(white(0x1C), white(0x08), white(0)), floatArrayOf(0f, 0.32f, 0.36f))
        edge.shader = across(intArrayOf(white(0xC4), white(0x40), white(0x16), white(0x6E)), floatArrayOf(0f, 0.35f, 0.70f, 1f))
        bend.shader = across(intArrayOf(white(0x26), white(0), white(0), white(0x18)), floatArrayOf(0f, 0.40f, 0.65f, 1f))
    }

    /** The most white that ever lies over the background: text is chosen to be readable on that. */
    companion object { const val PEAK = 0x3FFFFFFF }
}

/** Glass as the background of a view. */
class Plate(density: Float, private val radius: Float, private val outline: Int = 0) : Drawable() {
    private val gloss = Gloss(density)
    private val box = RectF()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * density; color = outline }
    override fun onBoundsChange(r: Rect) = box.set(r)
    override fun draw(canvas: Canvas) {
        gloss.draw(canvas, box, radius)
        val i = line.strokeWidth / 2
        if (outline != 0) canvas.drawRoundRect(box.left + i, box.top + i, box.right - i, box.bottom - i, radius - i, radius - i, line)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Unused by the system") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * What is on screen, as seen through thick frosted glass. Taken once, when a panel opens: the graphics chip hands over a
 * small copy of the screen, and blurring that takes a few milliseconds. Nothing is worked out while the panel is open.
 */
object Frost {
    private const val WIDE = 128

    fun take(activity: Activity, done: (Bitmap?) -> Unit) {
        val view = activity.window.decorView
        if (view.width == 0 || view.height == 0) return done(null)
        val copy = Bitmap.createBitmap(WIDE * 4, WIDE * 4 * view.height / view.width, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(activity.window, copy, { result -> done(if (result == PixelCopy.SUCCESS) soften(copy) else null) }, Handler(Looper.getMainLooper()))
        }.onFailure { done(null) }
    }

    private fun soften(copy: Bitmap): Bitmap {
        val half = Bitmap.createScaledBitmap(copy, WIDE * 2, copy.height / 2, true)
        val small = Bitmap.createScaledBitmap(half, WIDE, copy.height / 4, true)
        val w = small.width; val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        blur(px, w, h, 5)
        dim(px, Look.ceiling)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Three plain averages in a row are as good as a bell curve. */
    fun blur(px: IntArray, w: Int, h: Int, r: Int) {
        val line = IntArray(maxOf(w, h))
        fun pass(start: Int, step: Int, n: Int) {
            for (i in 0 until n) line[i] = px[start + i * step]
            var red = 0; var green = 0; var blue = 0
            fun add(i: Int, sign: Int) { val c = line[i.coerceIn(0, n - 1)]; red += sign * (c shr 16 and 255); green += sign * (c shr 8 and 255); blue += sign * (c and 255) }
            for (i in -r..r) add(i, 1)
            val all = 2 * r + 1
            for (i in 0 until n) {
                px[start + i * step] = Color.rgb(red / all, green / all, blue / all)
                add(i - r, -1); add(i + r + 1, 1)
            }
        }
        repeat(3) { for (y in 0 until h) pass(y * w, 1, w); for (x in 0 until w) pass(x, w, h) }
    }

    /** Livelier, as colours behind glass are, but nowhere brighter than text can stand. */
    fun dim(px: IntArray, ceiling: Double) {
        for (i in px.indices) {
            val c = px[i]; val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            val grey = (r * 3 + g * 6 + b) / 10
            fun rich(v: Int) = (grey + (v - grey) * 1.4f).toInt().coerceIn(0, 255)
            var next = (0xFF shl 24) or (rich(r) shl 16) or (rich(g) shl 8) or rich(b)
            // Point by point, so that one bright poster doesn't darken all the rest.
            val bright = Tone.luminance(next)
            if (bright > ceiling) next = Tone.mix(Tone.BLACK, next, Math.pow(ceiling / bright, 0.5).toFloat())
            px[i] = next
        }
    }
}
