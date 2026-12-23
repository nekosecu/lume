package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlin.math.sin

class BandsTest {
    @Test fun `silence is flat and one note lights one place`() {
        val spectrum = Spectrum()
        assertTrue(Bands.from(spectrum.of(ByteArray(1024) { -128 }), 48).all { it == 0f })
        val places = listOf(2, 10, 60, 300).map { bin -> Bands.from(spectrum.of(ByteArray(1024) { (128 + 127 * sin(it * 6.283185 * bin / 1024)).toInt().toByte() }), 48).let { b -> b.indices.maxBy { b[it] }.also { i -> assertTrue("${b[i]}", b[i] > 0.9f) } } }
        assertEquals("higher notes are further right", places.sorted().distinct(), places)
        assertTrue(places.first() < 6 && places.last() > 40)
    }
    @Test fun `any size and any data stays within bounds`() {
        for (size in listOf(128, 256, 1024)) assertTrue(Bands.from(Spectrum().of(ByteArray(size) { if (it % 7 < 3) 127 else -128 }), 48).all { it in 0f..1f })
        for (t in 0..200) assertTrue(Bands.calm(t / 3f, 48).all { it in 0f..1f })
    }

    /** Twenty pictures a second, as the stick gives them: blows that ring out over a steady bed. */
    private fun play(perSecond: Double, loud: Float, seconds: Int = 20, bed: Float = 0.25f): Pair<Beat, Int> {
        val beat = Beat(); var hits = 0; var last = -1; var ring = 0f
        for (n in 0 until seconds * 20) {
            val blow = (n / 20.0 * perSecond).toInt()
            ring = if (blow != last) 1f else ring * 0.45f
            last = blow
            beat.hear(FloatArray(64) { i -> (bed + (if (i < 10) 0.6f * ring else 0f) + 0.01f * ((i * 7 + n * 13) % 5)) * loud }, 0.05f)
            if (n >= 100 && beat.hit[0] > 0f) hits++
        }
        return beat to hits
    }

    @Test fun `every blow is heard once, slow or fast, quiet or loud`() {
        for (perSecond in listOf(1.0, 2.0, 4.0, 6.0)) for (loud in listOf(0.2f, 0.5f, 1f)) {
            val (_, hits) = play(perSecond, loud); val real = perSecond * 15
            assertTrue("$perSecond a second at $loud: $hits of $real", hits in (real * 0.85).toInt()..(real * 1.1).toInt() + 1)
        }
    }
    @Test fun `a steady sound and silence have no blows, and only crowded music is a rush`() {
        val steady = Beat(); var hits = 0
        repeat(400) { n -> steady.hear(FloatArray(64) { 0.5f + 0.008f * sin(n * 0.9f + it) }, 0.05f); hits += steady.hit.count { it > 0 } }
        repeat(400) { steady.hear(FloatArray(64), 0.05f); hits += steady.hit.count { it > 0 } }
        assertEquals(0, hits); assertEquals(0f, steady.rush, 0f)
        assertTrue(play(2.0, 1f).first.rush < 0.1f)
        val roll = Beat()
        repeat(200) { n -> roll.hear(FloatArray(64) { i -> val g = if (i < 10) 0 else if (i < 32) 1 else 2; if ((n + g) % 3 == 0) 0.9f else 0.35f }, 0.05f) }
        assertTrue("rush ${roll.rush}", roll.rush > 0.8f)
    }
    @Test fun `the outline of a sound is smooth and within bounds, and silence has none`() {
        assertTrue(Bands.shape(ByteArray(1024) { -128 }, 16).all { it == 0f })
        for (size in listOf(128, 1024)) for (loud in listOf(6, 120)) {
            val s = Bands.shape(ByteArray(size) { (128 + loud * sin(it * 6.2832 * 2 / size)).toInt().toByte() }, 16)
            assertEquals(16, s.size); assertEquals(1f, s.maxOf { kotlin.math.abs(it) }, 0.001f); assertTrue((1..15).all { kotlin.math.abs(s[it] - s[it - 1]) < 0.9f })
        }
    }

