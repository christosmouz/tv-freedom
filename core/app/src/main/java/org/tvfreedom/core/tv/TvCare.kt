package org.tvfreedom.core.tv

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What an app takes up, and when it was last opened. Zero means that the TV did not say. */
class AppUse(val bytes: Long, val lastUsed: Long)

/**
 * For a TV that got slow: restart it, and let Android throw away what apps can
 * make again. Both go over the TV's own link, and both say only what was seen
 * to happen.
 */
object TvCare {
    private const val TAG = "tvf-care"
    private const val NO_LINK = "One step is left on the TV: open Settings, This TV, Control of this TV"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var clearing by mutableStateOf(false)
        private set

    /** What the last clearing came to, in words. Empty before the first one. */
    var cleared by mutableStateOf("")
        private set

    var restarting by mutableStateOf(false)
        private set

    /** Null when the TV is about to restart, or else why not. */
    fun restart(context: Context): String? {
        val ctx = context.applicationContext
        if (restarting) return null
        // Halfway through turning apps off, a restart would leave the owner guessing.
        if (CleanupWork.desk(ctx).busy) return Desk.BUSY
        if (TvShell.state != TvShell.State.Ready) return NO_LINK
        restarting = true
        scope.launch {
            delay(600) // a phone gets its answer first
            // This one tells every app that the TV goes down, which is when a trial puts its apps back.
            val out = TvShell.run("svc power reboot")
            Log.i(TAG, "restart: ${out.ok}")
            delay(20_000)
            restarting = false
        }
        return null
    }

    fun clear(context: Context): String? {
        val ctx = context.applicationContext
        if (clearing) return null
        if (TvShell.state != TvShell.State.Ready) return NO_LINK
        clearing = true
        scope.launch {
            try {
                val before = free()
                // More than any TV has, so Android goes through every app's temporary files.
                TvShell.run("pm trim-caches 999G")
                delay(1_200)
                cleared = freed(free() - before)
            } finally {
                clearing = false
            }
        }
        return null
    }

    private suspend fun free() = withContext(Dispatchers.IO) { StatFs(Environment.getDataDirectory().path).availableBytes }

    internal fun freed(bytes: Long) = if (bytes < 1_000_000) "Nothing to clear" else "${size(bytes)} freed just now"

    fun sinceStart(now: Long = System.currentTimeMillis(), up: Long = SystemClock.elapsedRealtime()): String = when (val d = days(now - up, now)) {
        0 -> "Restarted today"
        1 -> "1 day since the last restart"
        else -> "$d days since the last restart"
    }

    /** Midnights between the two. */
    internal fun days(from: Long, to: Long): Int {
        fun noon(t: Long) = Calendar.getInstance().apply {
            timeInMillis = t
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return ((noon(to) - noon(from) + 43_200_000) / 86_400_000).toInt().coerceAtLeast(0)
    }

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1f GB".format(java.util.Locale.US, bytes / 1e9)
        else -> "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
    }

    /** "212 MB, used today". What the TV did not say is left out. */
    fun about(use: AppUse?, now: Long = System.currentTimeMillis()): String {
        if (use == null) return ""
        val used = if (use.lastUsed <= 0) null else when (val d = days(use.lastUsed, now)) {
            0 -> "used today"
            1 -> "used yesterday"
            in 2..44 -> "used $d days ago"
            else -> "used ${(d + 15) / 30} months ago"
        }
        return listOfNotNull(size(use.bytes).takeIf { use.bytes > 0 }, used).joinToString(", ").replaceFirstChar { it.uppercase() }
    }

    /** Android tells only an app that may see what is used. With control of the TV this app gives itself that right. */
    private suspend fun allowed(context: Context): Boolean {
        fun yes(): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java)
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }
        if (yes()) return true
        return TvShell.state == TvShell.State.Ready && TvShell.run("appops set ${context.packageName} GET_USAGE_STATS allow").ok && yes()
    }

    /** Size and last use of [pkgs]. An app Android says nothing about is missing. */
    suspend fun use(context: Context, pkgs: List<String>): Map<String, AppUse> = withContext(Dispatchers.IO) {
        if (!allowed(context)) return@withContext emptyMap()
        val now = System.currentTimeMillis()
        val sizes = context.getSystemService(StorageStatsManager::class.java)
        val opened = runCatching { context.getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(now - 730L * 86_400_000, now) }.getOrDefault(emptyMap())
        pkgs.mapNotNull { pkg ->
            val bytes = runCatching { sizes.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle()).run { appBytes + dataBytes } }.getOrDefault(0)
            // Never opened comes back as the year 1970.
            val last = opened[pkg]?.lastTimeUsed?.takeIf { it > 1_000_000_000_000 } ?: 0
            if (bytes <= 0 && last <= 0) null else pkg to AppUse(bytes, last)
        }.toMap()
    }
}
