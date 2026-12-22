package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleTest {
    private fun parse(metas: String) = TitleJson.catalogue("""{"hasMore":true,"metas":[$metas],"cacheMaxAge":1}""".reader())

    private val dune = """{"imdb_id":"tt1160419","id":"tt1160419","type":"movie","name":"Dune","imdbRating":"8.0","releaseInfo":"2021",
        "runtime":"155 min","genre":["Action"],"genres":["Action","Drama"],"moviedb_id":438631,"released":"2021-10-22T00:00:00.000Z","description":"Sand.",
        "poster":"https://images.metahub.space/poster/small/tt1160419/img","trailers":[{"source":"8g18jFHCLXk","type":"Trailer"},{"source":"zzzzzzzzzzz"}],
        "videos":[{"name":"skipped","nested":{"deep":[1,2,{"x":null}]}}],"popularities":{"a":1.5}}"""

    @Test fun `reads what the screen shows and skips the rest`() {
        val t = parse(dune).single()
        assertEquals(8f, t.rating)
        assertEquals("438631", t.tmdb)
        assertEquals("8g18jFHCLXk", t.trailer)
        assertEquals("2021-10-22", t.released)
        assertEquals("2021   ·   2h 35m   ·   Action, Drama", t.facts())
        assertEquals("https://images.metahub.space/background/medium/tt1160419/img", t.backdrop)
    }

    @Test fun `blank, null and odd values count as missing`() {
        val t = parse("""{"id":"tt1","type":"series","name":"X","imdbRating":"","description":null,"runtime":{},"trailers":null,"genres":"Drama","releaseInfo":2020}""").single()
        assertNull(t.rating); assertNull(t.description); assertNull(t.runtime); assertNull(t.trailer)
        assertEquals("Series   ·   2020", t.facts())
    }

    @Test fun `one bad entry does not cost the list, and repeats are dropped`() =
        assertEquals(listOf("Dune"), parse("""null,{"id":"tt2","type":"movie"},{"id":"x","type":"channel","name":"No"},$dune,$dune""").map { it.name })

    @Test fun `unsafe artwork links are upgraded`() =
        assertEquals("https://a.b/c", parse("""{"id":"q","type":"movie","name":"N","poster":"http://a.b/c"}""").single().poster)

    @Test fun `survives a round trip to disk`() = parse(dune).let { assertEquals(it, TitleJson.load(TitleJson.save(it))) }

    @Test fun `lengths and years read naturally`() {
        assertEquals("2h 15m", Title.tidyRuntime("2h15min")); assertEquals("2h", Title.tidyRuntime("120 min"))
        assertEquals("54m", Title.tidyRuntime("54")); assertNull(Title.tidyRuntime("n/a"))
        assertEquals("2025–present", Title.tidyYears("2025–")); assertEquals("2026", Title.tidyYears("2026–2026")); assertEquals("2011–2019", Title.tidyYears("2011–2019"))
    }

    @Test fun `new means already out and recent`() {
        fun t(id: String, released: String?) = Title(id, Title.Type.MOVIE, id, released = released)
        val list = listOf(t("out", "2026-12-18"), t("soon", "2026-12-25"), t("old", "1993-12-31"), t("unknown", null), t("out", "2026-12-18"))
        assertEquals(listOf("out"), Lists.newest(list, "2026-12-22").map { it.id })
    }

    @Test fun `top rated is sorted and has a floor`() {
        fun t(id: String, r: Float?) = Title(id, Title.Type.MOVIE, id, rating = r)
        assertEquals(listOf("c", "a"), Lists.topRated(listOf(t("a", 8f), t("b", 6f), t("c", 9.1f), t("d", null))).map { it.id })
    }

    @Test fun `trailer search names the film and its year`() =
        assertEquals("Dune 2021 trailer", Opener.searchText(parse(dune).single()))
}
