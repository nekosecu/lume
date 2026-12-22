package tv.lume.launcher

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader

/** The few words that go with a title's facts, in the language of the interface. */
class Words(val series: String = "Series", val present: String = "present", val hours: String = "h", val minutes: String = "m", val genre: (String) -> String = { it })

/** A film or series, with only what the screen shows. Ids are IMDb ids, or "tmdb:movie:123" for titles from there. */
data class Title(
    val id: String,
    val type: Type,
    val name: String,
    val poster: String? = null,
    val backdrop: String? = null,
    /** "2026", or "2022–2025" for a series. */
    val years: String? = null,
    val rating: Float? = null,
    val runtime: String? = null,
    val genres: List<String> = emptyList(),
    val description: String? = null,
    /** YouTube id of the first trailer. */
    val trailer: String? = null,
    /** yyyy-MM-dd */
    val released: String? = null,
    /** The Movie Database's number for it, which some apps take links by. */
    val tmdb: String? = null,
    /** Its IMDb id where [id] isn't one. */
    val imdb: String? = null,
) {
    enum class Type(val path: String) { MOVIE("movie"), SERIES("series") }

    val ratingText: String? get() = rating?.let { String.format(java.util.Locale.US, "%.1f", it) }

    val imdbId: String? get() = id.takeIf { it.startsWith("tt") } ?: imdb
    val ratedBy: String get() = if (id.startsWith("tmdb:")) "TMDB" else "IMDb"

    /** "2h 14m · Action, Drama" and the like, for the line under the name. */
    fun facts(words: Words = Words()): String = listOfNotNull(
        if (type == Type.SERIES) words.series else null,
        years?.let { tidyYears(it, words) }, runtime?.let { tidyRuntime(it, words) }, genres.take(3).joinToString(", ") { words.genre(it) }.ifBlank { null },
    ).joinToString("   ·   ")

    companion object {
        /** "120 min", "120" and "2h15min" all become "2h 15m". */
        fun tidyRuntime(raw: String, words: Words = Words()): String? {
            val h = words.hours; val m = words.minutes
            val hours = Regex("(\\d+)\\s*h").find(raw)?.groupValues?.get(1)?.toInt() ?: 0
            val minutes = Regex("(\\d+)\\s*(?:m|$)").find(raw.trim())?.groupValues?.get(1)?.toInt() ?: 0
            val total = hours * 60 + minutes
            return when {
                total <= 0 -> null
                total < 60 -> "$total$m"
                total % 60 == 0 -> "${total / 60}$h"
                else -> "${total / 60}$h ${total % 60}$m"
            }
        }

        /** "2026–2026" is one year, and "2025–" is still running. */
        fun tidyYears(raw: String, words: Words = Words()): String {
            val parts = raw.split('–', '-').map { it.trim() }
            return when {
                parts.size == 2 && parts[1].isEmpty() -> "${parts[0]}–${words.present}"
                parts.size == 2 && parts[0] == parts[1] -> parts[0]
                else -> raw.trim()
            }
        }
    }
}

/**
 * Reads a Stremio-style catalogue as a stream. A page of series lists every episode ever made
 * (600 KB of it), so the parts the screen doesn't use are skipped, never held in memory.
 */
