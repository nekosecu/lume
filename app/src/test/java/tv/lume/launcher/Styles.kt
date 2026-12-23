package tv.lume.launcher

import java.util.Random
import kotlin.math.*

/** Short made-up pieces in very different styles, and the way Android's Visualizer hands sound over. */
object Styles {
    const val RATE = 48000
    class Piece(val name: String, val seconds: Int, val drums: Boolean) {
        val sound = FloatArray(seconds * RATE); val onsets = java.util.TreeSet<Int>()  // in milliseconds
        val dice = Random(name.hashCode().toLong())
        fun add(at: Double, long: Double, loud: Double, mark: Boolean = true, wave: (Double) -> Double) {
            val from = (at * RATE).toInt(); val n = (long * RATE).toInt()
            for (i in 0 until n) { val k = from + i; if (k in sound.indices) sound[k] += (loud * wave(i.toDouble() / RATE)).toFloat() }
            if (mark && at < seconds) onsets += (at * 1000).toInt()
        }
        fun kick(at: Double, v: Double = 0.9, ring: Double = 9.0, mark: Boolean = true) = add(at, 0.5, v, mark) { t -> sin(2 * PI * (48 * t + 5.5 * (1 - exp(-t * 28)))) * exp(-t * ring) }
        fun snare(at: Double, v: Double = 0.6) = add(at, 0.3, v) { t -> (0.6 * (2 * dice.nextDouble() - 1) + 0.5 * sin(2 * PI * 190 * t)) * exp(-t * 18) }
        fun hat(at: Double, v: Double = 0.2, ring: Double = 45.0, mark: Boolean = false) { var last = 0.0; add(at, 0.15, v, mark) { t -> val w = 2 * dice.nextDouble() - 1; (w - last).also { last = w } * exp(-t * ring) } }
        fun note(at: Double, hz: Double, long: Double, v: Double, attack: Double = 0.004, fade: Double = 2.5, tones: Int = 6, mark: Boolean = true) =
            add(at, long, v, mark) { t -> var s = 0.0; for (h in 1..tones) s += sin(2 * PI * hz * h * t) * exp(-t * fade * (0.6 + 0.4 * h)) / h; s * min(1.0, t / attack) * min(1.0, (long - t) / 0.03) }
    }
    private fun hz(n: Int) = 440 * 2.0.pow((n - 69) / 12.0)
    private fun piece(name: String, drums: Boolean = true, seconds: Int = 16, fill: Piece.() -> Unit) = Piece(name, seconds, drums).apply(fill).also { p ->
        val top = p.sound.maxOf { abs(it) }; for (i in p.sound.indices) p.sound[i] = p.sound[i] / top * 0.95f
    }
    private inline fun Piece.each(step: Double, from: Double = 0.0, act: (Double, Int) -> Unit) { var i = 0; while (from + i * step < seconds) { act(from + i * step, i); i++ } }

