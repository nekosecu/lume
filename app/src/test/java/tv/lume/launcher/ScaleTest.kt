package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleTest {
    private val screens = listOf(
        1280 to 720, 1366 to 768, 1920 to 1080, 2560 to 1440, 3840 to 2160, // 16:9 televisions
        1920 to 1200, 1280 to 800, // projectors
        1024 to 768, // 4:3
        2560 to 1080, 3440 to 1440, // ultra-wide
    )

    private fun metrics(w: Int, h: Int, size: Float): Metrics {
        val density = Scale.densityDpi(w, h, size) / 160f
        return Metrics(w / density, h / density)
    }

    @Test fun `every 16 to 9 screen gets the same canvas`() {
        for ((w, h) in screens.take(5)) metrics(w, h, 1f).let {
            assertEquals("$w x $h", 960f, it.width, 4f)
            assertEquals("$w x $h", 540f, it.height, 3f)
        }
    }

    @Test fun `the first row, the next heading and the details fit on every screen at every size`() {
        for ((w, h) in screens) for (size in listOf(0.85f, 0.88f, 1f, 1.15f, 1.3f)) {
            val m = metrics(w, h, size)
            val at = "$w x $h at $size: ${m.width} x ${m.height}"
            // Name 34, facts 30, story lines 20 each, hint 24.
            val needed = 34 + 30 + m.descriptionLines * 20 + 24
            assertTrue("$at: details need $needed of ${m.heroHeight}", m.heroHeight >= needed)
            assertTrue("$at: next heading visible", m.height - m.rowsTop - m.posterRow >= m.rowTitle)
            assertTrue("$at: details narrower than the screen", m.heroWidth + m.marginX * 2 <= m.width)
            assertTrue("$at: at least four posters", (m.width - m.marginX * 2) / (m.posterWidth + m.gap) >= 4)
        }
    }

    @Test fun `app tiles fill the line exactly`() {
        for ((w, h) in screens) for (size in listOf(0.85f, 1f, 1.3f)) {
            val m = metrics(w, h, size)
            val used = m.columns * m.tileWidth + (m.columns - 1) * m.gap + m.marginX * 2
            assertEquals("$w x $h at $size", m.width, used, 0.5f)
            assertTrue("$w x $h at $size: ${m.tileWidth}", m.tileWidth in 100f..170f)
        }
    }

    @Test fun `the grown card stays inside its row`() {
        for ((w, h) in screens) for (size in listOf(0.85f, 1f, 1.3f)) {
            val m = metrics(w, h, size)
            val grown = (m.posterHeight + 9f) * Card.FOCUS_SCALE
            assertTrue("$w x $h at $size", grown <= m.posterHeight + m.focusPad * 2 + 4f)
        }
    }

    @Test fun `automatic follows the system text size within reason`() {
        assertEquals(1.15f, Scale.factor(Prefs.Size.AUTO, 1.15f), 0f)
        assertEquals(1.3f, Scale.factor(Prefs.Size.AUTO, 2f), 0f)
        assertEquals(1f, Scale.factor(Prefs.Size.AUTO, 0f), 0f)
        assertEquals(1f, Scale.factor(Prefs.Size.NORMAL, 1.3f), 0f)
    }
}
