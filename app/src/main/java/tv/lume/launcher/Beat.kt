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
    /** How full the music is now against its last minute, 0 to 1: a quiet verse, a build-up, a drop. */
    var vigour = 0.5f; private set
    /** A long note standing out of the music, as a singer holds one, 0 to 1. */
    var voice = 0f; private set
    /** Whether that note is lower or higher than the last ones, -1 to 1. */
    var tune = 0f; private set
    /** For how many seconds there has been next to nothing to hear, as between two songs. */
    var silence = 9f; private set
    val pulse = Pulse()
    /** What [Deep] hears: a blow just now, and how far the bass swings. Below 0 when it isn't listening. */
    var deep = 0f; var bass = -1f
    /** The sound in fifteen parts, five to each player, each between its own quietest and loudest of late, 0 to 1. */
    val tones = FloatArray(TONES)
    private val loudest = FloatArray(TONES); private val softest = FloatArray(TONES) { 1f }
    private var lasted = FloatArray(0); private var lasting = FloatArray(0)
    private var most = 0f; private var usualTune = -1f
    private var full = -1f; private var fullest = 0f; private var barest = 1f

    private var floor = FloatArray(0); private var slow = FloatArray(0); private var last = FloatArray(0)
    private val high = FloatArray(3); private val low = FloatArray(3) { 1f }
    private var centre = 0.5f; private var spread = 0.02f; 
    private val glides = Reach(0.05f); private val rattles = Reach(0.05f)
    private val coarse = FloatArray(8)

    private val top = FloatArray(3); private val bottom = FloatArray(3) { 1f }
    private var past = FloatArray(0); private var older = FloatArray(0)
    private val usual = FloatArray(3); private val best = FloatArray(3)
    private val rest = FloatArray(3); private val rise = FloatArray(3)
    private var eared = false; private var newest = 0f
    /** What [Ear] has just heard. It looks more often and more closely, so from then on the blows are its own. */
    fun strike(blows: FloatArray) { eared = true; blows.copyInto(hit); newest = maxOf(newest, blows.max()) }
    private var rate = 0f
    private var ago = 1f
    private var fresh = true

    /** One new picture of the sound; [seconds] since the last one. */
    fun hear(bands: FloatArray, seconds: Float) {
        val edges = intArrayOf(0, bands.size / 6, bands.size / 2, bands.size)
        if (past.size != bands.size) { past = FloatArray(bands.size); older = FloatArray(bands.size) }
        silence = if (bands.max() < 0.07f) silence + seconds else 0f
        layers(bands, edges, seconds)
        sing(bands, seconds)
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
        pulse.hear(rise, seconds)
        for (t in 0 until TONES) {
            val from = PARTS[t]; val to = PARTS[t + 1]
            var sum = 0f
            for (i in from until to) sum += bands[i * bands.size / 64]
            val now = sum / (to - from); val slow = (seconds / 7f).coerceAtMost(1f)
            loudest[t] = if (now > loudest[t]) now else loudest[t] + (now - loudest[t]) * slow
            softest[t] = if (now < softest[t]) now else softest[t] + (now - softest[t]) * slow
            tones[t] = ((now - softest[t]) / (loudest[t] - softest[t]).coerceAtLeast(0.10f)).coerceIn(0f, 1f)
        }
        var loud = 0f
        for (b in bands) loud += b
        loud /= bands.size
        full = if (full < 0f) loud else full + (loud - full) * (seconds / 1.2f).coerceAtMost(1f)
        val forget = (seconds / 40f).coerceAtMost(1f)
        fullest = if (full > fullest) full else fullest + (full - fullest) * forget
        barest = if (full < barest) full else barest + (full - barest) * forget
        // Music that is always equally loud stays in the middle.
        vigour = (0.5f + (full - (fullest + barest) / 2) / (fullest - barest).coerceAtLeast(0.10f)).coerceIn(0f, 1f)
        // A drum sounds in all three at once; it belongs to the one it lifts the most, and is one blow, not three.
        var blow = false
        for (g in 0..2) {
            val rise = rise[g]
            rest[g] -= seconds
            hit[g] = 0f
            if (!eared && rise > LEAST && rise >= most * 0.7f && rise > usual[g] * 1.5f && rise > best[g] * 0.35f && rest[g] <= 0f) {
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
        // The faint notes in between don't make a drum roll.
        if (eared) { blow = newest > 0.45f; struck = maxOf(struck - struck * (seconds / 3f).coerceAtMost(1f), newest); newest = 0f }
        else struck = maxOf(struck - struck * (seconds / 3f).coerceAtMost(1f), hit.max())
        fresh = false
        // A drum may spread over two pictures.
        ago += seconds
        if (blow && ago > 0.075f) ago = 0f else blow = false
        rate += ((if (blow) 1 / seconds.coerceAtLeast(0.01f) else 0f) - rate) * (seconds / 2.5f).coerceAtMost(1f)
        rush = ((rate - 3.5f) / 4.5f).coerceIn(0f, 1f)
    }

    /**
     * A held note is a narrow ridge that is still there in the next picture, or one step beside it: voices slide and tremble.
     * Drums are wide and gone at once, quick notes don't last, and a pad that never ends stops counting after some seconds.
     */
    private fun sing(bands: FloatArray, seconds: Float) {
        val n = bands.size
        if (lasted.size != n) { lasted = FloatArray(n); lasting = FloatArray(n) }
        var sum = 0f; var place = 0f
        // From about 280 Hz, above the bass, to about 2 kHz.
        for (i in n * 5 / 64 until n * 42 / 64) {
            val b = bands[i]
            val ridge = b - maxOf(minOf(bands[i - 1], bands[i - 2], bands[i - 3]), minOf(bands[i + 1], bands[i + 2], bands[i + 3]))
            val near = maxOf(lasted[i - 1], lasted[i], lasted[i + 1])
            if (b >= bands[i - 1] && b >= bands[i + 1] && b > 0.35f && ridge > 0.10f) {
                lasting[i] = near + seconds
                val w = ((lasting[i] - 0.18f) / 0.35f).coerceIn(0f, 1f) * (1f - (lasting[i] - 4f) / 3f).coerceIn(0f, 1f) * minOf(ridge, 0.35f) * b
                sum += w; place += w * i / n
            } else lasting[i] = if (near > lasted[i]) 0f else (lasted[i] - 3 * seconds).coerceAtLeast(0f)
        }
        val spare = lasted; lasted = lasting; lasting = spare
        most = if (sum > most) sum else most + (sum - most) * (seconds * 0.08f).coerceAtMost(1f)
        val to = (sum / most.coerceAtLeast(0.25f)).coerceIn(0f, 1f)
        voice += (to - voice) * (seconds * if (to > voice) 4f else 2f).coerceAtMost(1f)
        if (sum > 0.05f) {
            val now = place / sum
            if (usualTune < 0f) usualTune = now
            tune += (((now - usualTune) / 0.12f).coerceIn(-1f, 1f) - tune) * (seconds * 3f).coerceAtMost(1f)
            usualTune += (now - usualTune) * (seconds * 0.2f).coerceAtMost(1f)
        }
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

    companion object {
        const val TONES = 15
        private val PARTS = intArrayOf(0, 2, 4, 6, 9, 12, 16, 20, 24, 28, 33, 38, 43, 49, 55, 64)
        /** In made-up pieces of ten styles, strings and pads never rose above 0.04, and hardly any drum or plucked note stayed below 0.05. */
        private const val LEAST = 0.045f
        private const val FULL = 0.15f
    }

    /** Between two pictures, and when there is no sound at all. */
    fun quiet() = hit.fill(0f)
    fun forget(seconds: Float) {
        quiet(); fresh = true; silence += seconds; eared = false; newest = 0f
        val off = (seconds * 1.5f).coerceAtMost(1f)
        for (g in 0..2) { bed[g] -= bed[g] * off; level[g] -= level[g] * off }
        for (t in tones.indices) tones[t] -= tones[t] * off
        drift -= drift * off; glide -= glide * off; rattle -= rattle * off
        struck -= struck * off; vigour += (0.5f - vigour) * off; full = -1f; fullest = 0f; barest = 1f
        voice -= voice * off; tune -= tune * off; lasted.fill(0f); most -= most * off
        pulse.forget(seconds)
        rate -= rate * (seconds / 2.5f).coerceAtMost(1f); rush = ((rate - 3.5f) / 4.5f).coerceIn(0f, 1f)
    }
}

/**
 * The deep end alone: what one feels rather than hears. In much of today's music the bass never stops, and a kick is a short
 * peak on top of it, or the bass breaking off and coming back; twenty pictures of the spectrum a second miss half of that. So
 * this looks forty-five times a second, but only at how far the slow part of the wave swings.
 */
class Deep {
    /** How far the bass swings now, against its own strongest of late, 0 to 1. */
    @Volatile var level = 0f; private set
    @Volatile private var blow = 0f
    /** The strongest deep blow since the last call, 0 for none. */
    fun take(): Float { val it = blow; if (it > 0f) blow = 0f; return it }

    private val sums = IntArray(1025); private val soft = FloatArray(1025)
    private var before = 0f; private var base = 0f; private var top = 0f; private var all = 0f; private var rest = 0f; private var given = 0f

    fun hear(wave: ByteArray, seconds: Float) {
        val n = minOf(wave.size, 1024); var peak = 0
        for (i in 0 until n) { val v = (wave[i].toInt() and 0xFF) - 128; sums[i + 1] = sums[i] + v; if (v > peak) peak = v else if (-v > peak) peak = -v }
        // The mean over 160 samples, twice: nothing much above 150 Hz is left.
        val w = 160; val m = n - w; if (m <= w) return
        for (i in 0 until m) soft[i + 1] = soft[i] + (sums[i + w] - sums[i]) / w.toFloat()
        var power = 0f
        for (i in 0 until m - w) { val v = (soft[i + w] - soft[i]) / w; power += v * v }
        val now = kotlin.math.sqrt(power / (m - w))
        // One look is shorter than one swing of the deepest notes, so two are taken together.
        val both = maxOf(now, before); before = now
        all = maxOf(peak.toFloat(), all - all * (seconds / 12f).coerceAtMost(1f))
        top = maxOf(both, top - top * (seconds / 10f).coerceAtMost(1f))
        // Music without a bass is not given one.
        val full = maxOf(top, all * 0.12f, 0.5f)
        level = (both / full).coerceIn(0f, 1f)
        base = if (level < base) base + (level - base) * (seconds * 15f).coerceAtMost(1f) else base + (level - base) * (seconds * 5f).coerceAtMost(1f)
        rest -= seconds
        val up = level - base
        if (rest <= 0f) given = 0f
        val strength = (0.18f + 1.05f * up).coerceAtMost(1f) * (0.45f + 0.55f * level)
        // Many begin with a small step and only then come down; the same blow is then said again, louder.
        if (up > 0.20f && level > 0.38f && strength > given + (if (given > 0f) 0.12f else 0f)) { blow = maxOf(blow, strength); if (given == 0f) rest = 0.17f; given = strength }
    }
    fun forget() { level = 0f; blow = 0f; before = 0f; base = 0f; top = 0f; all = 0f }
}

/**
 * The beat one would nod to. It looks for the step at which the last ten seconds best repeat themselves, twice a second, and
 * in between it counts on by itself, so what follows it arrives with the beat instead of after it.
 */
class Pulse {
    /** Seconds from one beat to the next, 0 while none has been found. */
    var period = 0f; private set
    /** How surely there is a beat, 0 to 1. */
    var steady = 0f; private set
    /** Where in four beats the music is, 0 to 4: whole numbers are beats. */
    var turn = 0f; private set

    private val heard = Array(3) { FloatArray(SPAN) }; private var next = 0; private var count = 0
    private var every = 0.05f; private val usual = FloatArray(3)
    private val part = FloatArray(SPAN); private val line = FloatArray(SPAN); private val alike = FloatArray(FAR + 2)
    private var sure = 0f; private var owed = 0f; private var wait = 0

    /** [rise]: how much new sound the last picture brought, low, middle and high. */
    fun hear(rise: FloatArray, seconds: Float) {
        if (seconds > 0.3f) return
        every += (seconds - every) * 0.05f
        for (g in 0..2) {
            usual[g] += (rise[g] - usual[g]) * (seconds / 4f).coerceAtMost(1f)
            // One crash must not outshout ten seconds of beat.
            heard[g][next] = minOf(rise[g], usual[g] * 5f)
        }
        next = (next + 1) % SPAN; if (count < SPAN) count++
        if (++wait >= 10 && count >= 90) { wait = 0; seek() }
    }

    private fun seek() {
        val n = count
        line.fill(0f); alike.fill(0f)
        // Drums are compared with drums and hats with hats: kick and hat taking turns are not the same thing twice.
        for (g in 0..2) {
            var mean = 0f
            for (i in 0 until n) { part[i] = heard[g][(next - n + i + SPAN) % SPAN]; mean += part[i] }
            mean /= n
            var all = 0f
            for (i in 0 until n) { part[i] -= mean; all += part[i] * part[i]; line[i] += part[i] * WEIGHT[g] }
            if (all < 1e-6f) continue
            for (l in 0..FAR + 1) if (l < n - 20) { var sum = 0f; for (i in l until n) sum += part[i] * part[i - l]; alike[l] += WEIGHT[g] * sum / all * n / (n - l) }
        }
        fun at(x: Float): Float { val i = x.toInt(); return alike[i] + (alike[i + 1] - alike[i]) * (x - i) }
        var best = 0f; var step = 0f; var found = 0f
        var p = 0.32f / every
        while (p * 4 < FAR && p * every < 1.05f) {
            // One and a half beats also fit twice and four times over, but never once or three times.
            val again = (at(p) + 0.8f * at(2 * p) + at(3 * p) + 0.6f * at(4 * p)) / 3.4f
            // People nod at about a hundred a minute; twice or half that is less likely.
            val far = kotlin.math.ln(p * every / 0.58f) / 0.62f
            var score = again * kotlin.math.exp(-0.5f * far * far)
            if (period > 0f && kotlin.math.abs(p * every / period - 1) < 0.05f) score *= 1.2f
            if (score > best) { best = score; step = p; found = again }
            p += 0.1f
        }
        sure = ((found - 0.10f) / 0.25f).coerceIn(0f, 1f)
        if (step == 0f || sure == 0f) return
        val new = step * every
        period = if (period > 0f && kotlin.math.abs(new / period - 1) < 0.05f) period + (new - period) * 0.4f else new
        // How long ago the last beat was: where a comb with teeth one beat apart catches the most.
        var most = -1e9f; var ago = 0f
        val mine = turn % 1f
        for (k in 0 until 32) {
            val o = k / 32f * step
            var sum = 0f; var x = n - 1 - o; var w = 1f
            while (x >= 1f) { val i = x.toInt(); sum += w * (line[i] + (if (i + 1 < n) line[i + 1] - line[i] else 0f) * (x - i)); x -= step; w *= 0.94f }
            val off = kotlin.math.abs(k / 32f - mine).let { minOf(it, 1 - it) }
            if (off < 0.12f) sum = if (sum > 0) sum * 1.25f else sum
            if (sum > most) { most = sum; ago = k / 32f }
        }
        owed = ago - mine; if (owed > 0.5f) owed -= 1f; if (owed < -0.5f) owed += 1f
    }

    /** Between two drawn pictures. */
    fun step(seconds: Float) {
        steady += (sure - steady) * (seconds * if (sure > steady) 0.8f else 0.5f).coerceAtMost(1f)
        if (period <= 0f) return
        // A wrong guess is put right little by little, never with a jump.
        val fix = owed * (seconds * 2.5f).coerceAtMost(1f); owed -= fix
        turn = (turn + seconds / period + fix + 4f) % 4f
    }

    fun forget(seconds: Float) { count = 0; wait = 0; sure = 0f; owed = 0f; step(seconds) }

    private companion object { const val SPAN = 200; const val FAR = 88; val WEIGHT = floatArrayOf(0.5f, 0.3f, 0.2f) }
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
