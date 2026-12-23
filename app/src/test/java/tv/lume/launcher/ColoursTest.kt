package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColoursTest {
    private val black = 0xFF101010.toInt(); private val white = 0xFFF4F1EA.toInt()
    /** So many parts of each colour, of a hundred. */
    private fun cover(vararg parts: Pair<Int, Int>) = parts.flatMap { (c, n) -> List(n * 20) { c } }.toIntArray()
    private fun hue(c: Int): Float {
        val r = (c shr 16 and 255) / 255f; val g = (c shr 8 and 255) / 255f; val b = (c and 255) / 255f
        val top = maxOf(r, g, b); val span = top - minOf(r, g, b)
        return if (span == 0f) 0f else ((when (top) { r -> (g - b) / span; g -> 2 + (b - r) / span; else -> 4 + (r - g) / span }) * 60).mod(360f)
    }
    private fun near(c: Int, want: Int) = kotlin.math.abs(hue(c) - want).let { minOf(it, 360 - it) } < 25

    @Test fun `the first colour is the picture's own, and stays what it is`() {
        val red = Colours.pick(cover(white to 80, 0xFFD3202A.toInt() to 20))[0]
        assertTrue("%06x".format(red), near(red, 355) && (red shr 8 and 255) < 90)
        assertTrue(near(Colours.pick(cover(black to 60, 0xFF1D7A3A.toInt() to 40))[0], 143))
    }

    @Test fun `a small bright thing is seen beside a large dull one`() {
        val three = Colours.pick(cover(0xFF7A6450.toInt() to 95, 0xFF2FB7A0.toInt() to 5))
        assertTrue(three.any { near(it, 170) })
    }

    @Test fun `a colour that runs into its neighbours doesn't hide the one across from it`() {
        val ends = listOf(0x1B2A8A, 0xE0318C, 0x19B8C9)
        val three = Colours.pick(IntArray(48 * 48) { i ->
            val t = (i % 48 + i / 48) / 47.001f; val k = t.toInt(); val f = t - k
            listOf(16, 8, 0).fold(0xFF) { o, s -> (o shl 8) or ((ends[k] shr s and 255) * (1 - f) + (ends[k + 1] shr s and 255) * f).toInt() }
        })
        assertTrue(three.joinToString { "%06x".format(it) }, three.any { near(it, 186) } && three.any { near(it, 329) })
    }

    @Test fun `pastels are colours too, and a grey picture gets moonlight`() {
        val soft = Colours.pick(cover(0xFFFFD1DC.toInt() to 50, 0xFFC9E4FF.toInt() to 50))
        assertTrue(soft.any { near(it, 345) } && soft.any { near(it, 212) })
        assertEquals(0xFF6E9BF5.toInt(), Colours.pick(cover(black to 50, white to 1, 0xFF808080.toInt() to 49))[0])
    }

    @Test fun `every colour can be seen on black and none is twice the same`() {
        for (c in listOf(0xFF1A2B55, 0xFF300010, 0xFF0A3A2A, 0xFFFFE900, 0xFF2B00FF).map(Long::toInt)) {
            val three = Colours.pick(cover(black to 40, c to 60))
            for (x in three) assertTrue("%06x".format(x), Tone.contrast(x, 0xFF shl 24) > 3)
            assertEquals(3, three.toSet().size)
        }
    }
}
