package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.delay
import org.tvfreedom.core.BuildConfig
import org.tvfreedom.core.home.HomeKeyService

/** The TV this app runs on, for [CleanupEngine]. */
internal class ThisTv(private val context: Context) : Tv {
    private val pm = context.packageManager
    private val sp = context.getSharedPreferences("tvf_cleanup", Context.MODE_PRIVATE)

    override val me: String = context.packageName
    override val sdk = Build.VERSION.SDK_INT
    override val linked get() = TvShell.state == TvShell.State.Ready
    override val quiet get() = TvShell.quiet(context)
    override val debuggingOff
        get() = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 0 }.getOrDefault(false)

    override suspend fun run(command: String) = TvShell.run(command)

    override suspend fun reach(ask: Boolean): Boolean {
        if (linked) return true
        if (!TvShell.allowedBefore(context) || !quiet && (!ask || refused >= ASKS)) return false
        if (!TvShell.listening()) return false
        return when (TvShell.connect(context)) {
            TvShell.State.Ready -> true.also { refused = 0 }
            TvShell.State.Refused -> false.also { refused++ }
            else -> false
        }
    }

    /** From Android itself, so it is true with or without the link. */
    override fun power(pkg: String): Power = try {
        if (pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled) Power.On else Power.Off
    } catch (e: PackageManager.NameNotFoundException) {
        Power.Gone
    } catch (e: Exception) {
        Power.Unknown
    }

    override fun home(): String? = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName

    /** Shown as Home by this very version, not stopping at its start, and the button leads here now: Android picks this app, or its service catches the button. */
    override val homeWorks get() = sp.getInt(PROOF, 0) == BuildConfig.VERSION_CODE && !Cleanup.standsBack(context) && (runCatching { home() }.getOrNull() == me || HomeKeyService.enabled(context))

    fun homeShown() {
        if (sp.getInt(PROOF, 0) != BuildConfig.VERSION_CODE) sp.edit().putInt(PROOF, BuildConfig.VERSION_CODE).apply()
    }

    override fun clock() = Clock(SystemClock.elapsedRealtime(), runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(0))
    override fun wall() = System.currentTimeMillis()
    override suspend fun pause(ms: Long) = delay(ms)

    /** Allowed once "Finish setup" in Clean up has been pressed. */
    override fun signal(id: String?) = runCatching { Settings.Global.putString(context.contentResolver, HomeGuard.CALL, id) }.getOrDefault(false)

    override fun get(key: String): String? = sp.all[key]?.toString()

    override fun put(vararg values: Pair<String, String?>): Boolean = sp.edit().apply {
        for ((key, value) in values) if (value == null) remove(key) else putString(key, value)
    }.commit()

    private companion object {
        const val PROOF = "home_proof"

        /** Without "Always allow", Android asks the owner each time. Twice is enough until they connect themselves. */
        const val ASKS = 2
        @Volatile var refused = 0
    }
}
