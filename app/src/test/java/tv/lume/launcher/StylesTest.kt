package tv.lume.launcher

import org.junit.Assert.assertTrue
import org.junit.Test

/** The same ears for every kind of music, loud or turned down. */
class StylesTest {
    private fun listen(p: Styles.Piece, volume: Float): Styles.Report {
        val spectrum = Spectrum(); val ceiling = Ceiling()
        return Styles.listen(p, volume, false) { Bands.from(spectrum.of(it, ceiling.of(it, 0.05f)), VisualView.BANDS) }
    }

    @Test fun `drums and plucked notes are caught, held notes are no blows, and the cloth always moves`() {
        for (volume in listOf(1f, 0.2f, 0.08f)) for (p in Styles.all) {
            val r = listen(p, volume)
            assertTrue("$volume $r", r.swing in 0.25f..0.75f && r.jerk < 0.14f)
            when (p.name) {
                "strings", "ambient" -> assertTrue("$volume $r", r.extra <= 4 && r.bed > 0.3f)
                // Its double kicks drown in the guitars; the snares and what stands out must still be there.
                "metal 160" -> assertTrue("$volume $r", r.found >= 15 && r.extra <= 5)
                "piano" -> assertTrue("$volume $r", r.found == r.real && r.extra <= 2)
                else -> assertTrue("$volume $r", r.found >= r.real * 0.78f)
            }
        }
    }
}
