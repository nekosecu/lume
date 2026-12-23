package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanceTest {
    @Test fun `every bundle keeps going to new places without a jump, in quiet music and in loud`() {
        for (push in listOf(0f, 0.5f, 1f)) for (seed in 1..20) {
            val d = Dance(kotlin.random.Random(seed)); val turns = IntArray(Dance.MANY); val way = FloatArray(Dance.MANY) { 1f }; val heights = HashSet<Float>()
            repeat(60 * 300) {
                val was = d.bundles.map { it.to.copyOf() }
                d.step(1 / 60f, push, 0f)
                d.bundles.forEachIndexed { k, b ->
                    // A new course sets out exactly from where the last one ended.
                    if (b.way < way[k]) { turns[k]++; assertEquals(1f, way[k], 0f); assertTrue(was[k].contentEquals(b.from)); heights += b.to[0] } else assertTrue(was[k].contentEquals(b.to))
                    way[k] = b.way
                    assertTrue(b.to[0] in -0.7f..0.7f && b.to[2] * b.to[3] < 0.5f)   // on the screen, and never steep
                }
            }
            assertTrue("$push: ${turns.toList()}", turns.all { it in 8..45 }); assertTrue(heights.size > turns.sum() * 0.9f)
        }
    }
}
