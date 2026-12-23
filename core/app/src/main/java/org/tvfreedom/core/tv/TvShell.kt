package org.tvfreedom.core.tv

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * A command line on this TV, reached from the TV itself.
 *
 * Android's debugging service listens on the TV's own network port. The app
 * connects to it the way a computer would, over the loopback address, so the
 * things that used to need a computer and a cable (turning packages off and
 * on, the grants in Setup) can be done from the sofa. Android asks the owner
 * once, on screen, whether to allow it. The key that proves who is asking
 * stays in the app's private storage.
 *
 * Ticking "Always allow" in that question is what lets later visits connect
 * without asking. Some sets do not remember it (the Android 12 TV emulator
 * forgets it for every client, the stock adb included); there the question
 * simply comes back each time.
 *
 * It only works while debugging over the network is switched on in the TV's
 * developer options. Sets that only offer the newer paired "wireless
 * debugging" are not covered.
 */
object TvShell {
    private const val TAG = "tvf-shell"
    private const val HOST = "127.0.0.1"
    private const val PORT = 5555
    private const val APPROVAL_WAIT_MS = 90_000
    /** How long after the question closes a yes may still be on its way. */
    private const val ANSWER_MS = 3_000L
    private const val START_WAIT_MS = 75_000L
    /** Faster than anyone can read the question and answer it. */
    private const val NO_QUESTION_MS = 1_000L

    enum class State {
        /** Not tried yet. */
        Idle,
        /** Connecting; Android may be showing its "Allow debugging?" question. */
        Asking,
        Ready,
        /** Debugging over the network is off. */
        Off,
        /** The owner said no, or did not answer. */
        Refused,
    }

    var state by mutableStateOf(State.Idle)
        private set

    class Out(val text: String, val ok: Boolean)

    private var link: Dadb? = null
    /** The socket Android is asking about right now. */
    @Volatile private var asking: Socket? = null
    private var refusedAt = 0L
    private val lock = Mutex()

    /** True once the owner has allowed this app before, so connecting again asks nothing. */
    fun allowedBefore(context: Context) = File(context.filesDir, "adb/ok").exists()

    /** True when the debugging service is listening. Asks nothing of the owner. */
    suspend fun listening(): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(HOST, PORT), 1500) } }.isSuccess
    }

    /**
     * Connects. The first time, Android asks the owner on screen; this waits for the answer.
     * It runs to its end even when the page that asked is gone, so the lock is never left
     * held. Everyone who was waiting takes the same no, instead of asking again in turn.
     */
    suspend fun connect(context: Context): State = lock.withLock {
        when {
            state == State.Ready && link != null -> State.Ready
            // Sooner than anyone can press a button: this caller was waiting too.
            state == State.Refused && SystemClock.elapsedRealtime() - refusedAt < NO_QUESTION_MS -> State.Refused
            else -> withContext(NonCancellable + Dispatchers.IO) {
                state = State.Asking
                state = runCatching { connectNow(context) }.getOrElse {
                    Log.w(TAG, "connect failed: ${it.message}")
                    refusedAt = SystemClock.elapsedRealtime()
                    State.Refused
                }
                state
            }
        }
    }

    private suspend fun connectNow(context: Context): State {
        if (!listening()) return State.Off
        val dir = File(context.filesDir, "adb").apply { mkdirs() }
        // Exists once Android has let this app in without asking.
        val always = File(dir, "always")
        // Right after a start the home screen would open on top of Android's question, and nobody could answer it.
        if (!always.exists()) delay(START_WAIT_MS - SystemClock.elapsedRealtime())
        val private = File(dir, "adbkey")
        val public = File(dir, "adbkey.pub")
        if (!private.exists() || !public.exists()) AdbKeyPair.generate(private, public)
        val keys = AdbKeyPair.read(private, public)
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(HOST, PORT), 1500)
            // Reading from the TV blocks until the owner says yes. A no is never
            // sent, so closing the socket is what ends the wait.
            socket.soTimeout = APPROVAL_WAIT_MS
            val asked = SystemClock.elapsedRealtime()
            asking = socket
            val adb = AdbLink.over(socket, keys)
            asking = null
            socket.soTimeout = 0
            if (SystemClock.elapsedRealtime() - asked < NO_QUESTION_MS) always.createNewFile()
            val new = Link(adb)
            if (!new.shell("echo tvf-ready").output.contains("tvf-ready")) error("no answer to a command")
            File(dir, "ok").createNewFile()
            link = new
            return State.Ready
        } catch (e: Exception) {
            asking = null
            runCatching { socket.close() }
            always.delete()
            throw e
        }
    }

    /**
     * Call when a page is in front again. Android's question is then no longer
     * on screen, so a yes arrives at once and a wait that goes on was a no.
     */
    suspend fun questionClosed() {
        val open = asking ?: return
        delay(ANSWER_MS)
        if (asking === open) withContext(Dispatchers.IO) { runCatching { open.close() } }
    }

    /**
     * One connection to the TV. Dadb's own would connect again by itself after
     * a break, and wait for the owner with nothing to end the wait.
     */
    private class Link(private val adb: AdbLink) : Dadb {
        override fun open(destination: String) = adb.open(destination)
        override fun supportsFeature(feature: String) = adb.supportsFeature(feature)
        override fun close() = adb.close()
    }

    /** Starts a command that keeps running and takes input, such as the phone remote's key presser. */
    suspend fun open(command: String): dadb.AdbShellStream? = withContext(Dispatchers.IO) {
        val dadb = link ?: return@withContext null
        runCatching { dadb.openShell(command) }.onFailure { Log.w(TAG, "open failed: ${it.message}") }.getOrNull()
    }

    /** Runs one command. Not ok when the link is down or the command failed. */
    suspend fun run(command: String): Out = lock.withLock {
        val dadb = link ?: return Out("not connected", false)
        withContext(Dispatchers.IO) {
            try {
                val r = dadb.shell(command)
                Out(r.allOutput.trim(), r.exitCode == 0)
            } catch (e: Exception) {
                Log.w(TAG, "command failed: ${e.message}")
                runCatching { dadb.close() }
                link = null
                state = State.Idle
                Out(e.message ?: "lost contact with the TV", false)
            }
        }
    }
}