    val all: List<Piece> by lazy { listOf(
        piece("techno 128") { val b = 60 / 128.0; each(b) { t, _ -> kick(t) }; each(b, b / 2) { t, _ -> hat(t, 0.25, 25.0) }; each(b / 4) { t, i -> note(t, hz(33 + i % 3), 0.1, 0.18, tones = 5, mark = false) } },
        piece("hip-hop 85") { val b = 60 / 85.0; each(b * 4) { t, _ -> kick(t, 1.0, 2.2); snare(t + b); kick(t + 2.5 * b, 0.9, 2.2); snare(t + 3 * b) }; each(b / 2) { t, _ -> hat(t) }; each(b * 4) { t, _ -> for (n in listOf(57, 60, 64)) note(t, hz(n), b * 4, 0.10, 0.05, 0.4, mark = false) } },
        piece("breakcore 190") { val b = 60 / 190.0; each(b / 2) { t, i -> when ((i * 7 + i / 8) % 5) { 0, 3 -> kick(t, 0.9, 22.0); 1, 4 -> snare(t, 0.6); else -> hat(t, 0.3) } }; each(b * 8) { t, i -> note(t, hz(45 + i % 4), b * 8, 0.12, 0.3, 0.1, mark = false) } },
        piece("metal 160") { val b = 60 / 160.0; each(b / 2) { t, _ -> kick(t, 0.45, 25.0) }; each(b * 2, b) { t, _ -> snare(t, 0.7) }; each(b * 2) { t, i -> val f = hz(40 + (i * 3) % 7); add(t, b * 2, 0.55, false) { x -> tanh(6 * (sin(2 * PI * f * x) + sin(2 * PI * f * 1.5 * x))) + 0.25 * (dice.nextDouble() - 0.5) } } },
        piece("rock 120") { val b = 0.5; each(b * 2) { t, _ -> kick(t, 0.8, 14.0); snare(t + b, 0.7) }; each(b / 2) { t, _ -> hat(t, 0.18) }; each(b * 4) { t, i -> for (n in listOf(0, 7, 12)) note(t, hz(40 + i % 5 + n), b * 4, 0.16, 0.01, 0.5, 10, false) } },
        piece("jazz 140") { val b = 60 / 140.0; each(b) { t, i -> hat(t, 0.16, 14.0); if (i % 2 == 1) hat(t + b * 0.66, 0.10, 14.0); note(t, hz(36 + (i * 5) % 12), b * 0.9, 0.5, 0.008, 5.0, 4) } ; each(b * 3) { t, i -> for (n in listOf(60, 64, 67, 71)) note(t + b * 0.66, hz(n + i % 3), 0.3, 0.09, fade = 6.0, mark = false) } },
        piece("piano", false) { each(0.4) { t, i -> note(t, hz(intArrayOf(48, 60, 64, 67, 72, 67, 64, 60)[i % 8] + i / 8 % 3), 1.6, 0.4, 0.004, 2.2, 7) } },
        piece("guitar and voice", false) { each(0.5) { t, i -> for (n in 0..3) note(t + n * 0.012, hz(40 + n * 5 + i / 8 % 4), 0.9, 0.22, 0.002, 3.5, 8, n == 0) }; each(2.0, 0.25) { t, i -> val f = hz(57 + i % 5); add(t, 1.6, 0.35, false) { x -> var s = 0.0; for (h in 1..8) s += sin(2 * PI * f * h * x + 2.2 * h * sin(2 * PI * 5 * x) * 0.1) / h; s * min(1.0, x / 0.15) * min(1.0, (1.6 - x) / 0.2) } } },
        piece("strings", false, 24) { each(3.0) { t, i -> for (n in listOf(43, 55, 59, 62, 67)) note(t, hz(n + intArrayOf(0, 5, 7, 2)[i % 4]), 3.6, 0.2 * (1 + 0.8 * sin(i * 0.9)), 0.9, 0.05, 9, false) } },
        piece("ambient", false, 24) { each(6.0) { t, i -> for (n in listOf(36, 48, 55, 60)) note(t, hz(n + i % 3 * 2), 8.0, 0.2, 2.5, 0.02, 4, false) } },
    ) }

    /** A bass that hums on under everything and, as usual today, makes way for a moment for the kick that falls every 0.7 seconds. */
    val deep: Piece by lazy { piece("deep") { add(0.0, 16.0, 0.20, false) { t -> sin(2 * PI * 49 * t) * (1 - exp(-(t % 0.7) * 9)) }; each(0.7) { t, _ -> kick(t, 0.8, 12.0) }; each(0.175) { t, i -> note(t, hz(60 + (i * 5) % 12), 0.15, 0.15, mark = false) } } }

    /** Drums and quick notes throughout; from the eighth second a voice holds a trembling note for two seconds, then rests for two. */
    val sung: Piece by lazy { piece("sung") { val b = 0.5; each(b) { t, i -> if (i % 2 == 0) kick(t, 0.6, 14.0) else snare(t, 0.4) }; each(b / 4) { t, i -> note(t, hz(60 + (i * 5) % 12), 0.11, 0.14, tones = 4, mark = false) }
        each(4.0, 8.0) { t, i -> val f = hz(64 + i * 3); add(t, 2.0, 0.40, false) { x -> var s = 0.0; for (h in 1..6) s += sin(2 * PI * f * h * x + 1.2 * h * sin(2 * PI * 5.5 * x) * 0.2) / h; s * min(1.0, x / 0.12) * min(1.0, (2.0 - x) / 0.15) } } } }

