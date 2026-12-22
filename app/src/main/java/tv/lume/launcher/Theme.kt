package tv.lume.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.File
import kotlin.math.pow

/** Colour arithmetic with no Android in it, so that every theme can be checked by a test. */
object Tone {
    private fun part(c: Int, shift: Int) = c ushr shift and 0xFF

    /** [a] with [t] of [b] stirred in; opaque. */
    fun mix(a: Int, b: Int, t: Float): Int {
        fun one(shift: Int) = (part(a, shift) + (part(b, shift) - part(a, shift)) * t).toInt().coerceIn(0, 255) shl shift
        return (0xFF shl 24) or one(16) or one(8) or one(0)
    }

    /** What is seen when a translucent [top] lies on [under]. */
    fun over(top: Int, under: Int) = mix(under, top, part(top, 24) / 255f)

    fun luminance(c: Int): Double {
        fun linear(shift: Int) = (part(c, shift) / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** [back] moved towards white, by at least [from], until it can be read on [back]. */
    fun readable(back: Int, from: Float): Int {
        var t = from
        while (t < 1f && contrast(mix(back, WHITE, t), back) < READABLE) t += 0.02f
        return mix(back, WHITE, t.coerceAtMost(1f))
    }

    /** [c] made lighter until it stands out from [back]. */
    fun lift(c: Int, back: Int): Int {
        var t = 0f
        while (t < 1f && contrast(mix(c, WHITE, t), back) < READABLE + 1) t += 0.05f
        return mix(c, WHITE, t.coerceAtMost(1f))
    }

    /** How much black it takes for [brightest] to sit well under white text. */
    fun veil(brightest: Int): Float {
        var t = 0.25f
        while (t < 0.95f && luminance(mix(brightest, BLACK, t)) > 0.09) t += 0.02f
        return t
    }

    const val WHITE = -1
    const val BLACK = 0xFF shl 24
    const val READABLE = 4.5
}

enum class Style(val label: Int, val detail: Int) {
    FLAT(R.string.style_flat, R.string.style_flat_detail),
    GLASS(R.string.style_glass, R.string.style_glass_detail),
    ADAPTIVE(R.string.style_adaptive, R.string.style_adaptive_detail),
}

/** The colours of everything on screen. Text is always light: backgrounds are kept dark enough for it. */
data class Palette(
    val background: Int, val card: Int, val panel: Int, val muted: Int, val faint: Int,
    /** The fill of whatever has the focus, and the text on it. */
    val focus: Int, val onFocus: Int,
    val selected: Int, val accent: Int, val edge: Int,
) {
    companion object {
        /** [low] and [high] are the darkest and brightest parts of the background, [vivid] its liveliest colour. */
        fun of(style: Style, low: Int, high: Int, vivid: Int): Palette {
            val card = when (style) { Style.FLAT -> Tone.mix(low, Tone.WHITE, 0.08f); Style.GLASS -> 0x24FFFFFF; Style.ADAPTIVE -> Tone.mix(low, vivid, 0.20f) }
            val panel = when (style) { Style.FLAT -> Tone.mix(low, Tone.WHITE, 0.045f); Style.GLASS -> 0x1CFFFFFF; Style.ADAPTIVE -> Tone.mix(low, vivid, 0.12f) }
            // Whatever text may land on; the brightest of them decides.
            val worst = listOf(high, Tone.over(card, high), Tone.over(panel, high)).maxBy(Tone::luminance)
            return Palette(
                background = low, card = card, panel = panel,
                muted = Tone.readable(worst, 0.70f), faint = Tone.readable(worst, 0.50f),
                focus = if (style == Style.ADAPTIVE) Tone.lift(Tone.mix(vivid, Tone.WHITE, 0.35f), worst) else Tone.WHITE,
                onFocus = 0xFF0B0D12.toInt(),
                selected = if (style == Style.ADAPTIVE) (vivid and 0xFFFFFF) or (0x59 shl 24) else 0x2EFFFFFF,
                accent = Tone.lift(vivid, worst), edge = if (style == Style.GLASS) 0x30FFFFFF else 0,
            )
        }
    }
}

/** The palette in use, set before a screen is built and never changed under it. */
object Look {
    const val TEXT = Color.WHITE
    const val GOLD = 0xFFF5C518.toInt()
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    var style = Style.FLAT
        private set
    private var now = Palette.of(Style.FLAT, 0xFF0B0D12.toInt(), 0xFF141A26.toInt(), 0xFFFF9A3D.toInt())

    val background get() = now.background
    val card get() = now.card
    val panel get() = now.panel
    val muted get() = now.muted
    val faint get() = now.faint
    val focus get() = now.focus
    val onFocus get() = now.onFocus
    val selected get() = now.selected
    val accent get() = now.accent
    val edge get() = now.edge

    fun use(prefs: Prefs, wall: Wall) { style = prefs.style; now = Palette.of(style, wall.low, wall.high, wall.vivid) }
}

/** What lies behind everything, and the colours the rest takes from it. */
class Wall(val low: Int, val high: Int, val vivid: Int, val second: Int, val picture: () -> Drawable)

/** The ready-made backgrounds: a base with a glow in two corners, or one plain colour when both glows equal it. */
enum class Preset(val label: Int, val base: Int, val top: Int, val bottom: Int, val vivid: Int, val second: Int) {
    INK(R.string.wall_ink, 0x0B0D12, 0x161C29, 0x0E1118, 0xFF9A3D, 0x6A4BE0),
    DUSK(R.string.wall_dusk, 0x0E0B17, 0x3B2052, 0x4A2219, 0xC98BFF, 0xFF8A5C),
    OCEAN(R.string.wall_ocean, 0x071018, 0x0E3C52, 0x122C56, 0x4CC3F0, 0x6F8CFF),
    AURORA(R.string.wall_aurora, 0x070D14, 0x0F4C47, 0x35216B, 0x4FE3C1, 0x9A78FF),
    FOREST(R.string.wall_forest, 0x08110D, 0x15432F, 0x2C3B17, 0x6FD694, 0xC9D65A),
    EMBER(R.string.wall_ember, 0x130B09, 0x5A2513, 0x3D1331, 0xFF8E5A, 0xFF5C8D),
    ROSE(R.string.wall_rose, 0x120A10, 0x5A1F3D, 0x2D2056, 0xFF86B0, 0xA58BFF),
    BLACK(R.string.wall_black, 0x000000, 0x000000, 0x000000, 0xFF9A3D, 0x6A4BE0),
    GRAPHITE(R.string.wall_graphite, 0x15171B, 0x15171B, 0x15171B, 0xB8C2D6, 0x7F8CA8),
    NAVY(R.string.wall_navy, 0x0B1A33, 0x0B1A33, 0x0B1A33, 0x7FA8FF, 0x4CC3F0),
    PLUM(R.string.wall_plum, 0x24102B, 0x24102B, 0x24102B, 0xE08BFF, 0xFF86B0),
    MOSS(R.string.wall_moss, 0x10231B, 0x10231B, 0x10231B, 0x7FD6A0, 0xC9D65A);

    val low get() = solid(base)
    val high get() = listOf(base, top, bottom).map(::solid).maxBy(Tone::luminance)
    val wall get() = Wall(low, high, solid(vivid), solid(second)) { Glow(this) }

    private fun solid(rgb: Int) = rgb or (0xFF shl 24)

    private class Glow(private val p: Preset) : Drawable() {
        private val plain = p.top == p.base && p.bottom == p.base
        private val a = Paint(Paint.DITHER_FLAG)
        private val b = Paint(Paint.DITHER_FLAG)

        override fun onBoundsChange(r: Rect) {
            if (r.isEmpty) return
            fun light(x: Float, y: Float, size: Float, c: Int) = RadialGradient(r.left + r.width() * x, r.top + r.height() * y, r.width() * size, p.solid(c), c, Shader.TileMode.CLAMP)
            a.shader = light(0.88f, -0.05f, 0.75f, p.top)
            b.shader = light(0.08f, 1.08f, 0.62f, p.bottom)
        }

        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.clipRect(bounds)
            canvas.drawColor(p.solid(p.base))
            if (!plain) { canvas.drawRect(bounds, a); canvas.drawRect(bounds, b) }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("Unused by the system") override fun getOpacity() = PixelFormat.OPAQUE
    }
}

object Walls {
    const val PHOTO = "PHOTO"

    /** The user's own picture: already cropped, dimmed and saved here, so the original may go. */
    fun photoFile(context: Context) = File(context.filesDir, "background.jpg")

    private var photo: Pair<Long, Bitmap>? = null

    fun current(context: Context): Wall {
        val prefs = Prefs(context)
        val colours = prefs.photo
        val file = photoFile(context)
        if (prefs.background != PHOTO || colours == null || !file.exists()) { photo = null; return preset(prefs.background).wall }
        val stamp = file.lastModified()
        val bitmap = photo?.takeIf { it.first == stamp }?.second
            ?: BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })?.also { photo = stamp to it }
            ?: return Preset.INK.wall
        return Wall(colours[0], colours[1], colours[2], colours[3]) { BitmapDrawable(context.resources, bitmap) }
    }

