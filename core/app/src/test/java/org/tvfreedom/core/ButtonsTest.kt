package org.tvfreedom.core

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.home.Buttons

class ButtonsTest {
    @Test fun `a button is known by its name, whatever the brand`() {
        assertEquals("YouTube", Buttons.meaning("KEYCODE_TCL_YOUTUBE"))
        assertEquals("YouTube", Buttons.meaning("KEYCODE_ACME_FORCE_YOUTUBE"))
        assertEquals("Prime Video", Buttons.meaning("KEYCODE_TCL_PRIMEVIDEO"))
        for (n in listOf("KEYCODE_SETTINGS", "KEYCODE_TCL_SET", "KEYCODE_TCL_QUICK_SETTINGS", "KEYCODE_TCL_DASHBOARD")) assertEquals(n, Buttons.SETTINGS, Buttons.meaning(n))
    }

    @Test fun `other buttons are left alone`() {
        for (n in listOf("KEYCODE_TCL_NETFLIX_PLAYPAUSE", "KEYCODE_TCL_DISNEY_GAME", "KEYCODE_GUIDE", "KEYCODE_TV_INPUT", "KEYCODE_INFO", "375", "KEYCODE_UNKNOWN", "KEYCODE_MEDIA_AUDIO_TRACK"))
            assertNull(n, Buttons.meaning(n))
    }

    @Test fun `the buttons that steer cannot be given away`() {
        for (c in listOf(3, 4, 19, 20, 21, 22, 23, 24, 25, 26, 66, 85, 164)) assertTrue("$c", Buttons.fixed(c))
        assertEquals("Button 375", Buttons.nameOf("375", 375))
        assertEquals("Tv input", Buttons.nameOf("KEYCODE_TV_INPUT", 178))
    }

    @Test fun `the YouTube and Netflix buttons of Google's own kind of remote are known by their number`() {
        assertEquals("YouTube", Buttons.numbered(0x0957, 0x0001, KeyEvent.KEYCODE_BUTTON_3))
        assertEquals("Netflix", Buttons.numbered(0x18d1, 0x9451, KeyEvent.KEYCODE_BUTTON_4))
        assertNull(Buttons.numbered(0x0957, 0x0001, KeyEvent.KEYCODE_BUTTON_6))
        // On a game controller the same numbers are just buttons.
        assertNull(Buttons.numbered(0x045e, 0x028e, KeyEvent.KEYCODE_BUTTON_3))
    }

    @Test fun `Home only ignores buttons that are a number`() {
        for (c in listOf(KeyEvent.KEYCODE_BUTTON_1, KeyEvent.KEYCODE_BUTTON_6, KeyEvent.KEYCODE_BUTTON_16)) assertTrue(Buttons.onlyNumbered(c))
        for (c in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_1)) assertFalse(Buttons.onlyNumbered(c))
    }

    @Test fun `the page for choosing only gets a press while it is on screen`() {
        try {
            Buttons.waiting = {}
            Buttons.inFront = false
            assertNull(Buttons.asking())
            Buttons.inFront = true
            assertNotNull(Buttons.asking())
        } finally { Buttons.waiting = null; Buttons.inFront = false }
    }
}
