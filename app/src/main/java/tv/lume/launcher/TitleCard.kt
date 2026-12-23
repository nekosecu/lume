package tv.lume.launcher

import android.content.Context
import android.text.TextUtils
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.drawable.GradientDrawable

/** What OK on a poster opens: the title in full, and the apps that can show it. */
class TitleCard(context: Context, private val words: Words, private val onClosed: () -> Unit) : FrameLayout(context) {
    /** The apps that can open the title, and everything else there is to do with it. */
    class Rows(val apps: List<Choice>, val more: List<Choice>)

    private val m = context.metrics()
    private val height = minOf(m.height * 0.86f, 470f)
    private val pad = 24f
    private val poster = PosterCard(context, dp((height - pad * 2 - 9) * 2 / 3), dp(height - pad * 2 - 9)).apply { isFocusable = false }
    private val name = text(24f, Look.TEXT, 2).apply { typeface = Look.medium }
    private val facts = text(14f, Look.muted, 1)
    private val story = text(14f, Look.muted, 3).apply { setLineSpacing(0f, 1.15f) }
    private val heading = text(13f, Look.faint, 3).apply { typeface = Look.medium }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; isFocusable = false; addView(list) }
    private val code = ImageView(context).apply {
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(-1) }
        visibility = View.GONE
    }
    private lateinit var ground: Ground
    private var from: View? = null
    private var choices: () -> Rows = { Rows(emptyList(), emptyList()) }
    private var focused = 0
    private var link: String? = null

    var title: Title? = null
        private set
    val isOpen get() = title != null

    init {
        visibility = View.GONE
        setBackgroundColor(if (Look.glass) 0x59000000 else 0xB3000000.toInt())
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(name)
            addView(facts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(story, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(heading, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
            addView(code, LinearLayout.LayoutParams(dp(150), dp(150)).apply { bottomMargin = dp(10) })
            // The rows' own padding hangs out to the left, so their text lines up with the rest.
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = -dp(12) })
        }
        val sheet = LinearLayout(context).apply {
            background = Ground(this, dp(if (Look.glass) 26 else 18).toFloat()).also { ground = it }
            clipChildren = false; clipToPadding = false
            setPadding(dp(pad) - poster.ring, dp(pad) - poster.ring + dp(4.5f), dp(pad), dp(pad) - poster.ring)
            addView(poster)
            addView(column, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(22) })
        }
        addView(sheet, LayoutParams(dp(minOf(m.width - m.marginX * 2, 800f)), dp(height), Gravity.CENTER))
    }

    private fun text(size: Float, color: Int, lines: Int) = TextView(context).apply {
        textSize = size; setTextColor(color); maxLines = lines; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }

    fun open(next: Title, rows: () -> Rows) {
        if (!isOpen) from = rootView.findFocus()
        choices = rows; focused = 0; link = null
        fill(next)
        visibility = View.VISIBLE
        animate().cancel()
        alpha = 0f
        ground.look { if (isOpen) animate().alpha(1f).setDuration(150).start() }
    }

    /** The same title with more known about it: other apps may now be able to open it. */
    fun fill(next: Title) { title = next; draw() }

    /** The other side of the card: a code for the phone. */
    fun showCode(address: String) { link = address; focused = 0; draw() }

    private fun draw() {
        val t = title ?: return
        poster.bind(t, false)
        name.text = t.name
        facts.text = listOfNotNull(t.ratingText?.let { "${t.ratedBy} $it" }, t.facts(words).ifBlank { null }).joinToString("   ·   ")
        story.text = t.description
        story.visibility = if (t.description == null || link != null) View.GONE else View.VISIBLE
        code.visibility = if (link == null) View.GONE else View.VISIBLE
        code.setImageBitmap(link?.let { drawCode(it, dp(130)) })
        val found = if (link == null) choices() else Rows(emptyList(), listOf(Choice(context.getString(R.string.back)) { back() }))
        heading.text = context.getString(if (link != null) R.string.scan_imdb else if (found.apps.isEmpty()) R.string.no_player else R.string.open_in)
        list.removeAllViews()
        (found.apps + found.more).forEachIndexed { i, choice ->
            list.addView(ChoiceRow(context, choice).also { row -> row.onChosen = { focused = i }; row.onOk = choice.action }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        }
        list.getChildAt(focused.coerceIn(0, (list.childCount - 1).coerceAtLeast(0)))?.requestFocus()
    }

    fun back() { if (link != null) { link = null; draw() } else close() }

    fun close() {
        if (!isOpen) return
        title = null; link = null
        val back = from
        from = null
        if (back == null || !back.isAttachedToWindow || !back.requestFocus()) onClosed()
        animate().alpha(0f).setDuration(120).withEndAction { if (!isOpen) { visibility = View.GONE; list.removeAllViews(); poster.release() } }.start()
    }

    override fun focusSearch(focused: View?, direction: Int): View? = FocusFinder.getInstance().findNextFocus(list, focused, direction) ?: focused
}
