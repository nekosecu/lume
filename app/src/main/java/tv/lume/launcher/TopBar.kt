package tv.lume.launcher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

enum class Tab { SEARCH, HOME, MOVIES, SERIES, APPS }

/**
 * The menu along the top. Tabs are anchored to the left edge and the clock to the right, and no label
 * changes weight or size when selected, so nothing in here can push anything else aside.
 */
class TopBar(context: Context, shown: List<Tab>, private val onPick: (Tab, enter: Boolean) -> Unit, onSettings: () -> Unit, onPlaying: () -> Unit) : FrameLayout(context) {
    private val m = context.metrics()
    private val tabs = LinkedHashMap<Tab, View>()
    private val offline: ImageView
    private val playing = Playing(context, m).apply { setOnClickListener { onPlaying() } }
    /** Hidden where the page has a large one of its own. */
    val clock: TextClock

    init {
        val left = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        // One bar of glass holds the whole menu.
        if (Look.glass) { left.background = Plate(resources.displayMetrics.density, dp(m.barHeight) / 2f); left.setPadding(dp(1), 0, 0, 0) }
        shown.forEach { tab ->
            val view = if (tab == Tab.SEARCH) icon(R.drawable.ic_search, context.getString(R.string.tab_search)) else text(
                context.getString(when (tab) {
                    Tab.MOVIES -> R.string.tab_movies
                    Tab.SERIES -> R.string.tab_series
                    Tab.APPS -> R.string.tab_apps
                    // Without films Home is the page of apps, and is called that.
                    else -> if (Tab.APPS in shown) R.string.tab_home else R.string.tab_apps
                }))
            view.setOnClickListener { settle.cancel(); onPick(tab, true) }
            // Resting on a tab opens it; sliding past doesn't.
            view.setOnFocusChangeListener { _, has -> if (has) settle.start(tab) else settle.cancel() }
            tabs[tab] = view
            left.addView(view, LinearLayout.LayoutParams(if (tab == Tab.SEARCH) dp(HEIGHT) else LinearLayout.LayoutParams.WRAP_CONTENT, dp(HEIGHT)).apply { marginEnd = if (!Look.glass) dp(4) else if (tab == shown.last()) dp(1) else dp(2) })
        }
        // The first label's text, not its pill, lines up with the rows below.
        addView(left, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.START).apply { marginStart = dp(m.marginX - 9f) })

        val right = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        offline = ImageView(context).apply {
            setImageResource(R.drawable.ic_offline); contentDescription = context.getString(R.string.no_internet); visibility = View.INVISIBLE
        }
        right.addView(offline, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(14) })
        // It grows to the left, into the empty middle, so its coming and going moves nothing else.
        right.addView(playing, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(HEIGHT)).apply { marginEnd = dp(10) })
        clock = TextClock(context).apply {
            format12Hour = "h:mm"; format24Hour = "HH:mm"
            setTextColor(Look.TEXT); textSize = 18f; typeface = Look.medium
            fontFeatureSettings = "tnum"
        }
        right.addView(clock, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(14) })
        right.addView(icon(R.drawable.ic_settings, context.getString(R.string.settings)).apply { if (Look.glass) background = pill(context, Look.card); setOnClickListener { onSettings() } }, LinearLayout.LayoutParams(dp(HEIGHT), dp(HEIGHT)))
        addView(right, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.END).apply { marginEnd = dp(m.marginX - 9f) })
    }

    private val settle: Settle get() = settleField
    private val settleField by lazy { Settle() }

    private inner class Settle : Runnable {
        private var tab: Tab? = null
        fun start(next: Tab) { cancel(); if (tabs[next]?.isSelected == true) return; tab = next; postDelayed(this, 160) }
        fun cancel() { removeCallbacks(this) }
        override fun run() { tab?.let { if (tabs[it]?.isFocused == true) onPick(it, false) } }
    }

    fun mark(tab: Tab) = tabs.forEach { (t, view) -> view.isSelected = t == tab }
    fun tab(tab: Tab): View = tabs.getValue(tab)
    fun online(on: Boolean) { offline.visibility = if (on) View.INVISIBLE else View.VISIBLE }

    /** The song that is playing now, or null. A short silence between two songs doesn't take the button away. */
    fun playing(track: Track?) {
        removeCallbacks(hush)
        if (track != null) playing.show(track) else if (playing.visibility == View.VISIBLE) postDelayed(hush, 2500)
    }
    private val hush = Runnable {
        val focused = playing.isFocused
        playing.visibility = View.GONE
        if (focused) (tabs.values.firstOrNull { it.isSelected } ?: tabs.values.first()).requestFocus()
    }

    private fun text(label: String) = TextView(context).apply {
        text = label; textSize = 15f; typeface = Look.medium; gravity = Gravity.CENTER; includeFontPadding = false
        setPadding(dp(15), 0, dp(15), 0)
        setTextColor(colours); background = pill(context); isFocusable = true
    }

    private fun icon(id: Int, label: String) = ImageView(context).apply {
        setImageResource(id); imageTintList = colours; contentDescription = label
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = pill(context); isFocusable = true
    }

    companion object {
        const val HEIGHT = 38

        fun pill(context: Context, idle: Int = 0): Drawable = StateListDrawable().apply {
            fun shape(color: Int) = GradientDrawable().apply { cornerRadius = context.dp(HEIGHT) / 2f; setColor(color) }
            addState(intArrayOf(android.R.attr.state_focused), shape(Look.focus))
            addState(intArrayOf(android.R.attr.state_selected), shape(Look.selected))
            addState(intArrayOf(), if (idle != 0 && Look.glass) Plate(context.resources.displayMetrics.density, context.dp(HEIGHT) / 2f) else shape(idle))
        }

        val colours get() = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Look.onFocus, Look.TEXT, Look.muted),
        )
    }
}

/** The cover and name of what is playing; OK opens it over the whole screen. It holds still, like everything on Home. */
private class Playing(context: Context, m: Metrics) : LinearLayout(context) {
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height) }
    }
    private val name = TextView(context).apply {
        textSize = 14f; typeface = Look.medium; includeFontPadding = false; isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(TopBar.colours); isDuplicateParentStateEnabled = true
        maxWidth = dp(m.width * 0.18f)
        // On a narrow screen the cover has to do.
        visibility = if (m.width < 800) View.GONE else View.VISIBLE
    }
    private var shown: Track? = null

    init {
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true; visibility = View.GONE
        background = TopBar.pill(context, Look.card)
        setPadding(dp(7), 0, dp(if (m.width < 800) 7 else 14), 0)
        addView(cover, LayoutParams(dp(24), dp(24)))
        addView(name, LayoutParams(-2, -2).apply { marginStart = dp(9) })
    }

    fun show(track: Track) {
        if (track.title != shown?.title || track.art !== shown?.art) {
            name.text = track.title
            contentDescription = context.getString(R.string.now_playing, track.title)
            if (track.art != null) { cover.setImageBitmap(track.art); cover.imageTintList = null; cover.clipToOutline = true }
            else { cover.setImageResource(R.drawable.ic_note); cover.imageTintList = TopBar.colours; cover.clipToOutline = false }
            cover.isDuplicateParentStateEnabled = true
        }
        shown = track
        if (visibility != View.VISIBLE) { visibility = View.VISIBLE; alpha = 0f; animate().alpha(1f).setDuration(220).start() }
    }
}
