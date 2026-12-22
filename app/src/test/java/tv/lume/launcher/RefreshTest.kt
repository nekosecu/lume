package tv.lume.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun `never loaded is due, just loaded is not`() {
        assertTrue(Refresh.isDue(now, 0, 0, 0, 0))
        assertFalse(Refresh.isDue(now, 0, now - hour, 0, 0))
    }

    @Test fun `a list goes stale while the launcher keeps running`() {
        assertFalse(Refresh.isDue(now + 2 * hour, 0, now, 0, 0))
        assertTrue(Refresh.isDue(now + 3 * hour, 0, now, 0, 0))
    }

    @Test fun `a list from the future is old, not fresh for years`() = assertTrue(Refresh.isDue(now, 0, now + 1000 * hour, 0, 0))

    @Test fun `failures are retried, less and less often, but always`() {
        assertFalse(Refresh.isDue(now, 1_000, 0, 1, 0))
        assertTrue(Refresh.isDue(now, 4_000, 0, 1, 0))
        assertFalse(Refresh.isDue(now, 4_000, 0, 2, 0))
        val waits = (1..20).map(Refresh::backoff)
        assertEquals(waits.sorted(), waits)
        assertEquals(5 * 60_000L, waits.last())
    }
}
