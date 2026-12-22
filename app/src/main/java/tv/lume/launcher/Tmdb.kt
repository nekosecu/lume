package tv.lume.launcher

import org.json.JSONObject
import java.io.InputStream

/**
 * The Movie Database, for those who want titles and stories in their own language. Works with the user's
 * own free key. Every call here blocks; Catalog makes them off the main thread.
 */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private const val ART = "https://image.tmdb.org/t/p"

    /** Its numbers for the genres on our pages. Films and series are numbered differently. */
    private val movieGenres = mapOf("Action" to 28, "Comedy" to 35, "Drama" to 18, "Thriller" to 53, "Sci-Fi" to 878, "Crime" to 80,
        "Animation" to 16, "Fantasy" to 14, "Horror" to 27, "Family" to 10751, "Documentary" to 99)
    private val seriesGenres = mapOf("Action" to 10759, "Comedy" to 35, "Drama" to 18, "Sci-Fi" to 10765, "Crime" to 80, "Animation" to 16,
        "Family" to 10751, "Documentary" to 99, "Mystery" to 9648)

    fun genres(type: Title.Type) = if (type == Title.Type.MOVIE) movieGenres else seriesGenres

    /** The site gives out two kinds of key; the long one travels in a header. */
    fun headers(key: String): Map<String, String> = if (key.length > 40) mapOf("Authorization" to "Bearer $key") else emptyMap()

    fun url(path: String, key: String, lang: String, vararg extra: Pair<String, String>): String {
        val all = listOf("language" to if (lang == "ru") "ru-RU" else "en-US") + extra + if (key.length > 40) emptyList() else listOf("api_key" to key)
        return "$API/$path?" + all.joinToString("&") { "${it.first}=${Http.encode(it.second)}" }
    }

    private fun get(url: String, key: String) = JSONObject(Http.open(url, headers(key)) { it: InputStream -> String(Http.bytes(it, Http.MAX_JSON)) })

    /** True or false as the site answers; an exception when it couldn't be asked. */
    fun accepts(key: String): Boolean = try { get(url("configuration", key, "en"), key); true } catch (e: Http.Status) { if (e.code == 401) false else throw e }

    /** The filters behind each kind of row. */
    fun filters(source: Source, today: String): List<Pair<String, String>> {
        val date = if (source.type == Title.Type.MOVIE) "primary_release_date" else "first_air_date"
        val genre = source.genre?.let { genres(source.type)[it] }?.let { listOf("with_genres" to "$it") }.orEmpty()
        return genre + when (source.kind) {
            Source.Kind.POPULAR -> listOf("sort_by" to "popularity.desc", "vote_count.gte" to "50")
            Source.Kind.NEW -> listOf("sort_by" to "popularity.desc", "$date.gte" to "${today.take(4).toInt() - 1}${today.drop(4)}", "$date.lte" to today)
            Source.Kind.TOP_RATED -> listOf("sort_by" to "vote_average.desc", "vote_count.gte" to if (source.type == Title.Type.MOVIE) "3000" else "1000")
        }
    }

    private fun path(type: Title.Type) = if (type == Title.Type.MOVIE) "movie" else "tv"

    fun list(source: Source, key: String, lang: String, today: String): List<Title> = (1..2).flatMap { page ->
        parse(get(url("discover/${path(source.type)}", key, lang, *(filters(source, today) + ("page" to "$page")).toTypedArray()), key), source.type)
    }.distinctBy { it.id }

    fun search(type: Title.Type, query: String, key: String, lang: String): List<Title> =
        parse(get(url("search/${path(type)}", key, lang, "query" to query), key), type)

    /** Everything about one title, with its IMDb id and trailer, which the lists leave out. */
    fun details(title: Title, key: String, lang: String): Title? = title.tmdb?.let { id ->
        full(get(url("${path(title.type)}/$id", key, lang, "append_to_response" to "external_ids,videos", "include_video_language" to "$lang,en"), key), title.type)
    }

    fun parse(reply: JSONObject, type: Title.Type): List<Title> {
        val list = reply.getJSONArray("results")
        return (0 until list.length()).mapNotNull { i -> title(list.getJSONObject(i), type) }
    }

    fun full(o: JSONObject, type: Title.Type): Title? {
        val base = title(o, type) ?: return null
        val minutes = o.optInt("runtime").takeIf { it > 0 } ?: o.optJSONArray("episode_run_time")?.optInt(0)?.takeIf { it > 0 }
        val videos = o.optJSONObject("videos")?.optJSONArray("results")
        val trailer = (0 until (videos?.length() ?: 0)).map { videos!!.getJSONObject(it) }.firstOrNull { it.optString("site") == "YouTube" && it.optString("type") == "Trailer" }?.optString("key")
        val genres = o.optJSONArray("genres")
        val last = o.text("last_air_date")?.take(4)
        return base.copy(
            imdb = (o.optJSONObject("external_ids")?.text("imdb_id") ?: o.text("imdb_id"))?.takeIf { it.startsWith("tt") },
            runtime = minutes?.toString(), trailer = trailer,
            genres = (0 until (genres?.length() ?: 0)).map { genres!!.getJSONObject(it).getString("name").replaceFirstChar(Char::uppercase) },
            years = if (type == Title.Type.SERIES && base.years != null) "${base.years}–${if (o.optBoolean("in_production")) "" else last ?: base.years}" else base.years,
        )
    }

    private fun title(o: JSONObject, type: Title.Type): Title? {
        val id = o.optInt("id").takeIf { it > 0 } ?: return null
        val name = o.text("title") ?: o.text("name") ?: return null
        val released = o.text("release_date") ?: o.text("first_air_date")
        val ids = o.optJSONArray("genre_ids")
        val known = genres(type).entries.associate { it.value to it.key }
        return Title(
            id = "tmdb:${path(type)}:$id", type = type, name = name, tmdb = "$id", released = released, years = released?.take(4),
            poster = o.text("poster_path")?.let { "$ART/w342$it" }, backdrop = o.text("backdrop_path")?.let { "$ART/w1280$it" },
            rating = o.optDouble("vote_average").toFloat().takeIf { it in 1f..10f }, description = o.text("overview"),
            genres = (0 until (ids?.length() ?: 0)).mapNotNull { known[ids!!.getInt(it)] },
        )
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }
}
