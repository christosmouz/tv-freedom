package org.tvfreedom.phone

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.phone.tv.Key

/** The feel of the page, by its own rules. Lengths are in dp. */
@OptIn(ExperimentalCoroutinesApi::class)
class GestureTest {
    private val done = mutableListOf<String>()
    private val out = object : Finger.Out {
        override fun step(key: Key) { done += "$key" }
        override fun ok() { done += "OK" }
        override fun hold() { done += "hold" }
        override fun release() { done += "release" }
        override fun swiping(on: Boolean) {}
    }
    private open inner class Pressed(override val repeats: Boolean = false) : Finger.Target {
        override fun touched() { done += "tick" }
        override fun lit(on: Boolean) {}
        override fun act() { done += "act" }
    }
    private val hand = Finger.Hand()
    private fun TestScope.finger() = Finger(backgroundScope, out, hand)

    /** Moves there in steps of 16 ms, as a screen sees it. */
    private fun TestScope.slide(f: Finger, from: Pair<Float, Float>, to: Pair<Float, Float>, ms: Long, inside: Boolean = true) {
        val steps = (ms / 16).toInt().coerceAtLeast(1)
        for (i in 1..steps) { advanceTimeBy(16); f.move(from.first + (to.first - from.first) * i / steps, from.second + (to.second - from.second) * i / steps, currentTime, inside) }
    }

    @Test fun aTapAnywhereIsOneOk() = runTest {
        for (at in listOf(5f to 5f, 0f to -240f, 180f to 0f)) finger().apply { down(at.first, at.second, currentTime); advanceTimeBy(80); up(at.first + 3, at.second, currentTime) }
        advanceTimeBy(5000); assertEquals(listOf("OK", "OK", "OK"), done)
    }

    @Test fun aFlickIsOneStepHoweverFast() = runTest {
        for (ms in listOf(16L, 48L, 90L)) finger().apply { down(0f, 0f, currentTime); slide(this, 0f to 0f, 90f to 4f, ms); up(90f, 4f, currentTime); advanceTimeBy(1000) }
        assertEquals(listOf("RIGHT", "RIGHT", "RIGHT"), done)
    }

    @Test fun aFlickOfWhichOnlyTheEndWasSeen() = runTest {
        finger().apply { down(0f, 0f, 0); up(0f, -40f, 20) }
        assertEquals(listOf("UP"), done)
    }

    @Test fun aSlowDragStepsWithTheFinger() = runTest {
        finger().apply {
            down(0f, 0f, currentTime)
            slide(this, 0f to 0f, 0f to 100f, 800); assertEquals(listOf("DOWN"), done)
            slide(this, 0f to 100f, 0f to 180f, 800); assertEquals(2, done.size)
            slide(this, 0f to 180f, 0f to 600f, 3000); assertEquals(4, done.size) // and no more than four
            up(0f, 600f, currentTime)
        }
        assertTrue(done.all { it == "DOWN" })
    }

    @Test fun turningRoundStepsBack() = runTest {
        finger().apply { down(0f, 0f, currentTime); slide(this, 0f to 0f, 60f to 0f, 200); slide(this, 60f to 0f, 10f to 0f, 200); up(10f, 0f, currentTime) }
        assertEquals(listOf("RIGHT", "LEFT"), done)
    }

    @Test fun aSwipeStaysOnItsAxis() = runTest {
        finger().apply { down(0f, 0f, currentTime); slide(this, 0f to 0f, 40f to 0f, 100); slide(this, 40f to 0f, 40f to 200f, 400); up(40f, 200f, currentTime) }
        assertEquals(listOf("RIGHT"), done)
    }

    @Test fun aSwipeThatRestsRepeatsEvenly() = runTest {
        finger().apply { down(0f, 0f, currentTime); slide(this, 0f to 0f, 40f to 0f, 96); advanceTimeBy(451); assertEquals(2, done.size); advanceTimeBy(600); assertEquals(5, done.size); up(40f, 0f, currentTime) }
        advanceTimeBy(2000); assertEquals(5, done.size)
    }

    @Test fun aFingerThatRestsHoldsOk() = runTest {
        finger().apply { down(0f, 0f, currentTime); advanceTimeBy(440); assertTrue(done.isEmpty()); advanceTimeBy(20); up(0f, 0f, currentTime) }
        assertEquals(listOf("hold", "release"), done)
    }

    @Test fun neitherATapNorAHoldIsNothing() = runTest {
        finger().apply { down(0f, 0f, currentTime); advanceTimeBy(350); up(0f, 0f, currentTime) }
        advanceTimeBy(1000); assertTrue(done.isEmpty())
    }

    @Test fun aFingerTakenAwayReleasesAndPressesNothing() = runTest {
        finger().apply { down(0f, 0f, 0); cancel() }
        advanceTimeBy(1000); assertTrue(done.isEmpty())
        finger().apply { down(0f, 0f, 0); advanceTimeBy(500); cancel() }
        assertEquals(listOf("hold", "release"), done)
    }

    @Test fun aKeyActsWhenTheFingerLifts() = runTest {
        finger().apply { down(0f, 0f, currentTime, Pressed()); assertEquals(listOf("tick"), done); advanceTimeBy(900); up(4f, 0f, currentTime) }
        assertEquals(listOf("tick", "act"), done)
    }

    @Test fun aSlipOffAKeyCancelsIt() = runTest {
        finger().apply { down(0f, 0f, currentTime, Pressed()); slide(this, 0f to 0f, 15f to 0f, 80); up(15f, 0f, currentTime) }
        finger().apply { down(0f, 0f, currentTime, Pressed()); up(5f, 0f, currentTime, inside = false) }
        assertEquals(listOf("tick", "tick"), done)
    }

    @Test fun aFingerThatTravelsFromAKeySwipes() = runTest {
        finger().apply { down(0f, 0f, currentTime, Pressed()); slide(this, 0f to 0f, 0f to -50f, 100); up(0f, -50f, currentTime) }
        assertEquals(listOf("tick", "UP"), done)
    }

    @Test fun volumeIsOneStepForATapAndEvenStepsForAFingerThatStays() = runTest {
        val up = Pressed(repeats = true)
        finger().apply { down(0f, 0f, currentTime, up); advanceTimeBy(60); up(0f, 0f, currentTime) }
        assertEquals(1, done.count { it == "act" })
        advanceTimeBy(1000); done.clear()
        finger().apply { down(0f, 0f, currentTime, up); advanceTimeBy(250); up(0f, 0f, currentTime) }
        assertEquals(1, done.count { it == "act" })
        advanceTimeBy(1000); done.clear()
        // At 90, then at 400, 600, 800 and 1000. Leaving the key ends it.
        finger().apply { down(0f, 0f, currentTime, up); advanceTimeBy(1010); assertEquals(5, done.count { it == "act" }); move(200f, 0f, currentTime, inside = false); advanceTimeBy(1000); up(200f, 0f, currentTime, inside = false) }
        assertEquals(5, done.count { it == "act" })
    }

    @Test fun aSecondFingerIsAPalm() = runTest {
        val one = finger(); val two = finger()
        assertTrue(one.down(0f, 0f, 0, Pressed())); assertFalse(two.down(0f, 0f, 10))
        two.cancel(); advanceTimeBy(600); one.up(0f, 0f, 600)
        assertEquals(listOf("tick", "act"), done)
        assertTrue(two.down(0f, 0f, 700)); two.cancel()
    }
}
