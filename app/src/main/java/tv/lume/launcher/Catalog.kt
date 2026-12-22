package tv.lume.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.Executors

/** One row's worth of titles. */
data class Source(val type: Title.Type, val kind: Kind, val genre: String? = null) {
    enum class Kind { POPULAR, NEW, TOP_RATED }

    val key get() = "${type.path}-${kind.name.lowercase()}-${genre ?: "all"}"
}

/** What goes into the rows that the catalogue has no ready list for. */
object Lists {
    /** Already out, and really from about now: the catalogue files the odd 1990s film under this year. */
    fun newest(titles: List<Title>, today: String): List<Title> {
        val oldest = "${today.take(4).toInt() - 1}-01-01"
        return titles.distinctBy { it.id }.filter { it.released != null && it.released in oldest..today }
    }

    /** For the top of Home: well-known films and series in turn, each with something to show and say. */
    fun featured(films: List<Title>, series: List<Title>): List<Title> {
        fun good(list: List<Title>) = list.filter { (it.rating ?: 0f) >= 7f && it.backdrop != null && it.description != null }
        val a = good(films); val b = good(series)
        return (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }.take(6)
    }

    fun topRated(titles: List<Title>): List<Title> =
        titles.distinctBy { it.id }.filter { (it.rating ?: 0f) >= 7.5f }.sortedByDescending { it.rating }.take(40)
}

/**
 * Keeps the rows filled and up to date, from Cinemeta (free, no account, no key) or from [Tmdb].
 *
 * [want] is safe to call as often as liked: it shows what is on disk at once, and goes to the network
 * only when [Refresh] says the list is due. A failed download never empties a row that has something
 * to show, and is tried again by itself. Everything but the downloads happens on the main thread.
 */
object Catalog {
    private const val BASE = "https://v3-cinemeta.strem.io"
    private const val TAG = "Lume"

    class State {
        var titles: List<Title> = emptyList()
        var fetchedAt = 0L
        var failures = 0
        var failedAt = 0L
        var loading = false
        var readDisk = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val states = HashMap<Source, State>()
    private val listeners = LinkedHashSet<(Source) -> Unit>()
    private lateinit var dir: File

    /** The user's TMDB key while titles come from there, and the language they come in. */
    private var key: String? = null
    private var lang = "en"
    private val from get() = if (key == null) "" else "tmdb-$lang-"

    fun start(context: Context) { dir = File(context.cacheDir, "titles").apply { mkdirs() } }

    /** Called before a screen is built; a change of source or language starts the lists afresh. */
    fun configure(prefs: Prefs, language: String) {
        val before = from
        key = prefs.tmdbKey.takeIf { prefs.provider == Provider.TMDB }
        lang = language
        if (from != before) { states.clear(); details.clear() }
    }

    fun listen(listener: (Source) -> Unit) { listeners += listener }
    fun unlisten(listener: (Source) -> Unit) { listeners -= listener }

    fun state(source: Source): State = states.getOrPut(source) { State() }

    /** The most recent download of any list, for Settings; 0 when there has been none. */
    val lastUpdated: Long get() = states.values.maxOfOrNull { it.fetchedAt } ?: 0L

    /** Makes sure [source] is loaded and recent. [force] is for "Refresh now" and a returning network. */
    fun want(source: Source, force: Boolean = false) {
        val state = state(source)
        if (state.loading) return
        if (force) { state.failures = 0; state.fetchedAt = 0L }
        val due = Refresh.isDue(System.currentTimeMillis(), SystemClock.elapsedRealtime(), state.fetchedAt, state.failures, state.failedAt)
        if (state.readDisk && !due) return
        state.loading = true
        val asked = from; val with = key; val language = lang
        val readDisk = !state.readDisk
        pool.execute {
            if (readDisk) {
                val saved = runCatching { read(asked, source) }.getOrNull()
                main.post {
                    state.readDisk = true
                    if (saved != null) { state.titles = saved.second; if (!force) state.fetchedAt = saved.first }
                    if (saved != null && from == asked) changed(source)
                }
                val fresh = saved != null && !force && !Refresh.isDue(System.currentTimeMillis(), 0, saved.first, 0, 0)
                if (fresh) { main.post { state.loading = false }; return@execute }
            }
            val result = runCatching { download(source, with, language) }
            val at = System.currentTimeMillis()
            result.onSuccess { runCatching { write(asked, source, at, it) } }
            main.post {
                state.loading = false
                if (from != asked) return@post // the source was changed meanwhile
                result.onSuccess { titles ->
                    state.failures = 0
                    state.fetchedAt = at
                    state.titles = titles
                }.onFailure {
                    Log.w(TAG, "${source.key}: ${it.message}")
                    state.failures++
                    state.failedAt = SystemClock.elapsedRealtime()
                }
                changed(source)
            }
        }
    }

