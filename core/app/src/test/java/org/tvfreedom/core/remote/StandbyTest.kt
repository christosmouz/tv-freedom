package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandbyTest {
    private var time = 50_000L
    private val button = PowerButton { time }

    private fun stays(switchedOn: Boolean = true, remoteOn: Boolean = true, phones: Int = 1, asleep: Boolean = true, turningOff: Boolean = false) =
        Standby.staysReachable(switchedOn, remoteOn, phones, asleep, turningOff)

    @Test
    fun `a sleeping TV stays reachable, however it was turned off`() = assertTrue(stays())

    @Test
    fun `it is held before the screen goes off when the phone turns it off`() = assertTrue(stays(asleep = false, turningOff = true))

    @Test
    fun `nothing is held while the TV is on`() = assertFalse(stays(asleep = false))

    @Test
    fun `the switch, the remote and a paired phone are all needed`() {
        for (goingOff in listOf(false, true)) {
            assertFalse(stays(switchedOn = false, turningOff = goingOff))
            assertFalse(stays(remoteOn = false, turningOff = goingOff))
            assertFalse(stays(phones = 0, turningOff = goingOff))
        }
    }

    @Test
    fun `power turns a TV that is on off, and one that is off on`() {
        assertEquals(false, button.press(on = true))
        time += PowerButton.GOING_OFF
        assertEquals(true, button.press(on = false))
        time += PowerButton.COMING_ON
        assertEquals(false, button.press(on = true))
    }

    @Test
    fun `an impatient second press does not turn the TV off again`() {
        assertEquals(true, button.press(on = false))
        for (wait in listOf(0L, 300L, 1_500L, 2_000L)) {
            time += wait
            assertNull(button.press(on = true))
        }
    }

    @Test
    fun `a doubled press does not turn the TV on again`() {
        assertEquals(false, button.press(on = true))
        time += 400
        assertNull(button.press(on = false))
    }

    @Test
    fun `a second press before the TV has followed asks for the same again`() {
        assertEquals(true, button.press(on = false))
        time += 500
        assertEquals(true, button.press(on = false))
        time += PowerButton.COMING_ON
        assertEquals(false, button.press(on = true))
        time += 500
        assertEquals(false, button.press(on = true))
    }

    @Test
    fun `the first press right after the TV started counts`() {
        time = 0
        assertEquals(true, button.press(on = false))
    }

    @Test
    fun `the power key is only pressed when the TV did not follow`() {
        assertFalse(Standby.needsPowerKey(wanted = true, on = true))
        assertFalse(Standby.needsPowerKey(wanted = false, on = false))
        assertTrue(Standby.needsPowerKey(wanted = true, on = false))
        assertTrue(Standby.needsPowerKey(wanted = false, on = true))
    }
}
