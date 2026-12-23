package org.tvfreedom.core.remote

import android.content.Context
import android.util.Log
import dadb.AdbShellPacket
import dadb.AdbShellStream
import kotlinx.coroutines.runBlocking
import org.tvfreedom.core.tv.TvShell
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The TV's screen, for a paired phone to look at.
 *
 * One helper in the debugging shell ([ScreenGrab]) makes the pictures, and
 * everyone who watches gets the same ones. It only films while somebody
 * watches, and is stopped a few seconds after the last one left.
 */
object Mirror {
    private const val TAG = "tvf-remote"
    private const val IDLE = 10_000L // the helper is stopped this long after its last use
    private const val MAX_VIEWERS = 4

    private val viewers = ArrayList<Viewer>()
    @Volatile private var helper: Helper? = null
    private var usedAt = 0L
    private var slow = false
    private var films = true // false once this TV has shown that it cannot film its screen
    private var filming = 0 to 0
    private var picturing = 0
    private var askedAt = 0L
    private var watching = false

    private val asking = Any()
    private var last: ByteArray? = null
    private var lastWidth = 0
    private var lastAt = 0L

    /** One picture, for a page that asks for them one at a time. */
    fun frame(context: Context, width: Int): ByteArray? = synchronized(asking) {
        // Two phones watching share one picture instead of doubling the TV's work.
        last?.let { if (System.currentTimeMillis() - lastAt < 50 && lastWidth == width) return it }
        val h = synchronized(this) {
            usedAt = System.currentTimeMillis()
            ready(context)
        } ?: return null
        h.single.clear()
        if (!h.tell("s $width 55")) return null
        val bytes = h.single.poll(5, TimeUnit.SECONDS)
        if (bytes == null) {
            // If the quick way took the helper down, the next start uses the system's own screenshot command.
            slow = true
            h.close()
        }
        return bytes?.takeIf { it.isNotEmpty() }?.also {
            last = it
            lastWidth = width
            lastAt = System.currentTimeMillis()
        }
    }

    /** False when the TV cannot show its screen right now. */
    @Synchronized
    fun prepare(context: Context): Boolean {
        usedAt = System.currentTimeMillis()
        return ready(context) != null
    }

    /** Sends the live screen to one phone until it leaves. [hangUp] must end a write that is stuck. */
    fun watch(context: Context, id: String, width: Int, film: Boolean, out: OutputStream, hangUp: () -> Unit) {
        val v = Viewer(id, width, film, hangUp)
        synchronized(this) {
            viewers.filter { it.id == id }.forEach { drop(it) }
            while (viewers.size >= MAX_VIEWERS) drop(viewers.first())
            viewers += v
            tune()
        }
        try {
            while (!v.gone) {
                // The helper can be lost, with the debugging link for one. Whoever still watches brings it back.
                if (helper == null) synchronized(this) { if (!v.gone && ready(context) == null) drop(v) }
                v.next()?.let { out.write(it) }
            }
        } finally {
            synchronized(this) { drop(v) }
        }
    }

    /**
     * A phone says how far it got, which tells how fast its link is. It may
     * also ask for another size, or for a full picture when it lost its place.
     */
    @Synchronized
    fun heard(id: String, number: Int, width: Int?, refresh: Boolean): Boolean {
        val v = viewers.firstOrNull { it.id == id } ?: return false
        v.heard(number)
        if (width != null) v.wide(width)
        if (refresh) v.lost()
        tune()
        return true
    }

    @Synchronized
    fun leave(id: String) = viewers.filter { it.id == id }.forEach { drop(it) }

    /** Ends every live picture, when the phones they went to are no longer welcome. */
    @Synchronized
    fun dropAll() = viewers.toList().forEach { drop(it) }

    private fun drop(v: Viewer) {
        v.gone = true
        v.hangUp()
        if (viewers.remove(v)) {
            usedAt = System.currentTimeMillis()
            tune()
        }
    }

    /** Tells the helper what the phones that are watching need: the widest picture, at a rate the slowest link can carry. */
    private fun tune() {
        val h = helper ?: return
        val (film, still) = viewers.partition { it.film && films }
        val width = film.maxOfOrNull { it.width } ?: 0
        val want = width to (film.minOfOrNull { it.kbps } ?: 0)
        if (want != filming) {
            // A new size starts with a full picture by itself.
            filming = want
            h.tell("v ${want.first} ${want.second}")
        }
        val pictures = still.maxOfOrNull { it.width } ?: 0
        if (pictures != picturing) {
            picturing = pictures
            h.tell("j $pictures 50")
        }
        val now = System.currentTimeMillis()
        if (film.any { it.wantsWhole } && now - askedAt > 400) {
            askedAt = now
            h.tell("k")
        }
    }

