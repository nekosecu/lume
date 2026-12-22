package tv.lume.launcher

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.view.View
import android.view.WindowManager
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sizes that fit any screen.
 *
 * TV boxes, sticks and projectors disagree about density (320 at 1080p, 640 at 4K, 213 at 720p, anything
 * at all after a firmware update), so fixed dp sizes don't add up to the same screen everywhere. The
 * density used here is worked out from the real pixels instead: a 16:9 screen is always 960 x 540 dp,
 * and any other shape is at least that in both directions. [Metrics] then shares out whatever there is.
 */
object Scale {
    private const val WIDTH = 960f
    private const val HEIGHT = 540f

    fun densityDpi(widthPx: Int, heightPx: Int, size: Float): Int =
        (min(widthPx / WIDTH, heightPx / HEIGHT) * 160 * size).roundToInt().coerceAtLeast(80)

    /**
     * The TV's own text size enlarges everything together. Enlarging only the text, as Android does by
     * default, is what pushes words out of cards and rows out of line.
     */
    fun factor(choice: Prefs.Size, systemFontScale: Float): Float =
        choice.factor ?: systemFontScale.takeIf { it > 0f }?.coerceIn(0.85f, 1.3f) ?: 1f

    /** Call from attachBaseContext, before anything reads the resources. */
    fun apply(activity: Activity, base: Context) = activity.applyOverrideConfiguration(configuration(base))

    /** The same sizes and language for what isn't an activity: the screensaver. */
    fun context(base: Context): Context = base.createConfigurationContext(configuration(base))

    private fun configuration(base: Context): Configuration {
        val real = Point()
        @Suppress("DEPRECATION")
        (base.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(real)
        val prefs = Prefs(base)
        val factor = factor(prefs.interfaceSize, base.resources.configuration.fontScale)
        return Configuration().apply {
            densityDpi = densityDpi(maxOf(real.x, real.y), minOf(real.x, real.y), factor)
            fontScale = 1f
            if (prefs.language.isNotEmpty()) setLocale(java.util.Locale(prefs.language))
        }
    }
}

/** Every size on the screen, in dp, shared out from the canvas that [Scale] arrived at. */
class Metrics(val width: Float, val height: Float) {
    val marginX = width * 0.05f
    val barTop = height * 0.037f
    val barHeight = 40f
    val contentTop = barTop + barHeight + 8f

    val gap = 14f
    val focusPad = 9f
    val rowTitle = 28f
    val labelHeight = 24f

    val posterHeight = ((height - contentTop) * 0.385f).coerceIn(120f, 230f)
    val posterWidth = posterHeight * 2 / 3
    val posterRow = rowTitle + posterHeight + focusPad * 2

    /** As many tiles of about 130 dp as fit, stretched to fill the line exactly. */
    val columns = (((width - marginX * 2 + gap) / (130f + gap)).roundToInt()).coerceAtLeast(3)
    val tileWidth = (width - marginX * 2 + gap) / columns - gap
    val tileHeight = tileWidth * 9 / 16
    val tileRow = tileHeight + labelHeight + focusPad * 2

    /** How much of the next row shows under the focused one, as a hint that there is more. */
    private val peek = 30f

    /** Rows start here; above it is the picture and the details of the focused title. */
    val rowsTop = height - posterRow - peek
    val heroHeight = rowsTop - contentTop

    /** Without films the top of Home holds a large clock, and the apps start right under it. */
    val appsTop = contentTop + CLOCK
    val heroWidth = min(width * 0.56f, 640f)
    val descriptionLines = when {
        heroHeight >= 190f -> 4
        heroHeight >= 150f -> 3
        else -> 2
    }

    companion object { const val CLOCK = 104f }
}

fun Context.locale(): java.util.Locale = resources.configuration.locales[0]

/** The interface has these two languages; anything else falls back to English. */
fun Context.language(): String = if (locale().language == "ru") "ru" else "en"

fun Context.metrics(): Metrics = resources.displayMetrics.let { Metrics(it.widthPixels / it.density, it.heightPixels / it.density) }

fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()
fun Context.dp(value: Int): Int = dp(value.toFloat())
fun View.dp(value: Float): Int = context.dp(value)
fun View.dp(value: Int): Int = context.dp(value.toFloat())
