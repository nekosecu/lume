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
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.Drawable
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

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
    val selected: Int, val accent: Int,
    /** How bright the background gets anywhere. */
    val ceiling: Double,
) {
    companion object {
        /** [low] and [high] are the darkest and brightest parts of the background, [vivid] its liveliest colour. */
        fun of(style: Style, low: Int, high: Int, vivid: Int): Palette {
            val card = when (style) { Style.FLAT -> Tone.mix(low, Tone.WHITE, 0.08f); Style.GLASS -> Gloss.PEAK; Style.ADAPTIVE -> Tone.mix(low, vivid, 0.20f) }
            val panel = when (style) { Style.FLAT -> Tone.mix(low, Tone.WHITE, 0.045f); Style.GLASS -> Gloss.PEAK; Style.ADAPTIVE -> Tone.mix(low, vivid, 0.12f) }
            // Whatever text may land on; the brightest of them decides.
            val worst = listOf(high, Tone.over(card, high), Tone.over(panel, high)).maxBy(Tone::luminance)
            return Palette(
                background = low, card = card, panel = panel,
                muted = Tone.readable(worst, 0.70f), faint = Tone.readable(worst, 0.50f),
                focus = if (style == Style.ADAPTIVE) Tone.lift(Tone.mix(vivid, Tone.WHITE, 0.35f), worst) else Tone.WHITE,
                onFocus = 0xFF0B0D12.toInt(),
                selected = if (style == Style.ADAPTIVE) (vivid and 0xFFFFFF) or (0x59 shl 24) else 0x2EFFFFFF,
                accent = Tone.lift(vivid, worst), ceiling = Tone.luminance(high),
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
    val ceiling get() = now.ceiling
    val glass get() = style == Style.GLASS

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
    private val plain get() = top == base && bottom == base
    fun high(style: Style) = if (style == Style.GLASS) lamps().maxBy(Tone::luminance) else listOf(base, top, bottom).map(::solid).maxBy(Tone::luminance)
    fun wall(style: Style) = Wall(low, high(style), solid(vivid), solid(second)) { Glow(this, style == Style.GLASS) }

    /** Through glass there has to be something to see: the background's own colours, as bright as text on glass allows. */
    private fun lamps() = listOf(vivid, second, top).map { c ->
        var t = if (plain) 0.30f else 0.62f
        while (t > 0.05f && Tone.contrast(Tone.WHITE, Tone.over(Gloss.PEAK, Tone.mix(low, solid(c), t))) < 4.8) t -= 0.02f
        Tone.mix(low, solid(c), t)
    }

    private fun solid(rgb: Int) = rgb or (0xFF shl 24)

    private class Glow(private val p: Preset, private val glass: Boolean) : Drawable() {
        private val lights = ArrayList<Paint>()

        override fun onBoundsChange(r: Rect) {
            if (r.isEmpty) return
            lights.clear()
            fun light(x: Float, y: Float, size: Float, c: Int) { lights += Paint(Paint.DITHER_FLAG).apply { shader = RadialGradient(r.left + r.width() * x, r.top + r.height() * y, r.width() * size, p.solid(c), c and 0xFFFFFF, Shader.TileMode.CLAMP) } }
            if (glass) {
                val (one, two, three) = p.lamps()
                light(0.52f, 1.02f, 0.42f, three); light(0.90f, 0.10f, 0.50f, two); light(0.06f, 0.86f, 0.46f, one)
            } else if (!p.plain) { light(0.88f, -0.05f, 0.75f, p.top); light(0.08f, 1.08f, 0.62f, p.bottom) }
        }

        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.clipRect(bounds)
            canvas.drawColor(p.solid(p.base))
            for (l in lights) canvas.drawRect(bounds, l)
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
        if (prefs.background != PHOTO || colours == null || !file.exists()) { photo = null; return preset(prefs.background).wall(prefs.style) }
        val stamp = file.lastModified()
        val bitmap = photo?.takeIf { it.first == stamp }?.second
            ?: BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })?.also { photo = stamp to it }
            ?: return Preset.INK.wall(prefs.style)
        // Glass lightens whatever is under it, so under glass the photo is darker.
        if (prefs.style == Style.GLASS) return Wall(colours[0], Tone.mix(colours[1], Tone.BLACK, 0.30f), colours[2], colours[3]) {
            LayerDrawable(arrayOf(BitmapDrawable(context.resources, bitmap), ColorDrawable(0x4D shl 24)))
        }
        return Wall(colours[0], colours[1], colours[2], colours[3]) { BitmapDrawable(context.resources, bitmap) }
    }

    fun preset(name: String) = Preset.entries.firstOrNull { it.name == name } ?: Preset.INK
}

/**
 * Three colours a picture is remembered by. They are looked for the way an eye does it, in Oklab: what covers much of the
 * picture counts, what is purer counts more, and the second and third have to be other colours, not shades of the first.
 */
object Colours {
    private const val SIDE = 48
    private const val HUES = 72
    /** Moonlight for a grey picture: silver, blue and violet, far enough apart to tell the threads by. */
    private val MOON = intArrayOf(0xFF6E9BF5.toInt(), 0xFFEDE6DA.toInt(), 0xFFB08CF0.toInt())

    fun of(art: Bitmap): IntArray {
        val plain = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val small = Bitmap.createScaledBitmap(plain, SIDE, SIDE, true)
        return pick(IntArray(SIDE * SIDE).also { small.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) })
    }

    /** The first is the picture's own colour; the others follow by how much they stand out. */
    fun pick(pixels: IntArray): IntArray {
        val hues = FloatArray(HUES); val seen = ArrayList<FloatArray>(pixels.size); var pale = 0
        for (c in pixels) {
            val lab = lab(c); val pure = hypot(lab[1], lab[2])
            if (lab[0] > 0.80f && pure < 0.035f) pale++
            // Black, white and grey have no hue worth speaking of.
            if (lab[0] < 0.18f || pure < 0.030f) continue
            val hue = Math.toDegrees(atan2(lab[2], lab[1]).toDouble()).toFloat().mod(360f)
            // Skin, wood and sepia are everywhere and dull; the square lets a small bright thing be seen beside them.
            val weight = pure * pure * ((lab[0] - 0.12f) / 0.40f).coerceIn(0.1f, 1f)
            hues[(hue / 360f * HUES).toInt().coerceAtMost(HUES - 1)] += weight
            seen += floatArrayOf(lab[0], lab[1], lab[2], hue, weight)
        }
        if (seen.size < pixels.size / 200) return MOON.copyOf()

        // Neighbouring hues are one colour to the eye.
        val smooth = FloatArray(HUES) { i -> (-4..4).sumOf { d -> (hues[(i + d).mod(HUES)] * exp(-d * d / 6f)).toDouble() }.toFloat() }
        val most = smooth.max(); val found = ArrayList<Float>()
        while (found.size < 3) {
            // The shoulder of a colour already found is passed over, or it would hide another one farther off.
            // A quite different colour catches the eye even when there is little of it.
            val best = smooth.indices.filter { i -> found.none { apart(it, at(i)) < 34f } && smooth[i] >= most * if (found.all { apart(it, at(i)) > 60f }) 0.012f else 0.035f }.maxByOrNull { i -> room(at(i), found) * smooth[i].pow(0.6f) } ?: break
            found += at(best)
        }

        // A cover of one mood: rather its own shades, red and orange, than a colour that isn't there.
        while (found.size < 3) {
            val near = smooth.indices.filter { i -> found.all { apart(it, at(i)) >= 20f } && (-1..1).sumOf { hues[(i + it).mod(HUES)].toDouble() } > hues.max() * 0.15f }.maxByOrNull { smooth[it] } ?: break
            found += at(near)
        }

        val out = ArrayList<FloatArray>()
        for (hue in found) {
            // The colour itself, not the middle of everything near it: the purest have the most to say.
            var l = 0f; var a = 0f; var b = 0f; var sum = 0f
            for (c in seen) { val off = apart(c[3], hue); if (off < 20f) { val w = c[4] * (1 - off / 20f); l += c[0] * w; a += c[1] * w; b += c[2] * w; sum += w } }
            out += floatArrayOf(l / sum, hypot(a, b) / sum, Math.toDegrees(atan2(b, a).toDouble()).toFloat().mod(360f))
        }
        // One colour and white is a pair already; otherwise what is missing is borrowed from the hues next door.
        val first = out[0]
        if (out.size < 3 && pale > pixels.size / 8) out += floatArrayOf(0.93f, -1f, first[2])
        for (turn in listOf(26f, -26f)) if (out.size < 3 && out.all { it[1] < 0 || apart(it[2], (first[2] + turn).mod(360f)) > 18f }) out += floatArrayOf(first[0], first[1] * 0.9f, (first[2] + turn).mod(360f))
        while (out.size < 3) out += floatArrayOf(0.90f, -1f, first[2])
        return IntArray(3) { lit(out[it]) }
    }

    /** As a light on black: never dark, never washed out, but a pastel stays softer than a neon. */
    private fun lit(c: FloatArray): Int {
        if (c[1] < 0) return rgb(c[0], 0.030f, c[2])
        // Yellow is only yellow when it is bright, and blue only blue when it isn't.
        val sun = cos(Math.toRadians((c[2] - 105f).toDouble())).toFloat()
        val l = (0.62f + 0.35f * (c[0] - 0.30f)).coerceIn(0.62f, 0.80f) + 0.07f * sun
        // In the dark the same paint measures less pure than it looks, so half of the measure is taken against the light there is.
        val want = (0.62f * c[1] + 0.62f * c[1] / c[0] * l + 0.02f).coerceIn(0.095f, 0.25f)
        fun most(at: Float): Float { var p = want; while (p > 0.02f && !fits(at, p, c[2])) p -= 0.004f; return p }
        // A little darker or lighter, where only there the colour can be itself: red would turn to salmon otherwise.
        val at = floatArrayOf(0f, -0.03f, -0.06f, -0.09f, 0.03f, 0.06f).maxBy { most(l + it) - 0.45f * abs(it) } + l
        return rgb(at, most(at), c[2])
    }

    private fun at(i: Int) = (i + 0.5f) * 360f / HUES
    private fun apart(a: Float, b: Float) = abs(a - b).let { minOf(it, 360f - it) }
    private fun room(hue: Float, taken: List<Float>) = taken.fold(1f) { r, t -> (apart(hue, t) / 75f).coerceAtMost(1f).let { r * it * it } }

    // ---- Oklab, by Björn Ottosson ----

    private fun lab(c: Int): FloatArray {
        val r = LINEAR[c shr 16 and 0xFF]; val g = LINEAR[c shr 8 and 0xFF]; val b = LINEAR[c and 0xFF]
        val x = cbrt(0.41222147f * r + 0.53633254f * g + 0.05144599f * b); val y = cbrt(0.2119035f * r + 0.6806995f * g + 0.10739696f * b); val z = cbrt(0.08830246f * r + 0.28171884f * g + 0.6299787f * b)
        return floatArrayOf(0.21045426f * x + 0.7936178f * y - 0.004072047f * z, 1.9779985f * x - 2.4285922f * y + 0.4505937f * z, 0.025904037f * x + 0.78277177f * y - 0.80867577f * z)
    }

    private fun linear(l: Float, pure: Float, hue: Float): FloatArray {
        val a = pure * cos(Math.toRadians(hue.toDouble())).toFloat(); val b = pure * sin(Math.toRadians(hue.toDouble())).toFloat()
        val x = (l + 0.39633778f * a + 0.21580376f * b).pow(3); val y = (l - 0.105561346f * a - 0.06385417f * b).pow(3); val z = (l - 0.08948418f * a - 1.2914855f * b).pow(3)
        return floatArrayOf(4.0767417f * x - 3.3077116f * y + 0.23096994f * z, -1.268438f * x + 2.6097574f * y - 0.34131938f * z, -0.0041960863f * x - 0.7034186f * y + 1.7076147f * z)
    }

    private fun fits(l: Float, pure: Float, hue: Float) = linear(l, pure, hue).all { it in -0.002f..1.002f }

    private fun rgb(l: Float, pure: Float, hue: Float) = linear(l, pure, hue).fold(0xFF) { all, v ->
        val c = v.coerceIn(0f, 1f)
        (all shl 8) or ((if (c <= 0.0031308f) 12.92f * c else 1.055f * c.pow(1 / 2.4f) - 0.055f) * 255 + 0.5f).toInt().coerceIn(0, 255)
    }

    private val LINEAR = FloatArray(256) { i -> (i / 255f).let { if (it <= 0.04045f) it / 12.92f else ((it + 0.055f) / 1.055f).pow(2.4f) } }
}
