package org.tvfreedom.core.remote

import android.content.Context
import android.util.Log
import dadb.AdbShellPacket
import dadb.AdbShellStream
import kotlinx.coroutines.runBlocking
import org.tvfreedom.core.tv.TvShell
import kotlin.concurrent.thread

/**
 * The TV's screen, for a paired phone to look at. Pictures are taken only
 * while a phone asks for them, and the helper that takes them is stopped a
 * few seconds after the last one.
 */
object Mirror {
    private const val TAG = "tvf-remote"
    private var stream: AdbShellStream? = null
    private var pending = ByteArray(0)
    private var slow = false
    private var last: ByteArray? = null
    private var lastWidth = 0
    private var lastAt = 0L
    private var watching = false

    @Synchronized
    fun frame(context: Context, width: Int): ByteArray? {
        val now = System.currentTimeMillis()
        // Two phones watching share one picture instead of doubling the TV's work.
        last?.let { if (now - lastAt < 50 && lastWidth == width) return it }
        val s = stream ?: start(context) ?: return null
        return try {
            s.write("s $width 55\n")
            val head = take(s, 4)
            val n = ((head[0].toInt() and 255) shl 24) or ((head[1].toInt() and 255) shl 16) or ((head[2].toInt() and 255) shl 8) or (head[3].toInt() and 255)
            if (n <= 0 || n > 8 * 1024 * 1024) return null
            take(s, n).also {
                last = it
                lastWidth = width
                lastAt = System.currentTimeMillis()
            }
        } catch (e: Exception) {
            Log.w(TAG, "lost the screen helper: ${e.message}")
            close()
            // If the quick way took the helper down, the next start uses the system's own screenshot command.
            slow = true
            null
        }
    }

    private fun start(context: Context): AdbShellStream? {
        val s = runBlocking {
            if (TvShell.connect(context) != TvShell.State.Ready) return@runBlocking null
            TvShell.open("CLASSPATH=${context.applicationInfo.sourceDir} exec app_process /system/bin ${ScreenGrab::class.java.name}" + if (slow) " slow" else "")
        } ?: return null
        pending = ByteArray(0)
        return try {
            // "ready" and a line end, before the first picture.
            take(s, 6)
            stream = s
            watch()
            s
        } catch (e: Exception) {
            runCatching { s.close() }
            null
        }
    }

    /** Reads exactly [n] bytes of what the helper printed. */
    private fun take(s: AdbShellStream, n: Int): ByteArray {
        while (pending.size < n) {
            when (val p = s.read()) {
                is AdbShellPacket.StdOut -> pending += p.payload
                is AdbShellPacket.Exit -> throw IllegalStateException("the helper stopped")
                else -> {}
            }
        }
        val got = pending.copyOfRange(0, n)
        pending = pending.copyOfRange(n, pending.size)
        return got
    }

    private fun close() {
        runCatching { stream?.close() }
        stream = null
        last = null
    }

    /** Stops the helper once nobody has asked for a picture for a while. */
    private fun watch() {
        if (watching) return
        watching = true
        thread(isDaemon = true, name = "tvf-mirror") {
            while (true) {
                Thread.sleep(5_000)
                synchronized(this) {
                    if (stream != null && System.currentTimeMillis() - lastAt > 15_000) {
                        runCatching { stream?.write("q\n") }
                        close()
                    }
                    if (stream == null) {
                        watching = false
                        return@thread
                    }
                }
            }
        }
    }
}
