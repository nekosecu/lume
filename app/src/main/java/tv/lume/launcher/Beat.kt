package tv.lume.launcher

/**
 * Hears the blows in music of any loudness and any tempo.
 *
 * Low, middle and high notes are each compared with how loud and how quiet they themselves have been in the last seconds,
 * and a rise counts as a blow when it stands out among the other rises. So in very fast music every blow is still one of
 * its own. But it must also be a rise worth the name: strings and pads, where nothing is struck, stay without blows, and
 * [struck] tells that this is such music, to be followed by its swells instead.
 *
 * Music is several things at once, and they are told apart by how they behave in time: what lies still under the drums is
 * the [bed], with its slow changes of tone in [drift] and [glide]; what jumps is a blow, in [hit]; what never stops
 * trembling up high is the [rattle] of hats and shakers.
 */
class Beat {
    /** Where low, middle and high stand between their recent quietest and loudest, 0 to 1. */
    val level = FloatArray(3)
    /** How strong a blow just fell in each, 0 for none. */
    val hit = FloatArray(3)
    /** How crowded the music is: 0 for a few blows a second or none, 1 for a drum roll. */
    var rush = 0f; private set
    /** 1 while there are clear blows, falling to 0 within some seconds of music that has none. */
    var struck = 0f; private set
    /** The held notes under the drums, low, middle and high, each within its own recent range, 0 to 1. */
    val bed = FloatArray(3)
    /** Where the held notes have moved: -1 darker than of late, 1 brighter. */
    var drift = 0f; private set
    /** How much the held notes are changing right now, 0 to 1. */
    var glide = 0f; private set
    var rattle = 0f; private set

    private var floor = FloatArray(0); private var slow = FloatArray(0); private var last = FloatArray(0)
    private val high = FloatArray(3); private val low = FloatArray(3) { 1f }
    private var centre = 0.5f; private var spread = 0.02f; 
    private val glides = Reach(0.05f); private val rattles = Reach(0.05f)
    private val coarse = FloatArray(8)

    private val top = FloatArray(3); private val bottom = FloatArray(3) { 1f }
    private var past = FloatArray(0); private var older = FloatArray(0)
    private val usual = FloatArray(3); private val best = FloatArray(3)
    private val rest = FloatArray(3); private val rise = FloatArray(3)
    private var rate = 0f
    private var ago = 1f
    private var fresh = true

    /** One new picture of the sound; [seconds] since the last one. */
    fun hear(bands: FloatArray, seconds: Float) {
        val edges = intArrayOf(0, bands.size / 6, bands.size / 2, bands.size)
        if (past.size != bands.size) { past = FloatArray(bands.size); older = FloatArray(bands.size) }
        layers(bands, edges, seconds)
        var most = 0f
        for (g in 0..2) {
            var sum = 0f
            for (i in edges[g] until edges[g + 1]) sum += bands[i]
            val now = sum / (edges[g + 1] - edges[g])
            val slow = (seconds / 8f).coerceAtMost(1f)
            top[g] = if (now > top[g]) now else top[g] + (now - top[g]) * slow
            bottom[g] = if (now < bottom[g]) now else bottom[g] + (now - bottom[g]) * slow
            level[g] = ((now - bottom[g]) / (top[g] - bottom[g]).coerceAtLeast(0.06f)).coerceIn(0f, 1f)

            // Each band against the louder of its last two pictures and of its neighbours there: a singer's vibrato and two
            // strings beating against each other wander between bands, only a new sound rises above all of that.
            var up = 0f
            if (!fresh) for (i in edges[g] until edges[g + 1]) {
                var was = maxOf(past[i], older[i])
                if (i > edges[g]) was = maxOf(was, past[i - 1])
                if (i < edges[g + 1] - 1) was = maxOf(was, past[i + 1])
                if (bands[i] > was) up += bands[i] - was
            }
            rise[g] = up / (edges[g + 1] - edges[g])
            if (rise[g] > most) most = rise[g]
        }
        // A drum sounds in all three at once; it belongs to the one it lifts the most, and is one blow, not three.
        var blow = false
        for (g in 0..2) {
            val rise = rise[g]
            rest[g] -= seconds
            hit[g] = 0f
            if (rise > LEAST && rise >= most * 0.7f && rise > usual[g] * 1.5f && rise > best[g] * 0.35f && rest[g] <= 0f) {
                best[g] = maxOf(best[g], rise)
                hit[g] = (rise / best[g].coerceAtLeast(FULL)).coerceIn(0.3f, 1f)
                rest[g] = 0.07f
                blow = true
            }
            usual[g] += (rise - usual[g]) * (seconds / 2.5f).coerceAtMost(1f)
            best[g] -= best[g] * (seconds / 6f).coerceAtMost(1f)
        }
        val spare = older; older = past; past = spare; bands.copyInto(past)
        if (fresh) past.copyInto(older)
        struck = maxOf(struck - struck * (seconds / 3f).coerceAtMost(1f), hit.max())
        fresh = false
        // A drum may spread over two pictures.
        ago += seconds
        if (blow && ago > 0.075f) ago = 0f else blow = false
        rate += ((if (blow) 1 / seconds.coerceAtLeast(0.01f) else 0f) - rate) * (seconds / 2.5f).coerceAtMost(1f)
        rush = ((rate - 3.5f) / 4.5f).coerceIn(0f, 1f)
    }

