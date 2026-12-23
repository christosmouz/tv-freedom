package org.tvfreedom.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPaceTest {
    @Test fun `separate presses are all kept, however fast`() {
        val pace = KeyPace()
        assertTrue((0L..5L).all { pace.take(0, it * 10, it * 10) })
    }

    @Test fun `a held button moves at a steady pace`() {
        val pace = KeyPace(everyMs = 90)
        assertTrue(pace.take(0, 0, 0))
        // Twenty repeats, 50 ms apart, are a second of holding.
        assertEquals(10, (1..20).count { pace.take(it, it * 50L, it * 50L) })
    }

    @Test fun `repeats that waited are dropped, the next press is not`() {
        val pace = KeyPace(staleMs = 70)
        assertTrue(pace.take(0, 0, 0))
        assertFalse(pace.take(1, 500, 800))
        assertFalse(pace.take(2, 550, 800))
        assertTrue(pace.take(3, 790, 801))
        assertTrue(pace.take(0, 600, 802))
    }
}
