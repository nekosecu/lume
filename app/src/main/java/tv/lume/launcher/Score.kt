package tv.lume.launcher

import kotlin.math.exp

/**
 * What the music did in the last three seconds, thirty lines a second, for a picture that is drawn from it: along a thread
 * of [Neon] lies time, so a blow is seen running down it. Every value gets here through a spring at rest at once
 * (critically damped), so it follows the music and cannot tremble.
 *
 * A blow counts by how much it stands out, and the faster the piece, the shorter the answer to one blow and the more only
 * accents get through: a slow song still moves, and a storm of drums doesn't turn into shaking.
 */
class Score {
    private val lines = Array(ROWS) { FloatArray(WIDE) }; private var top = 0
    private val live = FloatArray(WIDE); private val was = FloatArray(WIDE)
    private var since = 0f
    private val at = FloatArray(SPRINGS); private val speed = FloatArray(SPRINGS)
    private var kick = 0f; private var rate = 1f; private var ago = 9f
    /** The strongest blow of the last seconds, and how long ago one like it was let through whole. */
    private var best = 0.4f; private var accent = 9f
    private var pitch = 0.5f; private var usual = 0.5f
    /** Low, middle and high right now. */
    val level = FloatArray(3)
    val beat get() = live[BEAT]

    private fun spring(k: Int, to: Float, stiff: Float, time: Float): Float {
        repeat(2) { speed[k] += ((to - at[k]) * stiff * stiff - 2 * stiff * speed[k]) * time / 2; at[k] += speed[k] * time / 2 }
        return at[k]
    }

    /** [strength]: a blow of 0 to 1 that fell just now, 0 for none. */
    private fun strike(strength: Float, time: Float) {
        ago += time; accent += time
        best = maxOf(strength, 0.4f, best - best * time / 6)
        if (strength > 0f) {
            rate += (1 / ago.coerceIn(0.08f, 2f) - rate) * 0.18f
            val calm = (2.6f / rate).coerceAtMost(1f)
            val chief = strength > 0.84f * best && accent > 0.32f
            if (chief) accent = 0f
            val much = if (chief) maxOf(calm, 0.75f) * (0.6f + 0.4f * strength) else strength * calm
            if (ago > 0.13f || much > kick) kick = maxOf(kick, much)
            ago = 0f
        } else if (ago > 1.5f) rate += (0.6f - rate) * time * 0.6f
        kick *= exp(-time * (1.9f * rate).coerceIn(2.6f, 7.5f))
    }

    fun step(seconds: Float, beat: Beat, bands: FloatArray) {
        val time = seconds.coerceIn(0.001f, 0.1f)
        val awake = if (beat.silence > 0.6f) 0f else 1f
        strike(maxOf(beat.deep, beat.hit[0], beat.hit[1] * 0.75f, beat.hit[2] * 0.62f), time)
        // Where the tune lies: the middle of the loudest notes, against where it has been lately.
        var sum = 0f; var place = 0f; val from = bands.size / 4; val to = bands.size * 23 / 32
        for (i in from until to) { val v = bands[i] * bands[i] * bands[i]; sum += v; place += v * (i - from) / (to - from) }
        if (sum > 0.12f) pitch += (place / sum - pitch) * (time * 7).coerceAtMost(1f)
        usual += (pitch - usual) * (time * 0.35f).coerceAtMost(1f)

        live.copyInto(was)
        level[0] = spring(0, awake * if (beat.bass >= 0f) beat.bass else beat.level[0], 7f, time)
        level[1] = spring(1, awake * beat.level[1], 6f, time)
        level[2] = spring(2, awake * beat.level[2], 7f, time)
        // How full the music is: against its own last minute, so a quiet verse folds the fans and a chorus opens them.
        val loud = spring(3, awake * (0.22f + 0.42f * beat.vigour + 0.16f * (beat.level[0] + beat.level[1] + beat.level[2]) / 3), 3f, time)
        live[LOUD] = loud
        live[BEAT] = spring(4, awake * kick * 1.7f, 11f, time).coerceAtLeast(0f)
        live[TUNE] = spring(5, awake * ((pitch - usual) * 6).coerceIn(-1f, 1f), 3.6f, time)
        live[FLOW] = (live[FLOW] + time * (0.07f + 1.15f * loud + 0.55f * live[BEAT]))
        for (k in 0 until 8) {
            val v = beat.tones[PARTS[k]]
            live[PART + k] = spring(6 + k, awake * v * (0.35f + 0.65f * v), if (k < 2) 8f else 6.5f, time).coerceAtLeast(0f)
        }
        // A held voice lifts the two middle players for as long as it is held.
        val sung = spring(14, awake * beat.voice, 5f, time)
        live[LIFT] = live[PART]
        live[LIFT + 1] = maxOf(0.6f * level[1] + 0.6f * live[PART + 2], 1.1f * sung)
        live[LIFT + 2] = level[0]
        live[LIFT + 3] = maxOf(0.6f * level[1] + 0.6f * live[PART + 5], 0.9f * sung)
        live[LIFT + 4] = live[PART + 6]

        // A line is written for its exact moment, not for the nearest picture: late pictures would leave dents in the threads.
        since += time
        while (since >= EACH) {
            since -= EACH
            val share = (1 - since / time).coerceIn(0f, 1f)
            top = (top + ROWS - 1) % ROWS
            for (i in 0 until WIDE) lines[top][i] = was[i] + (live[i] - was[i]) * share
        }
    }

    private fun line(n: Int, what: Int) = if (n == 0) live[what] else lines[(top + n - 1) % ROWS][what]

    /** [what] as it was [age] lines ago. */
    fun past(what: Int, age: Float): Float {
        val now = since / EACH
        val x = (if (age < now) age / now.coerceAtLeast(1e-3f) else age - now + 1).coerceIn(0f, ROWS - 1f)
        val i = x.toInt().coerceAtMost(ROWS - 1); val f = x - i
        val straight = line(i, what) + (line(i + 1, what) - line(i, what)) * f
        if (x <= 1f) return straight
        val y = (x + 0.5f).toInt().coerceIn(1, ROWS - 1); val g = x - y
        val round = line(y - 1, what) * 0.5f * (0.5f - g) * (0.5f - g) + line(y, what) * (0.75f - g * g) + line(y + 1, what) * 0.5f * (0.5f + g) * (0.5f + g)
        val s = ((x - 1) / 1.5f).coerceAtMost(1f)
        return straight + (round - straight) * s * s * (3 - 2 * s)
    }

    companion object {
        const val LOUD = 0; const val BEAT = 1; const val TUNE = 2; const val FLOW = 3; const val LIFT = 4; const val PART = 9
        private const val WIDE = 17; private const val SPRINGS = 15
        private const val EACH = 1 / 30f
        const val ROWS = 96
        private val PARTS = intArrayOf(1, 3, 5, 7, 8, 9, 11, 13)
    }
}
