package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import kotlin.concurrent.thread

class PointerTest {
    private val seen = Collections.synchronizedList(ArrayList<Boolean>())

    private fun run(vararg lines: String, wait: Long = 400): List<List<Int>> {
        val out = Collections.synchronizedList(ArrayList<List<Int>>())
        val loop = PointerLoop({ System.nanoTime() / 1_000_000 }, { seen += it }) { out += it.map { b -> b.toInt() } }
        val t = thread { loop.run() }
        lines.forEach { loop.add(it) }
        Thread.sleep(wait)
        loop.add("q")
        t.join(2_000)
        assertFalse("the loop did not end", t.isAlive)
        return out
    }

    @Test fun `every bit of a move arrives`() {
        val out = run("m 700 -301 0", "m -20 1 0")
        assertEquals(680, out.sumOf { it[1] })
        assertEquals(-300, out.sumOf { it[2] })
        assertTrue("moved in one jump", out.size > 5)
    }

    @Test fun `a click comes after the moves before it`() {
        val out = run("m 300 40 0", "b click")
        val press = out.indexOfFirst { it[0] == 1 }
        assertEquals(300, out.take(press).sumOf { it[1] })
        assertEquals(listOf(1, 0), out.drop(press).map { it[0] })
    }

    @Test fun `a button is let go when nothing more is heard`() {
        val out = run("b down", wait = 1_200)
        assertEquals(listOf(1, 0), out.map { it[0] })
    }

    @Test fun `the wheel turns at once`() = assertEquals(listOf(listOf(0, 0, 0, -2)), run("m 0 0 -2"))

    @Test fun `lumps that keep coming make one even glide`() {
        val out = Collections.synchronizedList(ArrayList<Pair<Long, Int>>())
        val clock = { System.nanoTime() / 1_000_000 }
        val loop = PointerLoop(clock) { out += clock() to it[1].toInt() }
        val t = thread { loop.run() }
        repeat(14) { loop.add("m 60 0 0"); Thread.sleep(if (it % 2 == 0) 35 else 65) }
        Thread.sleep(200)
        loop.add("q")
        t.join(2_000)
        assertEquals(840, out.sumOf { it.second })
        // Once it is going, it never stands still for long and never darts.
        val going = out.filter { it.first in out.first().first + 200..out.first().first + 600 }
        assertTrue("stood still", going.zipWithNext { a, b -> b.first - a.first }.max() < 34)
        assertTrue("darted by ${going.maxOf { it.second }}", going.maxOf { it.second } <= 24)
    }

    @Test fun `it is out of sight when nobody points`() {
        run("m 5 0 0", "v")
        assertEquals(listOf(true, false), seen)
        seen.clear()
        run("b show", wait = 4_300)
        assertEquals(listOf(true, false), seen)
    }

    @Test fun `it stays in sight while something is dragged`() {
        run("b down", "v")
        assertEquals(listOf(true), seen)
    }

    @Test fun `a message from the phone is read, anything else ends the line`() {
        fun read(vararg b: Int) = PadLine.frame(java.io.DataInputStream(b.map { it.toByte() }.toByteArray().inputStream()))
        val ok = read(0x81, 0x82, 1, 2, 3, 4, '7'.code xor 1, ' '.code xor 2)!!
        assertEquals(1 to "7 ", ok.first to String(ok.second))
        assertEquals(null, read(0x81, 0x02, 55, 32)) // not masked
        assertEquals(null, read(0x81, 0xFE, 1, 2))   // long
        assertEquals(null, read(0x81))               // cut off
    }
}