    fun preset(name: String) = Preset.entries.firstOrNull { it.name == name } ?: Preset.INK

    /** The background as seen through frosted glass. Tiny, worked out once, and smooth when enlarged. */
    fun frost(context: Context): Bitmap {
        val prefs = Prefs(context)
        val saved = if (prefs.background == PHOTO) BitmapFactory.decodeFile(photoFile(context).path, BitmapFactory.Options().apply { inSampleSize = 8 }) else null
        if (saved == null) return Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).also { small ->
            preset(prefs.background).wall.picture().run { setBounds(0, 0, 64, 36); draw(Canvas(small)) }
        }
        var out = Bitmap.createScaledBitmap(saved, 64, 36, true)
        for (w in listOf(24, 12, 24, 64)) out = Bitmap.createScaledBitmap(out, w, w * 9 / 16, true)
        return out
    }
}

/** The liveliest colours of a picture, bright enough to be seen on black. */
object Colours {
    fun of(art: Bitmap): IntArray {
        val plain = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val small = Bitmap.createScaledBitmap(plain, 20, 20, true)
        fun life(c: FloatArray) = c[1] * c[1] * c[2]
        val seen = List(400) { i -> FloatArray(3).also { Color.colorToHSV(small.getPixel(i % 20, i / 20), it) } }.filter { life(it) > 0.06f }.sortedByDescending(::life)
        // A grey picture gets moonlight: silver, blue and violet, far enough apart to tell the threads by; one with a single colour gets that colour's neighbours.
        if (seen.isEmpty()) return intArrayOf(0xFF6E9BF5.toInt(), 0xFFEDE6DA.toInt(), 0xFFB08CF0.toInt())
        val picked = ArrayList<FloatArray>()
        for (c in seen) if (picked.size < 3 && picked.all { apart(it[0], c[0]) > 35f }) picked += c
        for (turn in listOf(40f, 320f)) if (picked.size < 3) picked += floatArrayOf((picked[0][0] + turn) % 360f, picked[0][1], picked[0][2])
        return IntArray(3) { i -> Color.HSVToColor(floatArrayOf(picked[i][0], picked[i][1].coerceIn(0.40f, 0.80f), 1f)) }
    }

    private fun apart(a: Float, b: Float) = kotlin.math.abs(a - b).let { minOf(it, 360f - it) }
}
