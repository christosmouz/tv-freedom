package org.tvfreedom.core.setup

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.tvfreedom.core.home.HomeActivity
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.Starts
import org.tvfreedom.core.tv.TvShell

/** What is true on this TV right now. Unknown counts as no. */
data class SetupStatus(
    val isHome: Boolean = false,
    val isAssistant: Boolean = false,
    val micGranted: Boolean = false,
    val canInstall: Boolean = false,
) {
    val all get() = isHome && isAssistant && micGranted && canInstall
}

fun readSetupStatus(context: Context): SetupStatus {
    val pm = context.packageManager
    val me = context.packageName
    return SetupStatus(
        isHome = runCatching {
            pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == me
        }.getOrDefault(false) || HomeKeyService.enabled(context),
        isAssistant = runCatching {
            Settings.Secure.getString(context.contentResolver, "assistant")?.startsWith("$me/") == true
        }.getOrDefault(false),
        micGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        canInstall = runCatching { pm.canRequestPackageInstalls() }.getOrDefault(false),
    )
}

/**
 * Does from the TV what `tvf setup` does from a computer: links to the TV's own
 * debugging service, which the owner switches on and allows once, and hands
 * the Home button and the microphone button to this app.
 *
 * It goes on when the page that started it is left.
 */
object TvControl {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var busy by mutableStateOf(false)
        private set

    /** True once everything was asked of the TV. What it refused then stays refused. */
    var finished by mutableStateOf(false)
        private set

    fun developer(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    fun debugging(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1

    fun take(context: Context) {
        if (busy) return
        val ctx = context.applicationContext
        busy = true
        scope.launch {
            try {
                if (TvShell.connect(ctx) == TvShell.State.Ready) {
                    Cleanup.grants(ctx)
                    HomeKeyService.enable(ctx)
                    finished = true
                }
            } finally {
                busy = false
            }
        }
    }

    /**
     * Android's question was closed without Allow. The TV then keeps the link
     * waiting and does not ask again on it, so the app starts afresh. Setup
     * comes back on the page it was on, and so does Settings.
     */
    fun startOver(context: Context) {
        Starts.onPurpose(context)
        context.startActivity(Intent.makeRestartActivityTask(ComponentName(context, HomeActivity::class.java)).putExtra(HomeActivity.AT_CONTROL, true))
        Runtime.getRuntime().exit(0)
    }
}
