package tv.lume.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replies shaped as in TMDB's own documentation. */
class TmdbTest {
    private val list = JSONObject("""{"page":1,"results":[
        {"id":438631,"title":"Дюна","overview":"Пески.","poster_path":"/p.jpg","backdrop_path":"/b.jpg","genre_ids":[878,12],"release_date":"2021-09-15","vote_average":7.8},
        {"id":2,"title":"Пусто","overview":"","poster_path":null,"backdrop_path":null,"genre_ids":[],"release_date":"","vote_average":0}, {"id":3}]}""")

    @Test fun `reads a list and leaves out what is missing`() {
        val (dune, bare) = Tmdb.parse(list, Title.Type.MOVIE).also { assertEquals(2, it.size) }
        assertEquals("tmdb:movie:438631", dune.id); assertEquals("438631", dune.tmdb); assertEquals("TMDB", dune.ratedBy); assertEquals(7.8f, dune.rating)
        assertEquals("https://image.tmdb.org/t/p/w342/p.jpg", dune.poster); assertEquals(listOf("Sci-Fi"), dune.genres); assertNull(dune.imdbId)
        assertNull(bare.rating); assertNull(bare.description); assertNull(bare.poster); assertNull(bare.years)
        assertEquals(dune, TitleJson.load(TitleJson.save(listOf(dune))).single())
    }

    @Test fun `details bring the IMDb id, length and trailer`() {
        val t = Tmdb.full(JSONObject("""{"id":1396,"name":"Во все тяжкие","first_air_date":"2008-01-20","last_air_date":"2013-09-29","in_production":false,"episode_run_time":[45],
            "genres":[{"id":18,"name":"драма"}],"vote_average":8.9,"external_ids":{"imdb_id":"tt0903747"},
            "videos":{"results":[{"site":"YouTube","type":"Teaser","key":"aaaaaaaaaaa"},{"site":"YouTube","type":"Trailer","key":"HhesaQXLuRY"}]}}"""), Title.Type.SERIES)!!
        assertEquals("tt0903747", t.imdbId); assertEquals("HhesaQXLuRY", t.trailer)
        assertEquals("Сериал   ·   2008–2013   ·   45 мин   ·   Драма", t.facts(Words("Сериал", "н. в.", " ч", " мин")))
        assertEquals("stremio:///detail/series/tt0903747", Opener.stremio(t)); assertEquals("https://www.themoviedb.org/tv/1396", Opener.tmdb(t))
    }

    @Test fun `both kinds of key go where they belong`() {
        assertTrue("api_key=abc" in Tmdb.url("configuration", "abc", "ru")); assertTrue("language=ru-RU" in Tmdb.url("configuration", "abc", "ru"))
        val long = "e".repeat(200)
        assertTrue("eee" !in Tmdb.url("configuration", long, "en")); assertEquals("Bearer $long", Tmdb.headers(long)["Authorization"])
    }

    @Test fun `new is the last year up to today, and genres use its own numbers`() {
        val f = Tmdb.filters(Source(Title.Type.SERIES, Source.Kind.NEW, "Sci-Fi"), "2026-12-22").toMap()
        assertEquals("2025-12-22", f["first_air_date.gte"]); assertEquals("2026-12-22", f["first_air_date.lte"]); assertEquals("10765", f["with_genres"])
    }
}
