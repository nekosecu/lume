package tv.lume.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateFormat
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date

/** The only question Lume asks: films and apps, or apps alone. Each answer is a small drawing of itself. */
class Welcome(context: Context, onPick: (HomeView) -> Unit) : LinearLayout(context) {
    private val cards = LinearLayout(context).apply { clipChildren = false; clipToPadding = false }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        clipChildren = false
        val m = context.metrics()
        val w = dp(minOf((m.width - m.marginX * 2 - 28) / 2, 360f))
        addView(text(R.string.welcome, 28f, Look.TEXT))
        addView(text(R.string.welcome_note, 15f, Look.muted), LayoutParams(-2, -2).apply { topMargin = dp(8); bottomMargin = dp(26) })
        HomeView.entries.forEach { view ->
            cards.addView(Sketch(context, view, w, w * 9 / 16).apply { setOnClickListener { onPick(view) } }, LayoutParams(-2, -2).apply { marginStart = dp(9); marginEnd = dp(9) })
        }
        addView(cards, LayoutParams(-2, -2))
        // Nothing behind it may be reached or seen while it asks.
        isClickable = true
    }

    private fun text(id: Int, size: Float, color: Int) = TextView(context).apply { setText(id); textSize = size; setTextColor(color); typeface = Look.medium; gravity = Gravity.CENTER }

    fun ask() = cards.getChildAt(0).requestFocus()

    override fun focusSearch(focused: View?, direction: Int): View? = FocusFinder.getInstance().findNextFocus(cards, focused, direction) ?: focused

    private class Sketch(context: Context, private val view: HomeView, private val w: Int, private val h: Int) : Card(context, w, h, context.dp(74)) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val name = context.getString(if (view == HomeView.CINEMA) R.string.view_cinema else R.string.view_apps)
        private val about = context.getString(if (view == HomeView.CINEMA) R.string.view_cinema_detail else R.string.view_apps_detail)
        private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.TEXT; textSize = dp(18).toFloat(); typeface = Look.medium }
        private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.muted; textSize = dp(13).toFloat() }
        private val lines = StaticLayout.Builder.obtain(about, 0, about.length, small, w - dp(8)).build()

        init { tile(Look.card); contentDescription = "$name. $about" }

        override fun drawOver(canvas: Canvas) {
            val u = w / 100f
            fun block(x: Float, y: Float, bw: Float, bh: Float, color: Int, r: Float = 1.4f) {
                ink.color = color
                canvas.drawRoundRect(box.left + x * u, box.top + y * u, box.left + (x + bw) * u, box.top + (y + bh) * u, r * u, r * u, ink)
            }
            val tones = listOf(Look.accent, 0xFF7C8CF8.toInt(), 0xFF4FC3A1.toInt(), 0xFFE76F8A.toInt(), 0xFF59A7E8.toInt(), 0xFFC9A24B.toInt())
            if (view == HomeView.CINEMA) {
                block(46f, 0f, 54f, 27f, Tone.mix(Look.background, tones[1], 0.45f), 2f)
                block(6f, 9f, 30f, 4f, Look.TEXT); block(6f, 15.5f, 24f, 2f, Look.muted, 1f); block(6f, 19.5f, 27f, 2f, Look.faint, 1f)
                for (i in 0..5) block(6f + i * 15.2f, 30f, 12.6f, 19f, Tone.mix(Look.background, tones[(i + 3) % 6], 0.75f))
            } else {
                block(6f, 8f, 5f, 9f, Look.TEXT); block(12.5f, 8f, 5f, 9f, Look.TEXT); block(21f, 8f, 5f, 9f, Look.TEXT); block(27.5f, 8f, 5f, 9f, Look.TEXT)
                for (row in 0..1) for (i in 0..4) block(6f + i * 18.2f, 24f + row * 13.5f, 15.4f, 9.5f, Tone.mix(Look.background, tones[(i + row * 2) % 6], 0.75f))
            }
            canvas.drawText(name, box.left + dp(4), box.bottom + dp(27), title)
            canvas.save(); canvas.translate(box.left + dp(4), box.bottom + dp(35)); lines.draw(canvas); canvas.restore()
        }
    }
}

/** The large clock at the top of Home when it shows apps alone. */
class HomeClock(context: Context) : LinearLayout(context) {
    private val date = TextView(context).apply { setTextColor(Look.muted); textSize = 16f; typeface = Look.medium; includeFontPadding = false }

    init {
        orientation = VERTICAL
        addView(TextClock(context).apply {
            format12Hour = "h:mm"; format24Hour = "HH:mm"
            setTextColor(Look.TEXT); textSize = 58f; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            fontFeatureSettings = "tnum"; includeFontPadding = false
        }, LayoutParams(-2, -2))
        addView(date, LayoutParams(-2, -2).apply { topMargin = dp(8) })
        tell()
    }

    /** Android's own clock view would write the date in the TV's language, not in Lume's. */
    fun tell() {
        val locale = context.locale()
        date.text = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale).format(Date()).replaceFirstChar { it.titlecase(locale) }
    }
}
