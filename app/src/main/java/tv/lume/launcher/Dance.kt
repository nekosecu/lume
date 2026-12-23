package tv.lume.launcher

/**
 * Where the bundles of [Neon] go. There are no figures here: each bundle has a bearing of its own, a height, a slant, a swing,
 * how far its threads part and its fan opens, and trades it for another one in its own time. So the picture always flows
 * somewhere and never comes back to the same place. Now and then one joins another and they run side by side.
 *
 * A change runs along the threads as a wave, and full music brings the next one sooner.
 */
class Dance(private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    inner class Bundle(private val k: Int) {
        /** Height, slant, swing, closeness of the waves; phase, parting of the threads, opening of the fan, second wave. */
        val from = FloatArray(EACH); val to = FloatArray(EACH)
        var way = 1f; internal set
        internal var wait = 1f + 2.5f * k

        internal fun turn() { to.copyInto(from); way = 0f; aim(); wait = 2f + 6f * random.nextFloat() }

        internal fun aim() {
            val friend = bundles[(k + 1 + random.nextInt(MANY - 1)) % MANY]
            if (friend.to[3] > 0f && random.nextFloat() < 0.22f) {
                friend.to.copyInto(to); to[0] += if (to[0] > 0f) -0.13f else 0.13f; to[5] = 0.6f; to[6] = between(0.5f, 1.4f)
                return
            }
            // The height farthest from everyone else's of four tries, so that they don't all gather in one place.
            to[0] = List(4) { between(-0.50f, 0.50f) }.maxBy { y -> bundles.filter { it !== this }.minOf { kotlin.math.abs(it.to[0] - y) } }
            // What lies high leans down and the other way round: that is where the crossings come from.
            val slant = between(0.04f, 0.27f); to[1] = if (random.nextFloat() < 0.5f) slant else -slant
            to[2] = between(0.10f, 0.36f)
            to[3] = between(0.62f, 1.30f)
            to[4] = between(0f, 6.283f)
            to[5] = between(0.5f, 1.0f).let { if (random.nextFloat() < 0.4f) it * 2.1f else it }
            to[6] = between(0.35f, 1.7f)
            to[7] = between(0.02f, 0.11f)
        }
    }

    private fun between(a: Float, b: Float) = a + (b - a) * random.nextFloat()

    val bundles: List<Bundle> = List(MANY) { Bundle(it) }

    init { for (b in bundles) { b.aim(); b.to.copyInto(b.from) } }

    /** [push]: how full the music is, 0 to 1; [beat]: a blow just now. */
    fun step(seconds: Float, push: Float, beat: Float) {
        val pace = seconds * (0.50f + 0.7f * push + 0.35f * beat)
        for (b in bundles) if (b.way < 1f) b.way = (b.way + pace / 9f).coerceAtMost(1f) else { b.wait -= pace; if (b.wait <= 0f) b.turn() }
    }

    companion object { const val MANY = 5; const val EACH = 8 }
}
