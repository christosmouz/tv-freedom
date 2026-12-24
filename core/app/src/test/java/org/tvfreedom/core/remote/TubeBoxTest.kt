package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeBoxTest {
    private var now = 10_000L
    private val box = TubeBox { now }
    private val tv = "?additionalDataUrl=http://localhost:8012/apps/YouTube"
    private fun later() { now += 1_000 }

    @Test fun `passing Search in the menu does not bring the keyboard, going in does`() {
        box.press("up")
        box.page("$tv#/search?")
        later()
        assertFalse(box.open)
        box.press("ok")
        later()
        assertTrue(box.open)
    }

    @Test fun `OK on a search button brings it at once`() {
        box.press("ok")
        now += 300
        box.page("$tv#/search?")
        later()
        assertTrue(box.open)
    }

    @Test fun `an OK that leads to a video does not bring it, not even for a moment`() {
        box.page("$tv#/search?q=cats")
        box.press("back")
        box.press("ok")
        now += 300
        assertFalse(box.open)
        box.page("$tv#/watch?v=abc")
        later()
        assertFalse(box.open)
        assertFalse(box.there)
    }

    @Test fun `OK after typing starts the search, after moving it picks`() {
        box.page("$tv#/search?")
        box.press("ok")
        assertEquals("cat", box.type("cat"))
        assertEquals("enter", box.press("ok"))
        assertEquals("cat", box.enter())
        later()
        assertFalse(box.open)

        box.page("$tv#/search?")
        box.press("right")
        box.type("cat")
        box.press("down")
        assertEquals("ok", box.press("ok"))
        later()
        assertFalse(box.open)
    }

    @Test fun `Greek waits for the search, and is taken away only here`() {
        box.page("$tv#/search?")
        box.press("ok")
        assertEquals("a", box.type("a"))
        assertNull(box.type("γά"))
        assertNull(box.type("b"))
        repeat(3) { assertFalse(box.delete()) }
        assertTrue(box.delete())
        // Nothing left: YouTube would take one more as Back.
        assertFalse(box.delete())
        assertNull(box.type("γάτα"))
        assertEquals("γάτα", box.enter())
    }

    @Test fun `with results on screen letters are kept for the next search`() {
        box.page("$tv#/search?q=%CE%B3")
        assertTrue(box.there)
        assertNull(box.type("dog"))
        assertFalse(box.delete())
        assertEquals("do", box.enter())
    }

    @Test fun `other pages are not it`() {
        for (p in listOf("", tv, "$tv#/", "$tv#/watch?v=search", "$tv#/browse?c=search")) {
            box.press("ok")
            box.page(p)
            later()
            assertFalse(box.there || box.open)
        }
    }
}
