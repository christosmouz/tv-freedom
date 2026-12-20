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
                        if (p is AdbShellPacket.StdOut && String(p.payload).contains("ready")) return@runCatching true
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
        true
    }

    /** Starts it in the background, for callers that cannot wait. */
    fun wake(context: Context) {
        val ctx = context.applicationContext
        scope.launch { start(ctx) }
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

    fun key(code: Int) = write("k $code")

    fun text(text: String) = write("t " + URLEncoder.encode(text, "UTF-8"))

    /** Runs one shell command, for starting an app or opening a link. */
    suspend fun shell(context: Context, command: String): Boolean {
        if (TvShell.connect(context) != TvShell.State.Ready) return false
        return TvShell.run(command).ok
    }
}
