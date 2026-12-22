package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatchTest {
    @Test fun `the closest names lead and other names of a film are kept`() =
        assertEquals(listOf("Dune", "Dune: Part Two", "Children of Dune", "Undunes", "Arrakis"),
            Match.sort("dune ", listOf("Arrakis", "Undunes", "Children of Dune", "Dune: Part Two", "Dune")) { it })

    @Test fun `films and series take turns`() = assertEquals(listOf(1, 9, 2, 3), Match.weave(listOf(1, 2, 3), listOf(9)))

    @Test fun `links are made only from ids that are known`() {
        val film = Title("tt1160419", Title.Type.MOVIE, "Dune", tmdb = "438631")
        assertEquals("stremio:///detail/movie/tt1160419/tt1160419", Opener.stremio(film)); assertEquals("nuvio://detail/movie/tt1160419", Opener.nuvio(film))
        assertEquals("https://www.themoviedb.org/movie/438631", Opener.tmdb(film)); assertEquals("https://www.imdb.com/title/tt1160419/", Opener.imdb(film))
        val other = Title("tmdb:movie:5", Title.Type.MOVIE, "X")
        assertNull(Opener.stremio(other)); assertNull(Opener.tmdb(other)); assertNull(Opener.imdb(other))
    }
}
