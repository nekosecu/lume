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

    @Test fun `the beat is found and counted on in time, and there is none in strings`() {
        // Half or twice the written tempo is as good to nod to.
        for ((name, tempo) in listOf("techno 128" to 128f, "hip-hop 85" to 85f, "metal 160" to 160f, "rock 120" to 120f, "jazz 140" to 140f)) {
            val p = Styles.all.first { it.name == name }; val spectrum = Spectrum(); val ceiling = Ceiling(); val beat = Beat()
            for (wave in Styles.captures(p, 0.3f, false)) { beat.hear(Bands.from(spectrum.of(wave, ceiling.of(wave, 0.05f)), VisualView.BANDS), 0.05f); beat.pulse.step(0.05f) }
            val found = 60 / beat.pulse.period
            assertTrue("$name: $found, ${beat.pulse.steady}", beat.pulse.steady > (if (name == "metal 160") 0.25f else 0.5f) && listOf(0.5f, 1f, 2f).any { kotlin.math.abs(found / (tempo * it) - 1) < 0.03f })
            if (name == "techno 128" || name == "rock 120") {
                val off = (beat.pulse.turn % 1f).let { t -> val at = ((p.seconds * 20 - 3) * 0.05f + 0.021f) * tempo / 60 % 1f; kotlin.math.abs(t - at).let { minOf(it, 1 - it) } }
                assertTrue("$name is off by $off of a beat", off < 0.2f)
            }
        }
        val p = Styles.all.first { it.name == "strings" }; val spectrum = Spectrum(); val ceiling = Ceiling(); val beat = Beat()
        for (wave in Styles.captures(p, 0.3f, false)) { beat.hear(Bands.from(spectrum.of(wave, ceiling.of(wave, 0.05f)), VisualView.BANDS), 0.05f); beat.pulse.step(0.05f) }
        assertTrue("strings ${beat.pulse.steady}", beat.pulse.steady < 0.4f)
    }

    @Test fun `a voice holding a note is heard through drums and quick notes`() {
        val spectrum = Spectrum(); val ceiling = Ceiling(); val beat = Beat(); val voice = ArrayList<Float>()
        for (wave in Styles.captures(Styles.sung, 0.3f, false)) { beat.hear(Bands.from(spectrum.of(wave, ceiling.of(wave, 0.05f)), VisualView.BANDS), 0.05f); voice += beat.voice }
        fun over(from: Double, to: Double) = voice.subList((from * 20).toInt(), (to * 20).toInt()).average()
        val said = "before %.2f, held %.2f and %.2f, between %.2f".format(over(3.0, 8.0), over(9.0, 10.0), over(13.0, 14.0), over(11.2, 12.0))
        println("LAB $said")
        assertTrue(said, over(3.0, 8.0) < 0.15 && over(9.0, 10.0) > 0.5 && over(13.0, 14.0) > 0.5 && over(11.2, 12.0) < 0.3)
    }

    @Test fun `deep blows are felt over a bass that never stops, and there are none without a bass`() {
        fun blows(p: Styles.Piece, volume: Float): List<Int> { val deep = Deep(); return (0 until p.seconds * 45 - 3).mapNotNull { n ->
            val from = (n * Styles.RATE / 45.0).toInt()
            deep.hear(ByteArray(1024) { ((p.sound[from + it] * volume * 127).toInt() + 128).toByte() }, 1 / 45f)
            (n * 1000 / 45 + 21).takeIf { deep.take() > 0f && it > 3000 }
        }.let { all -> all.filterIndexed { i, t -> i == 0 || t - all[i - 1] > 170 } } }
        for (volume in listOf(1f, 0.1f)) {
            val heard = blows(Styles.deep, volume); val real = Styles.deep.onsets.filter { it in 3000..15800 }
            val found = real.count { o -> heard.any { it - o in -5..110 } }
            println("LAB deep $volume: ${real.size} real, $found found, ${heard.size} heard")
            assertTrue("$volume: ${real.size} real, $found found, ${heard.size} heard", found >= real.size - 1 && heard.size <= real.size + 4)
            for (name in listOf("strings", "piano")) println("LAB $name $volume " + blows(Styles.all.first { it.name == name }, volume).size)
            assertTrue(blows(Styles.all.first { it.name == "strings" }, volume).size <= 2)
        }
    }

    @Test fun `between two songs the silk rests, and it wakes gently with the next`() {
        val beat = Beat(); val silk = Alchemy(); val dt = 1 / 60f; val quiet = FloatArray(64)
        val loud = Array(20) { i -> FloatArray(64) { b -> if (i % 10 < 2) 0.9f else 0.25f + 0.1f * ((b + i) % 3) } }
        val last = FloatArray(3)
        /** The fastest push of any thread during so many seconds. */
        fun run(seconds: Float, sound: (Int) -> FloatArray): Float {
            var most = 0f
            for (n in 0 until (seconds * 60).toInt()) {
                if (n % 3 == 0) beat.hear(sound(n / 3), 3 * dt) else beat.quiet()
                silk.step(dt, beat)
                for (g in 0..2) { most = maxOf(most, kotlin.math.abs(silk.punch[g] - last[g]) / dt); last[g] = silk.punch[g] }
            }
            return most
        }
        run(12f) { loud[it % 20] }
        val within = run(4f) { loud[it % 20] }
        // A held breath before a drop is not the end of the song.
        run(0.8f) { quiet }
        val drop = run(2f) { loud[it % 20] }
        assertTrue("$drop against $within", drop > within * 0.7f)
        run(5f) { quiet }
        val wide = silk.wide
        run(1f) { quiet }
        assertTrue("it lies still", kotlin.math.abs(silk.wide - wide) < 0.05f)
        silk.song()
        val start = run(1f) { loud[it % 20] }
        assertTrue("$start against $within", start < within * 0.5f)
        run(6f) { loud[it % 20] }
        assertTrue("then it is awake again", run(2f) { loud[it % 20] } > within * 0.7f)
    }
}
