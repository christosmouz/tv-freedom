package org.tvfreedom.core.remote

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.remote.Turns.Answer

class TvKeyboardTest {
    private var now = 100_000L
    private val turns = Turns { now }

    @Test fun `a press or a letter on the phone begins its turn, once`() {
        assertTrue(turns.phone("ok"))
        assertFalse(turns.phone(""))
        assertTrue(turns.phones)
    }

    @Test fun `volume, play and Back from the phone say nothing about typing`() {
        listOf("volup", "mute", "play", "power", "back").forEach { assertFalse(turns.phone(it)) }
        assertFalse(turns.phones)
    }

    @Test fun `the TV's remote takes an open box over, and that is all its press does`() {
        turns.phone("ok")
        assertEquals(Answer.Used, turns.remote(KeyEvent.KEYCODE_DPAD_DOWN, box = true))
        assertFalse(turns.phones)
        assertEquals(Answer.Pass, turns.remote(KeyEvent.KEYCODE_DPAD_DOWN, box = true))
    }

    @Test fun `with no box open the TV's remote loses no press`() {
        turns.phone("ok")
        assertEquals(Answer.Over, turns.remote(KeyEvent.KEYCODE_DPAD_CENTER, box = false))
        turns.phone("ok")
        assertEquals(Answer.Over, turns.remote(KeyEvent.KEYCODE_BACK, box = false))
    }

    @Test fun `the TV's volume buttons leave the phone typing`() {
        turns.phone("ok")
        assertEquals(Answer.Pass, turns.remote(KeyEvent.KEYCODE_VOLUME_UP, box = true))
        assertTrue(turns.phones)
    }

    @Test fun `Back on the TV's remote leaves the page first`() {
        turns.phone("ok")
        assertEquals(Answer.Later, turns.remote(KeyEvent.KEYCODE_BACK, box = true))
        assertTrue(turns.phones)
        assertTrue(turns.endAfterBack())
        assertFalse(turns.phones)
    }

    @Test fun `a phone that presses on after that Back keeps its turn`() {
        turns.phone("ok")
        turns.remote(KeyEvent.KEYCODE_BACK, box = true)
        turns.phone("ok")
        assertFalse(turns.endAfterBack())
        assertTrue(turns.phones)
    }

    @Test fun `a phone that is gone loses its turn, one that is only thinking keeps it`() {
        turns.phone("ok")
        now += Turns.SILENT - 1
        turns.heard()
        now += Turns.SILENT - 1
        assertFalse(turns.silent())
        now += 1
        assertTrue(turns.silent())
        assertFalse("only once", turns.silent())
    }

    private val ours = "org.tvfreedom.core/.remote.PhoneKeyboard"
    private val there = listOf(ours to false, "a/.Voice" to true, "b/.Keys" to true, "c/.Nice" to false)

    @Test fun `the owner's keyboard comes back, and if it was removed one that came with the TV`() {
        val enabled = listOf("b/.Keys", "c/.Nice", ours)
        assertEquals("c/.Nice", TvKeyboard.pick("c/.Nice", there, enabled, ours))
        assertEquals("b/.Keys", TvKeyboard.pick("gone/.Keys", there, enabled, ours))
        assertEquals("b/.Keys", TvKeyboard.pick(null, there, enabled, ours))
        assertEquals("c/.Nice", TvKeyboard.pick(ours, there.filter { !it.second }, enabled, ours))
        assertEquals("a/.Voice", TvKeyboard.pick(null, there, listOf(ours), ours))
        assertNull(TvKeyboard.pick(null, listOf(ours to false), listOf(ours), ours))
    }

    @Test fun `the list of keyboards is read with its languages`() =
        assertEquals(listOf("a/.K", "b/.L"), TvKeyboard.entries("a/.K;12;-9:b/.L").map(TvKeyboard::idOf))

    @Test fun `delete takes one letter as people count them`() {
        assertEquals(0, PhoneKeyboard.lastLetter(""))
        assertEquals(1, PhoneKeyboard.lastLetter("abc"))
        assertEquals(1, PhoneKeyboard.lastLetter("Μαρία"))
        assertEquals("an accent of its own", 2, PhoneKeyboard.lastLetter("cafe\u0301"))
        assertEquals("an emoji", 2, PhoneKeyboard.lastLetter("ok \uD83D\uDE42"))
    }
}
