package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the neon is drawn from: lively in every kind of music, and never trembling. */
class ScoreTest {
    private class Said(val far: Float, val turns: Float, val loud: Float) { override fun toString() = "beat %.2f turns/s %.1f loud %.2f".format(far, turns, loud) }

    private fun play(p: Styles.Piece, volume: Float): Said {
        val ear = Ear(); val deep = Deep(); val beat = Beat(); val score = Score(); val spectrum = Spectrum(); val ceiling = Ceiling()
        val blows = FloatArray(3); var bands = FloatArray(VisualView.BANDS); val high = ArrayList<Float>(); var last = 0f; var way = 0f; var turns = 0; var loud = 0f
        for (f in 0 until p.seconds * 60 - 4) {
            val from = (f * Styles.RATE / 60.0).toInt(); val wave by lazy { ByteArray(1024) { ((p.sound[from + it] * volume * 127).toInt() + 128).toByte() } }
            if (f % 4 != 3) { val s = if (f % 4 == 0) 2 / 60f else 1 / 60f; ear.hear(wave, s); deep.hear(wave, s) }
            if (f % 3 == 0) { bands = Bands.from(spectrum.of(wave, ceiling.of(wave, 0.05f)), VisualView.BANDS); beat.hear(bands, 0.05f) } else beat.quiet()
            ear.take(blows); beat.strike(blows); beat.deep = deep.take(); beat.bass = deep.level
            score.step(1 / 60f, beat, bands)
            if (f > 360) { high += score.beat; val d = score.beat - last; if (d * way < 0 && kotlin.math.abs(d) > 0.002f) turns++; if (kotlin.math.abs(d) > 0.002f) way = d; loud += score.past(Score.LOUD, 0f) }
            last = score.beat
        }
        return Said(high.sorted()[high.size * 95 / 100], turns / (high.size / 60f), loud / high.size)
    }

    @Test fun `every style moves it and none makes it tremble`() {
        val wrong = ArrayList<String>()
        for (volume in listOf(1f, 0.2f)) for (p in Styles.all) {
            val r = play(p, volume); println("SCORE $volume ${p.name}: $r")
            val fine = r.turns < 9f && r.far < 1.2f && (p.name in listOf("strings", "ambient") || r.far > 0.30f)
            if (!fine) wrong += "$volume ${p.name}: $r"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `late pictures leave no dent in what is remembered`() {
        fun run(steps: List<Float>): Score { val s = Score(); val b = Beat(); var t = 0f; for (d in steps) { t += d; s.step(d, b, FloatArray(64)) }; return s }
        val even = run(List(240) { 1 / 60f }); val uneven = run(List(60) { listOf(1 / 60f, 1 / 60f, 1 / 30f) }.flatten())
        for (age in 1..80) assertEquals(even.past(Score.FLOW, age.toFloat()), uneven.past(Score.FLOW, age.toFloat()), 0.01f)
    }
}