    /** A pad swelling over eight seconds, drums on the beat, hats in between: each alone, then together. */
    private fun layers(pad: Boolean, drums: Boolean, hats: Boolean): Map<String, List<Float>> {
        val beat = Beat(); val out = mapOf("bed" to ArrayList<Float>(), "rattle" to ArrayList(), "glide" to ArrayList(), "hits" to ArrayList<Float>()); val dice = java.util.Random(3); var ring = 0f
        for (n in 0 until 900) {
            ring = if (n % 10 == 0) 1f else ring * 0.4f
            val swell = 0.5f + 0.5f * sin(n / 20f * 0.785f)
            beat.hear(FloatArray(64) { i ->
                var v = 0.05f
                if (pad && i in 12..30) v += 0.45f * swell
                if (drums && i < 10) v += 0.6f * ring
                if (hats && i >= 32) v += 0.35f * dice.nextFloat()
                v.coerceAtMost(1f)
            }, 0.05f)
            if (n > 300) { out.getValue("bed") += beat.bed[1]; out.getValue("rattle") += beat.rattle; out.getValue("glide") += beat.glide; out.getValue("hits") += beat.hit[0] }
        }
        return out
    }
    @Test fun `held notes, drums and rattle are told apart, alone and together`() {
        fun List<Float>.reach() = max() - min()
        val pad = layers(true, false, false); val drums = layers(false, true, false); val all = layers(true, true, true)
        assertTrue("a pad swells", pad.getValue("bed").reach() > 0.5f); assertEquals("and has no blows", 0, pad.getValue("hits").count { it > 0 })
        assertTrue("a pad doesn't rattle", pad.getValue("rattle").average() < 0.3)
        assertTrue("drums are no pad", drums.getValue("bed").max() < 0.2f); assertTrue(drums.getValue("hits").count { it > 0 } in 55..65)
        assertTrue("together the pad is still heard", all.getValue("bed").reach() > 0.5f); assertTrue(all.getValue("hits").count { it > 0 } in 52..68)
        assertTrue("and so is the rattle", all.getValue("rattle").average() > pad.getValue("rattle").average() + 0.15)
        assertTrue(all.getValue("glide").average() > drums.getValue("glide").average())
    }

    @Test fun `quiet recordings are lifted and loud ones left alone`() {
        fun settle(v: Float) = Gain().let { g -> var x = 1f; repeat(600) { x = g.next(FloatArray(64) { v }, 0.05f) }; x * v }
        assertEquals(0.92f, settle(0.45f), 0.02f); assertEquals(0.92f, settle(0.9f), 0.02f); assertTrue(settle(0.1f) < 0.3f)
    }

    @Test fun `long pictures, as at the start, don't throw the threads off the screen`() {
        for (step in listOf(0.004f, 0.016f, 0.033f, 0.06f, 0.1f)) {
            val a = Alchemy(kotlin.random.Random(5)); val beat = Beat()
            repeat(600) {
                beat.hear(FloatArray(64) { i -> if ((it + i / 22) % 4 == 0) 0.95f else 0.2f }, step.coerceAtLeast(0.05f)); a.step(step, beat)
                for (v in a.punch + a.flash + a.sound) assertTrue("$v at $step", v in -0.2f..1.3f)
                assertTrue(a.blows.all { b -> b in -1.01f..1.01f }); assertTrue(a.flow.all { f -> kotlin.math.abs(f) < 0.02f })
            }
        }
    }

    @Test fun `alchemy goes through every mood and never jumps, even in a drum roll`() {
        val a = Alchemy(kotlin.random.Random(7)); val seen = HashSet<Int>(); var before: FloatArray? = null; val beat = Beat()
        val out = java.nio.FloatBuffer.allocate(Alchemy.LIGHTS * Alchemy.EACH); var most = 0; var bursts = 0; var crowd = 0; var lastBurst = -9999; val outline = FloatArray(16) { sin(it.toFloat()) }
        repeat(60 * 60 * 15) {
            if (it % 4001 == 0 || it % 4001 == 200) a.move(1)
            val fast = it / 7200 % 2 == 1
            if (it % 3 == 0) beat.hear(FloatArray(64) { i -> if ((it / 3 + (if (i < 10) 0 else if (i < 32) 1 else 2)) % (if (fast) 3 else 20) == 0) 0.9f else 0.3f }, 0.05f) else beat.quiet()
            val stood = a.punch.copyOf(); a.step(1 / 60f, beat, it in 20000..24000, outline)
            // No jerks: what blows do to the cloth takes several pictures to build up.
            assertTrue((0..2).all { g -> kotlin.math.abs(a.punch[g] - stood[g]) < 0.14f })
            val lit = a.lights(out); most = maxOf(most, lit)
            if (lit - crowd >= 6) { assertTrue("bursts keep their distance", it - lastBurst > 60 * 6); bursts++; lastBurst = it }
            crowd = lit
            val now = a.now + a.flow + a.air.map { v -> v / 6 }.toFloatArray() + floatArrayOf(a.rest) + (a.sound + a.blows.map { v -> v * 0.13f }.toFloatArray() + a.punch.map { v -> v * 0.085f }.toFloatArray()).map { v -> v / 2 }.toFloatArray()
            before?.let { b -> assertTrue(now.indices.all { i -> kotlin.math.abs(now[i] - b[i]) < 0.03f }) }
            before = now; seen += a.mood
        }
        assertTrue(seen.size == a.count); assertTrue("$most lights", most in 10..Alchemy.LIGHTS); assertTrue("$bursts bursts in 15 minutes", bursts in 45..130)
    }
}