    /** Twenty times a second, the last 1024 samples in eight bits, each stretch lifted by whole powers of two if quiet. */
    fun captures(p: Piece, volume: Float = 1f, lifted: Boolean = true): List<ByteArray> = (0 until p.seconds * 20 - 2).map { n ->
        val from = n * RATE / 20
        ByteArray(1024).also { out -> for (part in 0 until 2) {
            var most = 0f; for (i in 0 until 512) most = max(most, abs(p.sound[from + part * 512 + i] * volume))
            val lift = if (most <= 0f || !lifted) 1f else 2f.pow(floor(log2(1 / most)).coerceIn(0f, 14f))
            for (i in 0 until 512) out[part * 512 + i] = ((p.sound[from + part * 512 + i] * volume * lift * 127).roundToInt() + 128).coerceIn(0, 255).toByte()
        } }
    }

    /** What Android's own spectrum makes of that: eight bits a number, and what does not fit is halved until it does. */
    fun spectrum(wave: ByteArray): ByteArray {
        val n = wave.size; val re = DoubleArray(n) { ((wave[it].toInt() and 255) - 128).toDouble() }; val im = DoubleArray(n)
        var j = 0; for (i in 1 until n) { var b = n shr 1; while (j and b != 0) { j = j xor b; b = b shr 1 }; j = j or b; if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t } }
        var s = 2; while (s <= n) { for (k in 0 until n step s) for (q in 0 until s / 2) { val a = -2 * PI * q / s; val c = cos(a); val d = sin(a); val x = re[k + q + s / 2] * c - im[k + q + s / 2] * d; val y = re[k + q + s / 2] * d + im[k + q + s / 2] * c; re[k + q + s / 2] = re[k + q] - x; im[k + q + s / 2] = im[k + q] - y; re[k + q] += x; im[k + q] += y }; s *= 2 }
        fun fit(v: Double): Byte { var t = (v / n * 8).toInt(); while (t > 127 || t < -128) t = t shr 1; return t.toByte() }
        return ByteArray(n) { i -> if (i == 0) fit(re[0]) else if (i == 1) fit(re[n / 2]) else if (i % 2 == 0) fit(re[i / 2]) else fit(im[i / 2]) }
    }

    class Report(val name: String, val real: Int, val found: Int, val extra: Int, val swing: Float, val bed: Float, val busy: Float, val jerk: Float) {
        override fun toString() = "%-18s real %3d found %3d extra %3d | swing %.2f bed %.2f busy %.2f jerk %.3f".format(name, real, found, extra, swing, bed, busy, jerk)
    }
    fun listen(p: Piece, volume: Float, lifted: Boolean = true, bands: (ByteArray) -> FloatArray): Report {
        val beat = Beat(); val a = Alchemy(kotlin.random.Random(1)); val times = ArrayList<Int>(); val start = 5000
        val punch = ArrayList<Float>(); val bed = ArrayList<Float>(); var busy = 0f; var jerk = 0f; var pictures = 0; val stood = FloatArray(3)
        captures(p, volume, lifted).forEachIndexed { n, wave ->
            beat.hear(bands(wave), 0.05f)
            val at = n * 50 + 21
            if (at > start && beat.hit.any { it > 0 }) times += at
            repeat(3) { a.step(1 / 60f, beat); beat.quiet()
                for (g in 0..2) { jerk = max(jerk, abs(a.punch[g] - stood[g])); stood[g] = a.punch[g] }
                if (at > start) { punch += a.punch.max(); bed += a.sound.max(); busy += a.blows.count { v -> abs(v) > 0.15f }; pictures++ } }
        }
        val left = times.toMutableList(); var found = 0
        val real = p.onsets.filter { it > start && it < p.seconds * 1000 - 200 }
        for (o in real) left.firstOrNull { it - o in -5..110 }?.let { found++; left -= it }
        val low = punch.sorted()
        return Report(p.name, real.size, found, left.size, low[(low.size * 0.95).toInt()], bed.max() - bed.min(), busy / pictures, jerk)
    }
}
