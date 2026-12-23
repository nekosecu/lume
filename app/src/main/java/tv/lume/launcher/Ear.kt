package tv.lume.launcher

/**
 * Finds the blows, some fifty times a second. The ways are well-known ones, kept small enough for a TV stick:
 * a rise is counted only above the neighbouring notes of a moment ago, so a sliding or trembling voice is no drum
 * (Böck and Widmer's SuperFlux), and only above what has been lying there for the last tenth of a second, so held notes are
 * told from struck ones (the median filter of Fitzgerald's harmonic and percussive split). A blow is then measured against
 * the other blows of the last seconds, not against the single loudest: one crash doesn't silence the beats after it, and
 * after a quiet passage a faint tick isn't taken for a drum.
 */
class Ear {
    private val spectrum = Spectrum(); private val ceiling = Ceiling()
    private val n = VisualView.BANDS
    private val past = Array(LONG) { FloatArray(n) }; private var at = 0; private var seen = 0
    private val sorted = FloatArray(LONG); private val over = FloatArray(n)
    private val rise = FloatArray(3); private val one = FloatArray(3); private val two = FloatArray(3)
    private val usual = FloatArray(3); private val rest = FloatArray(3)
    private val sizes = Array(3) { FloatArray(KEEP) }; private val ages = Array(3) { FloatArray(KEEP) { 99f } }; private val next = IntArray(3)
    private val order = FloatArray(KEEP)
    /** What a good strong blow measures in this music: low, middle, high. */
    val strong = FloatArray(3) { FULL }
    private val blows = FloatArray(3)

    /** The strongest blow in each since the last call, 0 for none. */
    @Synchronized fun take(into: FloatArray) { blows.copyInto(into); blows.fill(0f) }

    fun hear(wave: ByteArray, seconds: Float) = bands(Bands.from(spectrum.of(wave, ceiling.of(wave, seconds)), n), seconds)

    fun bands(now: FloatArray, seconds: Float) {
        if (seen >= LONG) {
            val before = past[(at - 2 + LONG) % LONG]
            for (i in 0 until n) {
                for (k in 0 until LONG) { val v = past[k][i]; var j = k; while (j > 0 && sorted[j - 1] > v) { sorted[j] = sorted[j - 1]; j-- }; sorted[j] = v }
                val was = maxOf(before[i], before[maxOf(i - 1, 0)], before[minOf(i + 1, n - 1)])
                over[i] = minOf(now[i] - was, now[i] - sorted[LONG / 2]).coerceAtLeast(0f)
            }
            var most = 0f
            for (g in 0..2) {
                val from = EDGES[g] * n / 64; val to = EDGES[g + 1] * n / 64; var sum = 0f
                for (i in from until to) sum += over[i]
                two[g] = one[g]; one[g] = rise[g]; rise[g] = sum / (to - from)
                if (one[g] > most) most = one[g]
            }
            for (g in 0..2) {
                rest[g] -= seconds
                for (k in 0 until KEEP) ages[g][k] += seconds
                val v = one[g]
                // The picture before this one was the top of a rise.
                if (v >= rise[g] && v > two[g] && v > LEAST && v > usual[g] * 1.8f && v > strong[g] * 0.28f && v >= most * 0.55f && rest[g] <= 0f) {
                    rest[g] = 0.075f
                    sizes[g][next[g]] = v; ages[g][next[g]] = 0f; next[g] = (next[g] + 1) % KEEP
                    val strength = (0.85f * v / strong[g]).coerceIn(0.2f, 1f)
                    synchronized(this) { blows[g] = maxOf(blows[g], strength) }
                }
                usual[g] += (v - usual[g]) * (seconds / 1.5f).coerceAtMost(1f)
                var many = 0
                for (k in 0 until KEEP) if (ages[g][k] < 12f) { val s = sizes[g][k]; var j = many++; while (j > 0 && order[j - 1] > s) { order[j] = order[j - 1]; j-- }; order[j] = s }
                // Three blows out of four are smaller than a strong one.
                val to = if (many < 4) maxOf(FULL, if (many > 0) order[many - 1] else 0f) else order[many * 3 / 4].coerceAtLeast(FULL * 0.6f)
                strong[g] += (to - strong[g]) * (seconds * if (to > strong[g]) 2f else 0.6f).coerceAtMost(1f)
            }
        }
        now.copyInto(past[at]); at = (at + 1) % LONG; seen++
    }

    fun forget() { seen = 0; synchronized(this) { blows.fill(0f) }; rise.fill(0f); one.fill(0f); two.fill(0f); usual.fill(0f); strong.fill(FULL); for (a in ages) a.fill(99f); ceiling.forget() }

    private companion object {
        const val LONG = 7; const val KEEP = 48; const val LEAST = 0.03f; const val FULL = 0.12f
        val EDGES = intArrayOf(0, 10, 32, 64)
    }
}
