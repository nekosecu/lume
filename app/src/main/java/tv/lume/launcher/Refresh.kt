package tv.lume.launcher

/**
 * When a list of titles should be fetched again. A launcher runs for weeks without restarting, so
 * "load once when the screen is created" means yesterday's films forever; this is asked again every
 * time home is shown, every minute while it stays open, and whenever the network returns.
 */
object Refresh {
    const val MAX_AGE_MS = 3 * 60 * 60 * 1000L
    private val BACKOFF_MS = longArrayOf(4_000, 10_000, 30_000, 60_000, 2 * 60_000, 5 * 60_000)

    /** How long to wait after the [failures]th failure in a row. */
    fun backoff(failures: Int): Long = if (failures <= 0) 0 else BACKOFF_MS[(failures - 1).coerceAtMost(BACKOFF_MS.lastIndex)]

    /**
     * [fetchedAt] is wall-clock time (it survives restarts); [failedAt] and [uptime] are time since boot.
     * TV sticks have no clock battery and start in the past until the network sets the time, so a list
     * stamped "in the future" is treated as old rather than as fresh for years.
     */
    fun isDue(now: Long, uptime: Long, fetchedAt: Long, failures: Int, failedAt: Long): Boolean {
        if (failures > 0 && uptime - failedAt < backoff(failures)) return false
        val age = now - fetchedAt
        return fetchedAt == 0L || age < 0 || age >= MAX_AGE_MS
    }
}