object TitleJson {
    fun catalogue(input: Reader): List<Title> {
        val titles = ArrayList<Title>()
        JsonReader(input).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() == "metas" && json.peek() == JsonToken.BEGIN_ARRAY) {
                    json.beginArray()
                    while (json.hasNext()) title(json)?.let(titles::add)
                    json.endArray()
                } else json.skipValue()
            }
            json.endObject()
        }
        return titles.distinctBy { it.id }
    }

    fun single(input: Reader): Title? = JsonReader(input).use { json ->
        var title: Title? = null
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() == "meta" && json.peek() == JsonToken.BEGIN_OBJECT) title = title(json) else json.skipValue()
        }
        json.endObject()
        title
    }

    private fun title(json: JsonReader): Title? {
        if (json.peek() != JsonToken.BEGIN_OBJECT) { json.skipValue(); return null }
        val text = HashMap<String, String?>()
        var genres = emptyList<String>()
        var trailer: String? = null
        json.beginObject()
        while (json.hasNext()) {
            when (val key = json.nextName()) {
                "id", "imdb_id", "type", "name", "poster", "background", "releaseInfo", "year",
                "imdbRating", "runtime", "description", "released", "moviedb_id" -> text[key] = scalar(json)
                "genres", "genre" -> strings(json).let { if (it.isNotEmpty()) genres = it }
                "trailers" -> trailer = trailer(json) ?: trailer
                else -> json.skipValue()
            }
        }
        json.endObject()
        val id = text["imdb_id"] ?: text["id"] ?: return null
        val name = text["name"] ?: return null
        val type = Title.Type.entries.firstOrNull { it.path == text["type"] } ?: return null
        val art = if (id.startsWith("tt")) "https://images.metahub.space" else null
        return Title(
            id = id, type = type, name = name,
            poster = https(text["poster"]) ?: art?.let { "$it/poster/small/$id/img" },
            backdrop = https(text["background"]) ?: art?.let { "$it/background/medium/$id/img" },
            years = text["releaseInfo"] ?: text["year"],
            rating = text["imdbRating"]?.toFloatOrNull()?.takeIf { it in 1f..10f },
            runtime = text["runtime"],
            genres = genres,
            description = text["description"],
            trailer = trailer,
            released = text["released"]?.take(10),
            tmdb = text["moviedb_id"]?.takeIf { id -> id.all { it.isDigit() } },
        )
    }

    private fun https(url: String?) = url?.replaceFirst("http://", "https://")?.takeIf { it.startsWith("https://") }

    /** A string or number; blanks, nulls and anything nested count as missing. */
    private fun scalar(json: JsonReader): String? = when (json.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> json.nextString().trim().takeIf { it.isNotEmpty() && it != "null" }
        else -> { json.skipValue(); null }
    }

    private fun strings(json: JsonReader): List<String> {
        if (json.peek() != JsonToken.BEGIN_ARRAY) { json.skipValue(); return emptyList() }
        val out = ArrayList<String>()
        json.beginArray()
        while (json.hasNext()) scalar(json)?.let(out::add)
        json.endArray()
        return out
    }

    private fun trailer(json: JsonReader): String? {
        if (json.peek() != JsonToken.BEGIN_ARRAY) { json.skipValue(); return null }
        var id: String? = null
        json.beginArray()
        while (json.hasNext()) {
            if (json.peek() != JsonToken.BEGIN_OBJECT) { json.skipValue(); continue }
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() == "source") scalar(json)?.let { if (id == null) id = it } else json.skipValue()
            }
            json.endObject()
        }
        json.endArray()
        return id?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }
    }

    // ---- The copy kept on disk: just these fields, a tenth of the original's size ----

    fun save(titles: List<Title>): String = JSONArray().apply {
        titles.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id); put("type", t.type.path); put("name", t.name)
                putOpt("poster", t.poster); putOpt("backdrop", t.backdrop); putOpt("years", t.years)
                putOpt("rating", t.rating?.toString()); putOpt("runtime", t.runtime)
                put("genres", JSONArray(t.genres)); putOpt("description", t.description)
                putOpt("trailer", t.trailer); putOpt("released", t.released); putOpt("tmdb", t.tmdb); putOpt("imdb", t.imdb)
            })
        }
    }.toString()

    fun load(text: String): List<Title> {
        val array = JSONArray(text)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            fun s(key: String) = if (o.has(key)) o.getString(key) else null
            val genres = o.getJSONArray("genres")
            Title(
                id = o.getString("id"), type = Title.Type.entries.first { it.path == o.getString("type") }, name = o.getString("name"),
                poster = s("poster"), backdrop = s("backdrop"), years = s("years"), rating = s("rating")?.toFloatOrNull(),
                runtime = s("runtime"), genres = (0 until genres.length()).map { genres.getString(it) },
                description = s("description"), trailer = s("trailer"), released = s("released"), tmdb = s("tmdb"), imdb = s("imdb"),
            )
        }
    }
}
