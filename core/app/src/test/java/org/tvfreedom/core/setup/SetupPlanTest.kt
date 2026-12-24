package org.tvfreedom.core.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.store.Catalog

class SetupPlanTest {
    @Test
    fun `every suggested app is in the catalog`() {
        val known = Catalog.apps.map { it.pkg }.toSet()
        Use.entries.forEach { use -> use.packages.forEach { assertTrue("$it of $use", it in known) } }
        assertEquals(6, serverApps(null).sumOf { it.apps.size })
    }

    @Test
    fun `a TV without a store is offered one first`() {
        assertEquals("com.aurora.store", setupApps(storeOnTv = false).first().apps.single().pkg)
        assertFalse(setupApps(storeOnTv = true).any { g -> g.apps.any { it.pkg == "com.aurora.store" } })
        assertEquals(Use.entries.size, setupApps(storeOnTv = true).size)
        assertTrue(setupApps(storeOnTv = true).all { it.apps.isNotEmpty() })
    }

    @Test
    fun `what belongs to a server never lands in the top row by itself`() {
        val row = firstFavorites(listOf("com.netflix.ninja", "org.jellyfin.androidtv"), listOf("com.wireguard.android", "com.android.vending", "a.b"))
        assertEquals(listOf("com.netflix.ninja", "a.b"), row)
    }
}
