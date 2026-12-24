package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PipedReader
import java.io.PipedWriter
import kotlin.concurrent.thread

class KeyTest {
    private fun press(n: Long, at: Long = 0, key: String = "down", act: String = "tap", keep: Boolean = false) =
        KeyLane.Press(n, at, key, act, 0, "", keep)

    @Test fun `a press sent twice is carried out once`() {
        val lane = KeyLane()
        assertEquals(listOf(1L, 2L), lane.take(10, 0, listOf(press(1), press(2))).map { it.n })
        assertEquals(listOf(3L), lane.take(20, 0, listOf(press(1), press(2), press(3))).map { it.n })
        assertTrue(lane.take(30, 0, listOf(press(2))).isEmpty())
    }

    @Test fun `presses go in the order they were made`() {
        assertEquals(listOf(1L, 2L, 3L), KeyLane().take(10, 0, listOf(press(3), press(1), press(2))).map { it.n })
    }

    @Test fun `an old press is dropped but typed text and a release are not`() {
        val list = listOf(press(1), press(2, keep = true), press(3, act = "up"), press(4, at = 4_900))
        assertEquals(listOf(2L, 3L, 4L), KeyLane().take(5_000, 0, list).map { it.n })
    }

    /** Feeds the loop lines at the given times and returns what it pressed. */
    private fun run(vararg lines: Pair<Long, String>, until: Long, plugged: Boolean = false): List<String> {
        val out = ArrayList<String>()
        val keys = object : KeyLoop.Keys {
            override fun tap(code: Int) = plugged.also { if (it) out += "tap $code" }
            override fun down(code: Int, downAt: Long, repeat: Int, long: Boolean) { out += "down $code $repeat" }
            override fun up(code: Int, downAt: Long, cancelled: Boolean) { out += "up $code" }
            override fun text(text: String) { out += "text $text" }
            override fun touch(x: Int, y: Int) { out += "touch $x $y" }
        }
        val pipe = PipedWriter()
        val reader = PipedReader(pipe).buffered()
        val loop = thread { KeyLoop(keys) { System.nanoTime() / 1_000_000 }.run(reader) }
        var at = 0L
        for ((time, line) in lines.toList() + (until to "q")) {
            Thread.sleep(time - at)
            at = time
            pipe.write(line + "\n")
            pipe.flush()
        }
        loop.join(3_000)
        assertFalse("the loop did not end", loop.isAlive)
        return out
    }

    @Test fun `a tap is one press`() = assertEquals(listOf("down 20 0", "up 20"), run(0L to "k 20", until = 300))

    @Test fun `a held key is let go when nothing more is heard`() {
        val out = run(0L to "h 20 80", until = 1_500)
        assertEquals("up 20", out.last())
        assertEquals(1, out.count { it.startsWith("up") })
        assertTrue("kept pressing: $out", out.size in 3..9)
    }

    @Test fun `with a remote plugged in a tap goes through it`() = assertEquals(listOf("tap 20"), run(0L to "k 20", until = 100, plugged = true))

    @Test fun `with a remote plugged in a short hold is one tap and nothing is left down`() =
        assertEquals(listOf("tap 20"), run(0L to "h 20 80", 60L to "r 60", until = 150, plugged = true))

    @Test fun `with a remote plugged in a long hold taps first and then repeats`() {
        val out = run(0L to "h 20 80", 300L to "a", 450L to "r 450", until = 600, plugged = true)
        assertEquals(listOf("tap 20", "down 20 0", "down 20 1"), out.take(3))
        assertEquals("up 20", out.last())
        assertEquals(1, out.count { it.startsWith("up") })
    }

    @Test fun `a long press of OK stays one press`() = assertEquals(listOf("down 23 0", "down 23 1", "up 23"), run(0L to "l 23", 300L to "a", 500L to "r 500", until = 600, plugged = true))

    @Test fun `a touch lets go of a held key first`() = assertEquals(listOf("down 20 0", "up 20", "touch 5 9"), run(0L to "h 20 80", 60L to "p 5 9", until = 100))

    @Test fun `text keeps its letters`() = assertEquals(listOf("text Καλημέρα & 1+1"), run(0L to "t " + java.net.URLEncoder.encode("Καλημέρα & 1+1", "UTF-8"), until = 100))

    @Test fun `the TV's keyboard is only closed when it is surely there`() {
        assertTrue(RemoteServer.keyboardShown("  mShowRequested=true mInputShown=true\n  mImeWindowVis=3"))
        assertTrue(RemoteServer.keyboardShown("  mInputShown=true"))
        assertFalse(RemoteServer.keyboardShown("  mInputShown=true\n  mImeWindowVis=0"))
        assertFalse(RemoteServer.keyboardShown("  mInputShown=false\n  mImeWindowVis=3"))
        assertFalse(RemoteServer.keyboardShown(""))
    }

    @Test fun `only names of the home network open the remote`() {
        listOf("192.168.1.20:8770", "tv.local", "remote.home", "tv", "[fe80::1]:8770", "localhost:8770").forEach { assertTrue(it, RemoteServer.homeName(it)) }
        listOf("example.com", "tv.example.org", "evil.example.com:8770", "192.168.1.20.example.com").forEach { assertFalse(it, RemoteServer.homeName(it)) }
    }

    @Test fun `a name of the owner's own opens the remote once it is set, and nothing near it does`() {
        RemoteServer.ownName = "tv.example.org"
        try {
            listOf("tv.example.org", "TV.example.org:443").forEach { assertTrue(it, RemoteServer.homeName(it)) }
            listOf("example.org", "evil.tv.example.org", "tv.example.org.example.com", "tv2.example.org").forEach { assertFalse(it, RemoteServer.homeName(it)) }
        } finally {
            RemoteServer.ownName = ""
        }
    }

    /** Android 13 and before: the newer class is not there. */
    object Works { @JvmStatic fun getInstance(): Any = this }

    /** Android 14 and later: the older class is there, and stops whoever asks from outside an app. */
    object Stops { @JvmStatic fun getInstance(): Any = throw NullPointerException() }

    @Test fun `keys are pressed through whichever class answers`() {
        assertEquals(Works, firstToAnswer(listOf("org.tvfreedom.NotHere", Works::class.java.name)))
        assertEquals(Works, firstToAnswer(listOf(Works::class.java.name, Stops::class.java.name)))
        assertEquals(Works, firstToAnswer(listOf(Stops::class.java.name, Works::class.java.name)))
        assertTrue(runCatching { firstToAnswer(listOf(Stops::class.java.name)) }.isFailure)
    }
}
