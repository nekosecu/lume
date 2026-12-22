package tv.lume.launcher

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * What the focused card is: name, rating, year, length, genres and a few lines of the story, resting on
 * the top edge of the rows. Its box never changes size, so a long name or a missing story moves nothing.
 */
class Details(context: Context, private val words: Words) : LinearLayout(context) {
    private val name = line(27f, Look.TEXT).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val badge = line(10f, 0xFF0B0D12.toInt()).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        setPadding(dp(5), dp(2), dp(5), dp(2))
        background = GradientDrawable().apply { setColor(Look.GOLD); cornerRadius = dp(3).toFloat() }
    }
    private val score = line(14f, Look.TEXT)
    private val facts = line(14f, Look.muted)
    private val story = line(14f, Look.muted).apply { isSingleLine = false; setLineSpacing(0f, 1.18f) }
    private val hint = line(12f, Look.faint)

    /** On the featured title only: OK opens it, left and right turn to the next one. */
    val button = line(14f, Look.TEXT).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(16), 0)
        isFocusable = true
        setTextColor(TopBar.colours)
        background = TopBar.pill(context, idle = Look.selected)
        visibility = View.GONE
    }
    private val dots = Dots(context)
    private val actions = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(dots, LayoutParams(dp(120), LayoutParams.MATCH_PARENT).apply { marginStart = dp(16) })
        visibility = View.GONE
    }
    private var maxLines = 3
    private var showing: List<Any?> = emptyList()
    /** Decided on, but still fading in. */
    private var pending = false

    init {
        orientation = VERTICAL
        gravity = Gravity.BOTTOM
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(badge)
            addView(score, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6); marginEnd = dp(14) })
            addView(facts)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(24)).apply { topMargin = dp(6) })
        addView(story, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, dp(TopBar.HEIGHT)).apply { topMargin = dp(8) })
    }

    private fun line(size: Float, color: Int) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = Look.medium
        isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }

    fun lines(count: Int) { maxLines = count }

    fun film(t: Title, action: String?) = show(t.name, t.ratingText, t.facts(words), t.description, action, by = t.ratedBy)

    /** [at] of [count] titles picked for the top of Home. */
    fun featured(t: Title, open: String, at: Int, count: Int, now: Boolean = false) =
        show(t.name, t.ratingText, t.facts(words), t.description, null, open, at, count, now, t.ratedBy)

    fun note(label: String, about: String) = show(label, null, about, null, null)

    fun clear() = show("", null, "", null, null)

    private fun show(title: String, rating: String?, about: String, text: String?, action: String?, open: String? = null, at: Int = 0, count: Int = 0, now: Boolean = false, by: String = "") {
        val next = listOf(title, rating, about, text, action, open, at, count)
        if (next == showing && !(now && pending)) return
        val sameThing = now || showing.firstOrNull() == title
        showing = next
        pending = true
        val fill = Runnable {
            pending = false
            name.text = title
            badge.visibility = if (rating == null) View.GONE else View.VISIBLE
            badge.text = by
            score.visibility = badge.visibility
            score.text = rating
            facts.text = about
            story.text = text
            // The button is taller than the hint it replaces.
            story.maxLines = if (open == null) maxLines else (maxLines - 1).coerceAtLeast(2)
            story.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
            hint.text = action
            hint.visibility = if (action == null) View.GONE else View.VISIBLE
            actions.visibility = if (open == null) View.GONE else View.VISIBLE
            button.visibility = actions.visibility
            button.text = open
            dots.set(at, count)
        }
        animate().cancel()
        if (sameThing || !isShown) { alpha = 1f; return fill.run() }
        animate().alpha(0f).setDuration(70).withEndAction { fill.run(); animate().alpha(1f).setDuration(140).start() }.start()
    }
}

/** How many featured titles there are, and which one this is. */
private class Dots(context: Context) : View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var at = 0
    private var count = 0

    fun set(at: Int, count: Int) { this.at = at; this.count = count; invalidate() }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val r = dp(2.5f).toFloat()
        var x = 0f
        for (i in 0 until count) {
            val w = if (i == at) r * 7 else r * 2
            paint.color = if (i == at) Look.TEXT else Look.faint
            canvas.drawRoundRect(x, height / 2f - r, x + w, height / 2f + r, r, r, paint)
            x += w + r * 2.4f
        }
    }
}
