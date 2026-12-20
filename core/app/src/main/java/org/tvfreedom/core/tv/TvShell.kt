package org.tvfreedom.core.tv

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dadb.AdbKeyPair
import dadb.Dadb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    private const val APPROVAL_WAIT_MS = 90_000L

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
    private val lock = Mutex()

    /** True once the owner has allowed this app before, so connecting again asks nothing. */
    fun allowedBefore(context: Context) = File(context.filesDir, "adb/ok").exists()

    /** True when the debugging service is listening. Asks nothing of the owner. */
    suspend fun listening(): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(HOST, PORT), 1500) } }.isSuccess
    }

    /** Connects. The first time, Android asks the owner on screen; this waits for the answer. */
    suspend fun connect(context: Context): State = lock.withLock {
        if (state == State.Ready && link != null) return State.Ready
        state = State.Asking
        val result = withContext(Dispatchers.IO) {
            if (!runCatching { Socket().use { it.connect(InetSocketAddress(HOST, PORT), 1500) } }.isSuccess) return@withContext State.Off
            val dir = File(context.filesDir, "adb").apply { mkdirs() }
            val private = File(dir, "adbkey")
            val public = File(dir, "adbkey.pub")
            try {
                if (!private.exists() || !public.exists()) AdbKeyPair.generate(private, public)
                val dadb = Dadb.create(HOST, PORT, AdbKeyPair.read(private, public))
                // Reading from the TV blocks until the owner answers. Closing the link ends the wait.
                val watchdog = launch {
                    delay(APPROVAL_WAIT_MS)
                    runCatching { dadb.close() }
                }
                val answer = try {
                    dadb.shell("echo tvf-ready").output
                } finally {
                    watchdog.cancel()
                }
                if (answer.contains("tvf-ready")) {
                    runCatching { File(dir, "ok").createNewFile() }
                    link = dadb
                    State.Ready
                } else {
                    runCatching { dadb.close() }
                    State.Refused
                }
            } catch (e: Exception) {
                Log.w(TAG, "connect failed: ${e.message}")
                State.Refused
            }
        }
        state = result
        result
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
