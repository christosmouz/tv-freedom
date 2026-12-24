package org.tvfreedom.core.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.remote.RemoteServer
import org.tvfreedom.core.tv.Bloat

class SetupWayTest {
    private var saved = SetupStep.Welcome
    private var left = 0
    private fun way(from: SetupStep = SetupStep.Welcome, controlled: Boolean = false) = SetupWay(controlled, from, { saved = it }, { left++ })

    @Test
    fun `four questions, and three on a TV that is already the owner's`() {
        assertEquals(listOf(SetupStep.Look, SetupStep.Control, SetupStep.Apps, SetupStep.Privacy), way().questions)
        assertEquals(listOf(SetupStep.Look, SetupStep.Apps, SetupStep.Privacy), way(controlled = true).questions)
        // Setup that stood on that page when the app restarted is still on it.
        assertEquals(SetupStep.Control, way(SetupStep.Control, controlled = true).step)
    }

    @Test
    fun `a phone goes from the square to Home without the last page`() {
        val w = way()
        w.phoneJoined()
        assertEquals(SetupStep.Look, w.step)
        assertEquals(Lead.Phone, w.lead)
        repeat(3) { w.next(Lead.Phone) }
        assertEquals(SetupStep.Privacy, w.step)
        assertEquals(0, left)
        w.next(Lead.Phone)
        assertEquals(1, left)
    }

    @Test
    fun `the TV's remote ends on the last page`() {
        val w = way()
        repeat(5) { w.next(Lead.Tv) }
        assertEquals(SetupStep.Done, w.step)
        assertEquals(0, left)
    }

    @Test
    fun `both move the same way along, and every step is saved`() {
        val w = way()
        w.next(Lead.Tv)
        w.next(Lead.Phone)
        assertEquals(SetupStep.Control, w.step)
        w.back(Lead.Tv)
        assertEquals(SetupStep.Look, saved)
        assertEquals(SetupStep.Look, way(saved).step)
    }

    @Test
    fun `a phone that joins halfway goes on where the TV was`() {
        val w = way(SetupStep.Apps)
        w.trip(SetupStep.Phone)
        w.phoneJoined()
        assertEquals(SetupStep.Apps, w.step)
        w.next(Lead.Tv)
        w.next(Lead.Tv)
        // From the last page the owner comes back to it: they have not said they are done.
        w.trip(SetupStep.Phone)
        w.phoneJoined()
        assertEquals(SetupStep.Done, w.step)
        assertEquals(0, left)
    }

    @Test
    fun `a trip ends where it began, forwards and backwards`() {
        val w = way(SetupStep.Privacy)
        w.trip(SetupStep.Control)
        w.next(Lead.Phone)
        assertEquals(SetupStep.Privacy, w.step)
        assertEquals(0, left)
        w.trip(SetupStep.Control)
        w.trip(SetupStep.Phone)
        w.back(Lead.Tv)
        assertEquals(SetupStep.Privacy, w.step)
    }

    @Test
    fun `a second phone that joins later does not move the TV`() {
        val w = way(SetupStep.Apps)
        w.phoneJoined()
        assertEquals(SetupStep.Apps, w.step)
    }

    @Test
    fun `the steps of taking control follow what the TV reports`() {
        assertEquals(ControlStage.Developer, controlStage(false, false, developer = false, debugging = false))
        assertEquals(ControlStage.Debugging, controlStage(false, false, developer = true, debugging = false))
        // Switched on, but the TV does not answer yet.
        assertEquals(ControlStage.Debugging, controlStage(false, false, developer = true, debugging = true))
        assertEquals(ControlStage.Allow, controlStage(false, true, developer = true, debugging = true))
        assertEquals(ControlStage.Allow, controlStage(false, null, developer = true, debugging = true))
        assertEquals(ControlStage.Done, controlStage(true, true, developer = true, debugging = true))
    }

    @Test
    fun `setup and new keys are for a phone, not for the assistant's key`() {
        assertTrue(RemoteServer.phoneOnly("/api/setup"))
        assertTrue(RemoteServer.phoneOnly("/api/pass"))
        assertTrue(RemoteServer.phoneOnly("/api/assistant/key"))
        assertFalse(RemoteServer.phoneOnly("/api/key"))
    }
}
