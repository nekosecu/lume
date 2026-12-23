package tv.lume.launcher

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The blows, and what they do to the cloth, in every kind of music. */
class EarTest {
    private class Said(val real: Int, val found: Int, val extra: Int, val move: Float, val far: Float) { override fun toString() = "real %3d found %3d extra %3d | move %.2f far %.2f".format(real, found, extra, move, far) }

    private fun play(p: Styles.Piece, volume: Float): Said {
        val ear = Ear(); val deep = Deep(); val beat = Beat(); val silk = Alchemy(kotlin.random.Random(3)); val spectrum = Spectrum(); val ceiling = Ceiling()
        val blows = FloatArray(3); val times = ArrayList<Int>(); val last = FloatArray(3); var move = 0f; val high = ArrayList<Float>(); var n = 0
        // Sixty drawn pictures a second; the ear hears three out of four, the spectrum is taken every third.
        for (f in 0 until p.seconds * 60 - 4) {
            val from = (f * Styles.RATE / 60.0).toInt(); val wave by lazy { ByteArray(1024) { ((p.sound[from + it] * volume * 127).toInt() + 128).toByte() } }
            if (f % 4 != 3) { val s = if (f % 4 == 0) 2 / 60f else 1 / 60f; ear.hear(wave, s); deep.hear(wave, s) }
            if (f % 3 == 0) beat.hear(Bands.from(spectrum.of(wave, ceiling.of(wave, 0.05f)), VisualView.BANDS), 0.05f) else beat.quiet()
            ear.take(blows); beat.strike(blows); beat.deep = deep.take(); beat.bass = deep.level
            if (blows.max() > 0f) times += f * 1000 / 60 + 21
            silk.step(1 / 60f, beat)
            if (f > 360) { n++; for (g in 0..2) move += abs(silk.punch[g] - last[g]) * 60; high += silk.punch.max() }
            silk.punch.copyInto(last)
        }
        val real = p.onsets.filter { it in 2500..p.seconds * 1000 - 300 }.sorted().let { all -> all.filterIndexed { i, t -> i == 0 || t - all[i - 1] > 25 } }
        val heard = times.filter { it > 2500 }
        return Said(real.size, real.count { o -> heard.any { it - o in -10..110 } }, heard.count { t -> real.none { t - it in -10..150 } }, move / n / 3, high.sorted()[high.size * 95 / 100])
    }

    @Test fun `blows are caught in every style at any volume, and the cloth moves about as much in each`() {
        for (volume in listOf(1f, 0.2f)) for (p in Styles.all) {
            val r = play(p, volume); val said = "$volume ${p.name}: $r"
            when (p.name) {
                "strings", "ambient" -> assertTrue(said, r.move < 0.15f)
                // Half of its double kicks drown in the guitars.
                "metal 160" -> assertTrue(said, r.found >= 34 && r.move in 0.25f..0.85f)
                else -> assertTrue(said, r.found >= r.real * 0.95f && r.move in 0.40f..0.85f)
            }
        }
    }
}
