package org.tvfreedom.core.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.store.Catalog
import org.tvfreedom.core.store.Source

class SetupPlanTest {
    @Test
    fun `the server page is only for people who said they have one`() {
        assertFalse(SetupStep.Server in setupSteps(Use.entries.toSet() - Use.Server))
        assertTrue(SetupStep.Server in setupSteps(setOf(Use.Server)))
    }

    @Test
    fun `no app page when there is nothing to suggest`() {
        assertFalse(SetupStep.Apps in setupSteps(emptySet()))
        assertFalse(SetupStep.Apps in setupSteps(setOf(Use.Server)))
        assertTrue(SetupStep.Apps in setupSteps(setOf(Use.Games)))
    }

    @Test
    fun `every suggested app is in the catalog`() {
        val known = Catalog.apps.map { it.pkg }.toSet()
        Use.entries.forEach { use -> use.packages.forEach { assertTrue("$it of $use", it in known) } }
        assertEquals(6, serverApps(null).sumOf { it.apps.size })
    }

    @Test
    fun `a TV without a store is offered one, but only when something needs it`() {
        val streaming = suggestedApps(setOf(Use.Streaming), storeOnTv = false)
        assertEquals("com.aurora.store", streaming.first().apps.single().pkg)
        assertTrue(suggestedApps(setOf(Use.Streaming), storeOnTv = true).all { g -> g.apps.all { it.source is Source.Store } })
        assertFalse(suggestedApps(setOf(Use.YouTube), storeOnTv = false).any { g -> g.apps.any { it.pkg == "com.aurora.store" } })
    }

    @Test
    fun `what belongs to a server never lands in the top row by itself`() {
        val row = firstFavorites(listOf("com.netflix.ninja", "org.jellyfin.androidtv"), listOf("com.wireguard.android", "com.android.vending", "a.b"))
        assertEquals(listOf("com.netflix.ninja", "a.b"), row)
    }
}