    private fun arrived(h: Helper, p: ScreenPacket) {
        when (p.type) {
            ScreenPacket.SINGLE -> h.single.offer(p.body)
            ScreenPacket.FILM, ScreenPacket.PICTURE -> synchronized(this) {
                val film = p.type == ScreenPacket.FILM
                viewers.forEach { if ((it.film && films) == film) it.offer(p) }
                tune()
            }
            ScreenPacket.NO_FILM -> synchronized(this) {
                Log.w(TAG, "this TV cannot film its screen, sending pictures")
                films = false
                tune()
            }
        }
    }

    private fun ready(context: Context): Helper? {
        helper?.let { return it }
        val s = runBlocking {
            if (TvShell.connect(context) != TvShell.State.Ready) return@runBlocking null
            TvShell.open("CLASSPATH=${context.applicationInfo.sourceDir} exec app_process /system/bin ${ScreenGrab::class.java.name}" + if (slow) " slow" else "")
        } ?: return null
        val h = Helper(s)
        try {
            if (h.read().type != ScreenPacket.READY) throw IllegalStateException("no hello")
        } catch (e: Exception) {
            Log.w(TAG, "the screen helper did not start: ${e.message}")
            h.close()
            return null
        }
        helper = h
        filming = 0 to 0
        picturing = 0
        thread(isDaemon = true, name = "tvf-mirror") {
            try {
                while (true) arrived(h, h.read())
            } catch (e: Exception) {
                lost(h, e)
            }
        }
        tend()
        tune()
        return h
    }

    @Synchronized
    private fun lost(h: Helper, why: Exception) {
        h.close()
        if (helper !== h) return
        helper = null
        Log.w(TAG, "lost the screen helper: ${why.message}")
        // A helper that dies early each time it films is taken down by filming.
        if (filming.first != 0 && System.currentTimeMillis() - h.since < 10_000 && ++crashes >= 2) films = false
    }

    private var crashes = 0

    /** Looks after the helper: it hears from the app while somebody watches, and is stopped when nobody does. */
    private fun tend() {
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "tvf-mirror-tend") {
            while (true) {
                Thread.sleep(2_000)
                synchronized(this) {
                    viewers.filter { it.silent }.forEach { drop(it) }
                    val h = helper
                    if (viewers.isEmpty() && System.currentTimeMillis() - usedAt > IDLE) {
                        helper = null
                        last = null
                        h?.tell("q")
                        h?.close()
                        watching = false
                        return@thread
                    }
                    h?.tell("p")
                }
            }
        }
    }

    /** The helper's end of the debugging link. */
    private class Helper(private val stream: AdbShellStream) {
        val since = System.currentTimeMillis()
        val single = ArrayBlockingQueue<ByteArray>(1)
        private var chunk = ByteArray(0)
        private var at = 0

        @Synchronized
        fun tell(line: String): Boolean = runCatching { stream.write(line + "\n") }.isSuccess

        fun close() {
            runCatching { stream.close() }
        }

        fun read(): ScreenPacket {
            val head = ByteBuffer.wrap(take(ScreenPacket.HEAD))
            val type = (head.get().toInt() and 255).toChar()
            val flags = head.get().toInt()
            head.short
            val time = head.int.toLong() and 0xffffffffL
            val size = head.int
            if (size !in 0..ScreenPacket.MAX) throw IllegalStateException("not a picture")
            return ScreenPacket(type, flags, time, take(size))
        }

        /** Reads exactly [n] bytes of what the helper printed. */
        private fun take(n: Int): ByteArray {
            val got = ByteArray(n)
            var have = 0
            while (have < n) {
                if (at == chunk.size) {
                    when (val p = stream.read()) {
                        is AdbShellPacket.StdOut -> { chunk = p.payload; at = 0 }
                        is AdbShellPacket.StdError -> Log.w(TAG, "screen helper: ${String(p.payload).trim()}")
                        is AdbShellPacket.Exit -> throw IllegalStateException("the helper stopped")
                    }
                    continue
                }
                val part = minOf(n - have, chunk.size - at)
                chunk.copyInto(got, have, at, at + part)
                at += part
                have += part
            }
            return got
        }
    }
}
