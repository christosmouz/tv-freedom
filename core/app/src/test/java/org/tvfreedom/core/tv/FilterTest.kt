package org.tvfreedom.core.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterTest {
    @Test fun `a network filters when it refuses every tracker and still answers`() {
        assertTrue(Trackers.filters(listOf(false, false, false), ordinaryFound = true))
        assertFalse("one gets through", Trackers.filters(listOf(false, true, false), ordinaryFound = true))
        assertFalse("nothing answers at all", Trackers.filters(listOf(false, false, false), ordinaryFound = false))
        assertFalse("nothing was asked", Trackers.filters(emptyList(), ordinaryFound = true))
    }

    @Test fun `no filter is set over the one at home`() {
        assertTrue(Lockdown.canFilter("", networkFilters = false, sdk = 31))
        assertFalse(Lockdown.canFilter("", networkFilters = true, sdk = 31))
        assertFalse(Lockdown.canFilter("my.own.server", networkFilters = false, sdk = 31))
        assertFalse(Lockdown.canFilter("", networkFilters = false, sdk = 26))
    }
}
