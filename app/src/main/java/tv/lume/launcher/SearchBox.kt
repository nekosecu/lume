package tv.lume.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import java.util.concurrent.Executors

/** In what order to show what was found. The catalogue knows other names of a film, so nothing is thrown away. */
object Match {
    fun rank(query: String, name: String): Int {
        val q = query.trim().lowercase(); val n = name.lowercase()
        return when {
            n == q -> 0
            n.startsWith(q) -> 1
            n.split(' ', '-', ':').any { it.startsWith(q) } || " $q" in n -> 2
            q in n -> 3
            else -> 4
        }
    }

    fun <T> sort(query: String, list: List<T>, name: (T) -> String): List<T> = list.sortedBy { rank(query, name(it)) }
    fun <T> weave(a: List<T>, b: List<T>): List<T> = (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }
}

/** The search field, and the rows it found: installed apps at once, films and series as they arrive. */
class SearchBox(context: Context, private val prefs: Prefs, private val withTitles: Boolean, private val onResults: () -> Unit) : FrameLayout(context) {
    private val m = context.metrics()
    private val pool = Executors.newFixedThreadPool(2)
    private var query = ""
    private val found = HashMap<Title.Type, List<Title>>()
    private var failed = false
    private var closed = false

    val field = EditText(context).apply {
        hint = context.getString(if (withTitles) R.string.search_all else R.string.search_apps)
        textSize = 17f; setTextColor(Look.TEXT); setHintTextColor(Look.faint); typeface = Look.medium
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), 0, dp(18), 0)
        background = StateListDrawable().apply {
            fun shape(stroke: Int) = if (Look.glass) Plate(resources.displayMetrics.density, dp(HEIGHT) / 2f, stroke) else GradientDrawable().apply { cornerRadius = dp(HEIGHT / 2).toFloat(); setColor(Look.card); setStroke(dp(2), stroke) }
            addState(intArrayOf(android.R.attr.state_focused), shape(Look.focus))
            addState(intArrayOf(), shape(0))
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { removeCallbacks(ask); postDelayed(ask, 450) }
        })
        setOnEditorActionListener { _, _, _ ->
            removeCallbacks(ask); ask.run()
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            true
        }
    }

    init {
        addView(field, LayoutParams(dp(m.heroWidth), LayoutParams.MATCH_PARENT))
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(HEIGHT)).apply { topMargin = dp(m.contentTop); leftMargin = dp(m.marginX) }
    }

    fun focusField() {
        field.requestFocus()
        field.post { context.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    private val ask: Runnable = Runnable {
        val next = field.text.toString().trim()
        if (closed || next == query) return@Runnable
        query = next
        found.clear(); failed = false
        onResults()
        if (next.length < 2 || !withTitles) return@Runnable
        Title.Type.entries.forEach { type ->
            pool.execute {
                val titles = runCatching { Catalog.search(type, next) }.getOrNull()
                // Replies to an earlier spelling may come in late.
                post { if (query == next) { found[type] = titles.orEmpty(); if (titles == null) failed = true; onResults() } }
            }
        }
    }

    /** Apps by name first, then films and series together, the closest names leading. */
    fun rows(): List<Row> {
        if (query.isEmpty()) return emptyList()
        val hidden = prefs.hiddenTitles
        val apps = Match.sort(query, Apps.visible(context).filter { it.label.contains(query, ignoreCase = true) }) { it.label }
        val lists = Title.Type.entries.map { type -> found[type].orEmpty().filter { it.id !in hidden } }
        val titles = Match.sort(query, Match.weave(lists[0], lists[1])) { it.name }
        return listOf(
            Row("found-apps", context.getString(R.string.tab_apps), apps.map { Item.App(it) }),
            Row("found-titles", context.getString(R.string.films_and_series), titles.map { Item.Film(it) }),
        ).filter { it.items.isNotEmpty() }
    }

    /** What to say when there is nothing to show; null while the answer is still on its way. */
    fun nothing(): String? = when {
        query.length < 2 -> null
        withTitles && found.size < 2 -> null
        failed -> context.getString(if (Net.online) R.string.cant_load else R.string.no_internet)
        else -> context.getString(R.string.nothing_found, query)
    }

    /** Typing may still be waiting for its pause when the search is left. */
    fun close() { closed = true; removeCallbacks(ask); pool.shutdownNow() }

    companion object { const val HEIGHT = 42 }
}