    private fun layers(bands: FloatArray, edges: IntArray, seconds: Float) {
        if (floor.size != bands.size || fresh) { floor = bands.copyOf(); slow = bands.copyOf(); last = bands.copyOf() }
        fun part(perSecond: Float) = (seconds * perSecond).coerceAtMost(1f)
        // A drum is gone before the floor has risen to it; a held note is not.
        val rise = part(1.6f); val fall = part(14f); val lag = part(0.7f)
        coarse.fill(0f)
        var sum = 0f; var weight = 0f; var place = 0f; var tremble = 0f
        for (i in bands.indices) {
            floor[i] += (bands[i] - floor[i]) * if (bands[i] > floor[i]) rise else fall
            slow[i] += (floor[i] - slow[i]) * lag
            coarse[i * 8 / bands.size] += floor[i] - slow[i]; sum += slow[i]
            if (i >= edges[1]) { val w = floor[i] * floor[i]; weight += w; place += w * i / bands.size }
            if (i >= edges[2]) tremble += kotlin.math.abs(bands[i] - last[i])
            last[i] = bands[i]
        }
        for (g in 0..2) {
            var now = 0f
            for (i in edges[g] until edges[g + 1]) now += floor[i]
            now /= edges[g + 1] - edges[g]
            high[g] = if (now > high[g]) now else high[g] + (now - high[g]) * part(0.08f)
            low[g] = if (now < low[g]) now else low[g] + (now - low[g]) * part(0.08f)
            val at = ((now - low[g]) / (high[g] - low[g]).coerceAtLeast(0.08f)).coerceIn(0f, 1f)
            bed[g] += (at - bed[g]) * part(2.5f)
        }
        if (weight > 0.001f) {
            val now = place / weight
            spread += (kotlin.math.abs(now - centre) - spread) * part(0.12f)
            centre += (now - centre) * part(0.15f)
            drift += (((now - centre) / (spread * 2f).coerceAtLeast(0.02f)).coerceIn(-1f, 1f) - drift) * part(1.8f)
        } else drift -= drift * part(1.8f)
        // Single bands flutter; a change of harmony moves whole stretches of them.
        var change = 0f
        for (c in coarse) change += kotlin.math.abs(c)
        glide += (glides.of(if (sum > 0.5f) change / sum else 0f, seconds) - glide) * part(3f)
        val to = rattles.of(tremble / (bands.size - edges[2]), seconds)
        rattle += (to - rattle) * part(if (to > rattle) 16f else 5f)
    }

    private companion object {
        /** In made-up pieces of ten styles, strings and pads never rose above 0.04, and hardly any drum or plucked note stayed below 0.05. */
        const val LEAST = 0.045f
        const val FULL = 0.15f
    }

    /** Between two pictures, and when there is no sound at all. */
    fun quiet() = hit.fill(0f)
    fun forget(seconds: Float) {
        quiet(); fresh = true
        val off = (seconds * 1.5f).coerceAtMost(1f)
        for (g in 0..2) { bed[g] -= bed[g] * off; level[g] -= level[g] * off }
        drift -= drift * off; glide -= glide * off; rattle -= rattle * off
        struck -= struck * off
        rate -= rate * (seconds / 2.5f).coerceAtMost(1f); rush = ((rate - 3.5f) / 4.5f).coerceIn(0f, 1f)
    }
}

