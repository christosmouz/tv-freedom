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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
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

    /** True while a question would come too early, because the TV has only just started. It follows by itself. */
    var settling by mutableStateOf(false)
        private set

    class Out(val text: String, val ok: Boolean)

    private var link: Dadb? = null
    /** The socket Android is asking about right now. */
    @Volatile private var asking: Socket? = null
    private var refusedAt = 0L
    private val lock = Mutex()

    /** True once the owner has allowed this app before, so connecting again asks nothing. */
    fun allowedBefore(context: Context) = File(context.filesDir, "adb/ok").exists()

    /** True when Android let this app in without asking the last time, so connecting again shows nothing. */
    fun quiet(context: Context) = File(context.filesDir, "adb/always").exists()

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
                if (state == State.Ready) Cleanup.linked(context)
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
        if (!always.exists() && SystemClock.elapsedRealtime() < START_WAIT_MS) try {
            settling = true
            delay(START_WAIT_MS - SystemClock.elapsedRealtime())
        } finally {
            settling = false
        }
        val question = Question()
        val keys = keys(dir) { Log.w(TAG, "the key cannot be read, making a new one: ${it.message}") }
        val socket = object : Socket() {
            override fun getOutputStream() = question.watch(super.getOutputStream())
        }
        // Several TVs take a key they do not know without a question. Then the answer is there at once.
        var asked = false
        try {
            socket.connect(InetSocketAddress(HOST, PORT), 1500)
            // Reading from the TV blocks until the owner says yes. A no is never
            // sent, so closing the socket is what ends the wait.
            socket.soTimeout = APPROVAL_WAIT_MS
            val since = SystemClock.elapsedRealtime()
            asking = socket
            val adb = AdbLink.over(socket, keys)
            asking = null
            socket.soTimeout = 0
            asked = question.put && SystemClock.elapsedRealtime() - since >= NO_QUESTION_MS
            if (asked) always.delete() else always.createNewFile()
            val new = Link(adb)
            if (!new.shell("echo tvf-ready").output.contains("tvf-ready")) error("no answer to a command")
            File(dir, "ok").createNewFile()
            link = new
            Cleanup.answered(context, asked, up = true)
            return State.Ready
        } catch (e: Exception) {
            asking = null
            runCatching { socket.close() }
            // Only a question that stayed open means the TV has forgotten this app. A link that broke does not.
            if (question.put) {
                always.delete()
                Cleanup.answered(context, asked = true, up = false)
            }
            throw e
        }
    }

    /**
     * The key Android knows this app by. When the power went right after it was made, the files can be there without what
     * was in them. Such a key never works again, so a new one takes its place, and Android asks once more.
     */
    internal fun keys(dir: File, damaged: (Throwable) -> Unit = {}): AdbKeyPair {
        val private = File(dir, "adbkey")
        val public = File(dir, "adbkey.pub")
        fun read() = AdbKeyPair.read(private, public).also { check(public.readText().startsWith("QAAAA")) { "no public key" } }
        if (private.exists() && public.exists()) {
            runCatching { return read() }.onFailure(damaged)
        }
        // The two belong together: with one of them gone, both are made again.
        listOf("ok", "always", private.name, public.name).forEach { File(dir, it).delete() }
        val made = listOf(private, public).map { File(dir, it.name + ".new") }
        AdbKeyPair.generate(made[0], made[1])
        // On the disk before it gets its name: a plug may be pulled at any moment.
        for (new in made) RandomAccessFile(new, "rw").use { it.fd.sync() }
        check(made[0].renameTo(private) && made[1].renameTo(public)) { "the key could not be kept" }
        return read()
    }

    /**
     * Notices when Android has to ask the owner. A key the TV knows is let in on its signature. Only when that is not
     * enough does the app send the key itself, and that is what makes Android ask.
     */
    internal class Question {
        @Volatile var put = false
            private set
        private var seen = 0

        fun watch(to: OutputStream): OutputStream = object : FilterOutputStream(to) {
            override fun write(b: Int) {
                look(b.toByte())
                out.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                if (!put) for (i in off until off + len) look(b[i])
                out.write(b, off, len)
            }
        }

        private fun look(b: Byte) {
            seen = if (b == KEY[seen]) seen + 1 else if (b == KEY[0]) 1 else 0
            if (seen == KEY.size) {
                put = true
                seen = 0
            }
        }

        private companion object {
            /** How the message begins: the command AUTH, and 3 for "this is my key". */
            val KEY = "AUTH".toByteArray() + byteArrayOf(3, 0, 0, 0)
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

    /**
     * Runs a command that takes long, such as installing an app, beside all the others. One at a time in [run]
     * would leave the phone's buttons waiting for it.
     */
    suspend fun runLong(command: String): Out = withContext(Dispatchers.IO) {
        val dadb = link ?: return@withContext Out("not connected", false)
        try {
            val r = dadb.shell(command)
            Out(r.allOutput.trim(), r.exitCode == 0)
        } catch (e: Exception) {
            Log.w(TAG, "long command failed: ${e.message}")
            Out(e.message ?: "lost contact with the TV", false)
        }
    }

    /** Runs one command. Not ok when the link is down or the command failed. */
    suspend fun run(command: String): Out = lock.withLock {
        val dadb = link ?: return Out("not connected", false)
        withContext(Dispatchers.IO) {
            try {
                // A command that hangs would hold up everything after it, Keep and Put back too.
                val r = orClose(limit(command), { runCatching { dadb.close() } }) { dadb.shell(command) }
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

    /** Installing a large app can take minutes. Nothing else should take one. */
    internal fun limit(command: String) = if ("pm install" in command || "pm uninstall" in command) 15 * 60_000L else 60_000L

    /** Runs [block], which waits on the link. After [ms] the link is closed, and that ends the wait with an error. */
    internal suspend fun <T> orClose(ms: Long, close: () -> Unit, block: () -> T): T = coroutineScope {
        val watch = launch(Dispatchers.IO) {
            delay(ms)
            close()
        }
        try {
            block()
        } finally {
            watch.cancel()
        }
    }
}
