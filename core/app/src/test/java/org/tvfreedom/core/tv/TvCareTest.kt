package org.tvfreedom.core.tv

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the TV says about its own upkeep: only what was measured. */
class TvCareTest {
    private val day = 86_400_000L
    private val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 24, 21, 40, 0) }.timeInMillis

    @Test
    fun `the last restart is counted in nights, not in hours`() {
        assertEquals("Restarted today", TvCare.sinceStart(now, 3_600_000))
        assertEquals("1 day since the last restart", TvCare.sinceStart(now, 22 * 3_600_000L))
        assertEquals("23 days since the last restart", TvCare.sinceStart(now, 23 * day))
        assertEquals(0, TvCare.days(now + day, now))
    }

    @Test
    fun `clearing claims only space that was gained`() {
        assertEquals("840 MB freed just now", TvCare.freed(840_000_000))
        assertEquals("Nothing to clear", TvCare.freed(12_000))
        assertEquals("Nothing to clear", TvCare.freed(-5_000_000))
        assertEquals("1.2 GB", TvCare.size(1_210_000_000))
        assertEquals("1 MB", TvCare.size(40_000))
    }

    @Test
    fun `an app says its size and last use, and leaves out what the TV did not say`() {
        assertEquals("212 MB, used today", TvCare.about(AppUse(212_000_000, now - 60_000), now))
        assertEquals("148 MB, used 3 days ago", TvCare.about(AppUse(148_000_000, now - 3 * day), now))
        assertEquals("64 MB, used yesterday", TvCare.about(AppUse(64_000_000, now - day), now))
        assertEquals("391 MB, used 2 months ago", TvCare.about(AppUse(391_000_000, now - 60 * day), now))
        assertEquals("120 MB", TvCare.about(AppUse(120_000_000, 0), now))
        assertEquals("Used today", TvCare.about(AppUse(0, now), now))
        assertEquals("", TvCare.about(null, now))
    }
}
