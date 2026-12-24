package org.tvfreedom.core.remote

import android.content.Context
import android.util.Log
import dadb.AdbShellPacket
import dadb.AdbShellStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.tvfreedom.core.tv.TvShell
import java.net.URLEncoder

/**
 * The phone remote's hands on the TV: key presses, typed text, and starting
 * apps. All of it goes through the TV's own debugging link (see [TvShell]),
 * because Android gives no app the right to press keys in another app.
 */
object RemoteInput {
    private const val TAG = "tvf-remote"
    private var stream: AdbShellStream? = null
    private val starting = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val ready get() = stream != null

    /** Whether this TV lets the phone have a pointer on it. Known once [ready]. */
    @Volatile var hasPointer = false
        private set

    /** Brings the key presser up. The first time ever, Android asks on the TV whether to allow debugging. */
    suspend fun start(context: Context): Boolean = starting.withLock {
        if (stream != null) return true
        if (TvShell.connect(context) != TvShell.State.Ready) return false
        val apk = context.applicationInfo.sourceDir
        val s = TvShell.open("CLASSPATH=$apk exec app_process /system/bin ${Injector::class.java.name}") ?: return false
        val ok = withTimeoutOrNull(15_000) {
            withContext(Dispatchers.IO) {
                runCatching {
                    while (true) {
                        val p = s.read()
                        if (p is AdbShellPacket.StdOut && String(p.payload).contains("ready")) {
                            hasPointer = String(p.payload).contains("mouse")
                            return@runCatching true
                        }
                        if (p is AdbShellPacket.Exit) return@runCatching false
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }.getOrDefault(false)
            }
        } ?: false
        if (!ok) {
            Log.w(TAG, "the key presser did not start")
            runCatching { s.close() }
            return false
        }
        stream = s
        Log.i(TAG, "key presser ready")
        // Some TVs, TCL's among them, keep an app from coming back by itself after a restart or an update unless it is allowed to.
        // Others do not know the setting and say so, which changes nothing.
        TvShell.run("appops set ${context.packageName} APP_AUTO_START allow")
        true
    }

    /** Starts it in the background, for callers that cannot wait. */
    fun wake(context: Context) {
        val ctx = context.applicationContext
        scope.launch { start(ctx) }
    }

    /** For a phone that looks in: with the link already up, its first press should not have to wait. Asks nothing on the TV. */
    fun beReady(context: Context) {
        if (stream == null && !starting.isLocked && TvShell.state == TvShell.State.Ready) wake(context)
    }

    private fun write(line: String): Boolean = synchronized(this) {
        val s = stream ?: return false
        try {
            s.write(line + "\n")
            true
        } catch (e: Exception) {
            Log.w(TAG, "lost the key presser: ${e.message}")
            runCatching { s.close() }
            stream = null
            false
        }
    }

    // Whose finger is on the held key. Another phone cannot keep it down or let it go.
    private var holder: Any? = null

    fun key(code: Int): Boolean = synchronized(this) {
        holder = null
        write("k $code")
    }

    fun text(text: String): Boolean = synchronized(this) {
        holder = null
        write("t " + URLEncoder.encode(text, "UTF-8"))
    }

    /** Holds a key down. It repeats, speeding up until steps are [fastest] ms apart; with 0 it is one long press. */
    fun hold(owner: Any, code: Int, fastest: Int): Boolean = synchronized(this) {
        holder = owner
        write(if (fastest > 0) "h $code $fastest" else "l $code")
    }

    /** The finger is still there. Without this every now and then, the key is let go (see [KeyLoop]). */
    fun stillHeld(owner: Any): Boolean = synchronized(this) { holder !== owner || write("a") }

    /** The finger lifted, [ms] after the key went down. */
    fun release(owner: Any, ms: Long): Boolean = synchronized(this) {
        if (holder !== owner) return true
        holder = null
        write("r $ms")
    }

    fun point(dx: Int, dy: Int, wheel: Int): Boolean = write("m $dx $dy $wheel")

    /** One touch on the screen, in pixels. */
    fun touch(x: Int, y: Int): Boolean = synchronized(this) {
        holder = null
        write("p $x $y")
    }

    /** "click", "down" or "up", or "show" and "hide" for the pointer itself. */
    fun pointerButton(what: String): Boolean = write(if (what == "hide") "v" else "b $what")

    /** One message from the touch pad: how far the finger went, the wheel, and what the button does after it. */
    fun pointer(dx: Int, dy: Int, wheel: Int, button: String): Boolean =
        (dx == 0 && dy == 0 && wheel == 0 || point(dx, dy, wheel)) && (button !in BUTTONS || pointerButton(button))

    private val BUTTONS = setOf("click", "down", "up", "show", "hide", "alive")

    /** Runs one shell command, for starting an app or opening a link. */
    suspend fun shell(context: Context, command: String, long: Boolean = false): Boolean {
        if (TvShell.connect(context) != TvShell.State.Ready) return false
        return (if (long) TvShell.runLong(command) else TvShell.run(command)).ok
    }
}

/**
 * The order of one phone's presses.
 *
 * The page numbers its presses and sends every one the TV has not confirmed
 * yet, over a few requests at once. So a request may overtake another, get
 * lost or be sent twice, and each press is still carried out once, in order.
 * Presses held up on the way for over a second are dropped: nobody wants
 * them any more. Typed text is kept.
 */
internal class KeyLane {
    class Press(val n: Long, val at: Long, val key: String, val act: String, val ms: Long, val text: String, val keep: Boolean)

    /** The number of the hold that is running, or 0. */
    var holding = 0L

    private var last = 0L
    private var nearest = Long.MAX_VALUE
    private val clocks = Any()

    /** How far the phone's clock is from this one, by the quickest request so far. Asked for as soon as a request is in. */
    fun offset(arrived: Long, sent: Long): Long = synchronized(clocks) {
        nearest = minOf(nearest, arrived - sent)
        nearest
    }

    /** The presses still to be carried out. Call it, and carry them out, while holding this lane's lock. */
    fun take(arrived: Long, offset: Long, presses: List<Press>): List<Press> {
        val fresh = presses.filter { it.n > last }.sortedBy { it.n }
        last = fresh.lastOrNull()?.n ?: return emptyList()
        val timely = fresh.filter { it.keep || it.act == "up" || arrived - offset - it.at <= LATE }
        // A repeat that is already over when it gets here is not started at all.
        return timely.filterNot { p -> p.act == "hold" && p.key != "ok" && timely.any { it.n > p.n } }
    }

    private companion object {
        const val LATE = 1000L
    }
}
