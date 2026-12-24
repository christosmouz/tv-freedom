package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.remote.PairingDesk.Answer

class PairingDeskTest {
    private var time = 1_000L
    private var made = 0
    private val desk = PairingDesk({ time }, { "%06d".format(++made) }, { "pass-${++made}" })

    @Test
    fun `a code works once`() {
        desk.show()
        val code = desk.code!!
        assertEquals(Answer.Paired, desk.pair("a", code))
        assertNotEquals(code, desk.code)
        assertEquals(Answer.Wrong, desk.pair("b", code))
    }

    @Test
    fun `an old code is refused and replaced, even when nothing renewed it`() {
        desk.show()
        val code = desk.code!!
        time += PairingDesk.LIFE
        assertEquals(Answer.Old, desk.pair("a", code))
        assertNotEquals(code, desk.code)
        assertEquals(Answer.Paired, desk.pair("a", desk.code!!))
    }

    @Test
    fun `the code on screen is renewed only when it is old`() {
        desk.show()
        val code = desk.code
        time += PairingDesk.LIFE - 1
        desk.renew()
        assertEquals(code, desk.code)
        time += 1
        desk.renew()
        assertNotEquals(code, desk.code)
    }

    @Test
    fun `no page with the code, no pairing`() {
        assertEquals(Answer.NotShown, desk.pair("a", "000001"))
        desk.show()
        val code = desk.code!!
        desk.hide()
        assertNull(desk.code)
        assertEquals(Answer.NotShown, desk.pair("a", code))
    }

    @Test
    fun `one page taking over from another keeps the code`() {
        desk.show()
        val code = desk.code
        desk.show()
        desk.hide()
        assertEquals(code, desk.code)
        desk.hide()
        assertNull(desk.code)
    }

    @Test
    fun `wrong codes bring a new one, then close pairing for a while`() {
        desk.show()
        val code = desk.code!!
        repeat(PairingDesk.NEW_CODE_AFTER - 1) { assertEquals(Answer.Wrong, desk.pair("a", "x")) }
        assertEquals(Answer.WrongAndNew, desk.pair("a", "x"))
        assertNotEquals(code, desk.code)
        assertEquals(Answer.Wrong, desk.pair("a", "x"))
        // Six from one address, and that one waits, right code or not.
        assertEquals(Answer.Closed, desk.pair("a", desk.code!!))
        repeat(PairingDesk.MAX_WRONG - 7) { desk.pair("b$it", "x") }
        assertEquals(Answer.Closed, desk.pair("c", "x"))
        assertEquals(Answer.Closed, desk.pair("d", desk.code!!))
        time += PairingDesk.WAIT + 1
        desk.renew()
        assertEquals(Answer.Paired, desk.pair("d", desk.code!!))
    }

    @Test
    fun `a pass pairs once and not after an hour`() {
        val one = desk.pass()
        assertTrue(desk.usePass(one))
        assertFalse(desk.usePass(one))
        val late = desk.pass()
        time += PairingDesk.PASS_LIFE + 1
        assertFalse(desk.usePass(late))
        assertFalse(desk.usePass(""))
        val gone = desk.pass()
        desk.forgetPasses()
        assertFalse(desk.usePass(gone))
    }
}
