package org.tvfreedom.core.tv

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File

/**
 * Notices an app that keeps stopping at its start. This app is the home
 * screen, and with Google's own turned off there would be nothing else to show.
 *
 * It counts starts, not errors, so it does not matter how the app ended. The
 * fourth start within two minutes means the three before it did not last.
 */
internal object Starts {
    private const val WITHIN_MS = 2 * 60_000L
    private const val STOPS = 3

    /** Called before anything else of the app runs. */
    fun check(context: Context) {
        val file = File(context.filesDir, "starts")
        val boot = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(0)
        val before = runCatching { file.readText() }.getOrDefault("")
        val (keep, failing) = next(before, SystemClock.elapsedRealtime(), boot)
        runCatching { file.writeText(keep) }
        if (!failing) return
        Log.w("tvf-starts", "started $STOPS times in two minutes and stopped each time")
        Cleanup.rescueHome(context)
    }

    /** The app is about to start again because the owner asked for it. That is no stop to count. */
    fun onPurpose(context: Context) {
        runCatching { File(context.filesDir, "starts").delete() }
    }

    /** What to write down for the next start, and whether this one follows three that did not last. */
    fun next(before: String, now: Long, boot: Int): Pair<String, Boolean> {
        val recent = before.lines().mapNotNull { line ->
            val (b, at) = line.split(' ').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            at.takeIf { b == boot.toLong() && it <= now && now - it <= WITHIN_MS }
        }
        // Starts counting again after it has acted.
        if (recent.size >= STOPS) return "" to true
        return (recent + now).joinToString("\n") { "$boot $it" } to false
    }
}