    private fun changed(source: Source) = listeners.toList().forEach { it(source) }

    // ---- Downloading ----

    private fun download(source: Source, key: String?, lang: String): List<Title> {
        val now = Calendar.getInstance()
        val year = now.get(Calendar.YEAR)
        val today = String.format(java.util.Locale.US, "%04d-%02d-%02d", year, now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        key?.let { return Tmdb.list(source, it, lang, today).ifEmpty { throw java.io.IOException("Empty list") } }
        val titles = when (source.kind) {
            Source.Kind.POPULAR -> page(source.type, "top", source.genre)
            Source.Kind.NEW -> {
                // Early in January there is hardly anything from this year yet.
                val years = if (now.get(Calendar.MONTH) < 2) listOf(year, year - 1) else listOf(year)
                Lists.newest(years.flatMap { page(source.type, "year", it.toString()) }, today)
            }
            Source.Kind.TOP_RATED -> Lists.topRated((0..2).flatMap { page(source.type, "top", null, it * 50) })
        }
        if (titles.isEmpty()) throw java.io.IOException("Empty list")
        return titles
    }

    private fun page(type: Title.Type, catalogue: String, genre: String?, skip: Int = 0): List<Title> {
        val extra = listOfNotNull(genre?.let { "genre=${Http.encode(it)}" }, skip.takeIf { it > 0 }?.let { "skip=$it" }).joinToString("&")
        val url = "$BASE/catalog/${type.path}/$catalogue" + (if (extra.isEmpty()) "" else "/$extra") + ".json"
        return Http.open(url) { TitleJson.catalogue(it.bufferedReader()) }
    }

    /** Blocking; call off the main thread. */
    fun search(type: Title.Type, query: String): List<Title> = key?.let { Tmdb.search(type, query, it, lang) }
        ?: Http.open("$BASE/catalog/${type.path}/top/search=${Http.encode(query)}.json") { TitleJson.catalogue(it.bufferedReader()) }

    private val details = object : LinkedHashMap<String, Title>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Title>?) = size > 60
    }

    /** Fills in what the lists and search results leave out. Not called back if it can't. */
    fun details(title: Title, onReady: (Title) -> Unit) {
        details[title.id]?.let { return onReady(it) }
        pool.execute {
            val full = runCatching { key?.let { return@runCatching Tmdb.details(title, it, lang) }; Http.open("$BASE/meta/${title.type.path}/${title.id}.json") { TitleJson.single(it.bufferedReader()) } }.getOrNull()
                ?: return@execute
            main.post { details[title.id] = full; onReady(full) }
        }
    }

    // ---- On disk: the time of the download on the first line, then the titles ----

    private fun file(from: String, source: Source) = File(dir, hash(from + source.key) + ".json")

    private fun read(from: String, source: Source): Pair<Long, List<Title>>? {
        val text = file(from, source).takeIf { it.exists() }?.readText() ?: return null
        val at = text.substringBefore('\n').toLong()
        return at to TitleJson.load(text.substringAfter('\n'))
    }

    private fun write(from: String, source: Source, at: Long, titles: List<Title>) =
        Http.write(file(from, source), "$at\n${TitleJson.save(titles)}".toByteArray())

    fun hash(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