/**
 * A number against its own last ten seconds. Mostly what counts is whether it is high or low for this music, or something
 * that goes on all the time would sit at the top and say nothing; a part of it is how large it is at all.
 */
private class Reach(private val least: Float) {
    private var high = 0f; private var low = 1f
    fun of(now: Float, seconds: Float): Float {
        val slow = (seconds * 0.12f).coerceAtMost(1f)
        high = if (now > high) now else high + (now - high) * slow
        low = if (now < low) now else low + (now - low) * slow
        val place = ((now - low) / (high - low).coerceAtLeast(least * 0.5f)).coerceIn(0f, 1f)
        return 0.7f * place * place + 0.3f * now / maxOf(high, least)
    }
}

/** Brings quiet recordings up to the height of loud ones, slowly enough to leave the music its own swells. */
class Gain {
    private var peak = 0.6f
    fun next(bands: FloatArray, seconds: Float): Float {
        var now = 0f
        for (b in bands) if (b > now) now = b
        if (now > 0.05f) peak += (now - peak) * (seconds * if (now > peak) 3f else 0.15f).coerceAtMost(1f)
        return (0.92f / peak.coerceAtLeast(0.05f)).coerceIn(0.8f, 2.6f)
    }
}

/**
 * What counts as full height for the music that is playing at the volume it is playing at. It follows a louder passage
 * within a second and forgets one over half a minute, so a quiet verse stays quieter than the chorus.
 */
class Ceiling {
    private var top = 0f
    /** The height of the last capture, of 128. */
    var peak = 0; private set
    /** [wave]: the raw capture. Returns by how much to raise it. */
    fun of(wave: ByteArray, seconds: Float): Float {
        var now = 0
        for (b in wave) { val v = kotlin.math.abs((b.toInt() and 0xFF) - 128); if (v > now) now = v }
        if (now > 1) top = if (top == 0f) now.toFloat() else top + (now - top) * (seconds * if (now > top) 4f else 0.035f).coerceAtMost(1f)
        peak = now
        return 120f / top.coerceIn(4f, 120f)
    }
    fun forget() { top = 0f }
}

/**
 * The spectrum of one capture. Android offers one of its own, but in eight bits, where whatever is too loud to fit is
 * halved until it does: in dense music a louder drum can then read as a quieter one. This is about 5000 small steps, twenty
 * times a second, which is nothing even for a TV stick, and it reuses its memory.
 */
class Spectrum(private val size: Int = 1024) {
    private val re = FloatArray(size); private val im = FloatArray(size)
    private val cosine = FloatArray(size / 2) { kotlin.math.cos(-2 * Math.PI * it / size).toFloat() }
    private val sine = FloatArray(size / 2) { kotlin.math.sin(-2 * Math.PI * it / size).toFloat() }
    // Without a soft start and end every note would spill over all the others.
    private val window = FloatArray(size) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * (it + 0.5) / size)).toFloat() }
    private val order = IntArray(size) { Integer.reverse(it) ushr (32 - Integer.numberOfTrailingZeros(size)) }

    /** How loud each of the size / 2 steps of pitch is; a pure note at full height is 1. The array is reused. */
    val loud = FloatArray(size / 2)

    fun of(wave: ByteArray, lift: Float = 1f): FloatArray {
        for (i in 0 until size) { val from = order[i]; re[i] = if (from < wave.size) ((wave[from].toInt() and 0xFF) - 128) * window[from] else 0f; im[i] = 0f }
        var half = 1
        while (half < size) {
            val turn = size / (2 * half)
            var k = 0
            while (k < size) {
                for (q in 0 until half) {
                    val c = cosine[q * turn]; val d = sine[q * turn]; val a = k + q; val b = a + half
                    val x = re[b] * c - im[b] * d; val y = re[b] * d + im[b] * c
                    re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
                }
                k += 2 * half
            }
            half *= 2
        }
        for (i in loud.indices) loud[i] = kotlin.math.sqrt(re[i] * re[i] + im[i] * im[i]) * lift / (size * 32f)
        return loud
    }
}
