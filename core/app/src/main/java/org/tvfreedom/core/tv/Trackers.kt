package org.tvfreedom.core.tv

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.BuildConfig
import java.io.File

/**
 * Blocks ads and trackers for every app on the TV, with Android's own
 * Private DNS switch: the TV asks a filtering name server where things are,
 * over an encrypted link, and that server does not answer for known ad and
 * tracking hosts. No VPN slot is used, so it works next to a real VPN.
 *
 * Android only lets an app flip that switch after a grant made over the
 * debugging link ("Finish setup" on the clean-up page, or `tvf setup` from a
 * computer).
 *
 * Android's strict mode means no name server, no internet. So a choice is
 * checked right after it is made, and taken back when the TV cannot reach it.
 */
object Trackers {
    private const val TAG = "tvf-trackers"
    private const val MODE = "private_dns_mode"
    private const val HOST = "private_dns_specifier"

    class Choice(val name: String, val host: String)

    private val OFF = Choice("Off", "")

    /** Public filtering servers, each run by the people named. Both answered on 2026-12-06. */
    private val SERVERS = listOf(
        Choice("AdGuard DNS", "dns.adguard-dns.com"),
        Choice("Mullvad DNS", "adblock.dns.mullvad.net"),
    )

    var busy by mutableStateOf(false)
        private set

    /** What the last change ran into. Shown once, in place of the value. */
    var problem by mutableStateOf<String?>(null)
        private set

    private var shown by mutableStateOf<Choice?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun allowed(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun choices(context: Context): List<Choice> {
        val test = BuildConfig.DEBUG && File(context.filesDir, "fake-dns").exists()
        return listOf(OFF) + SERVERS + if (test) listOf(Choice("Unreachable (test)", "dns.invalid")) else emptyList()
    }

    /** What the TV is set to now. A server the owner typed in themselves shows under its own name. */
    fun current(context: Context): Choice {
        shown?.let { if (busy) return it }
        val cr = context.contentResolver
        val host = Settings.Global.getString(cr, HOST).orEmpty()
        if (Settings.Global.getString(cr, MODE) != "hostname" || host.isEmpty()) return OFF
        return choices(context).firstOrNull { it.host == host } ?: Choice(host, host)
    }

    /** What Settings shows as the row's value. */
    fun summary(context: Context): String = when {
        !allowed(context) -> "Needs setup"
        busy -> "Checking ${shown?.name.orEmpty()}".trim()
        problem != null -> problem!!
        else -> current(context).name
    }

    /** Moves to the next choice, checks that the TV still gets answers, and goes back when it does not. */
    fun next(context: Context) {
        if (busy || !allowed(context)) return
        val ctx = context.applicationContext
        val all = choices(ctx)
        val before = current(ctx)
        val to = all[(all.indexOfFirst { it.host == before.host } + 1) % all.size]
        problem = null
        shown = to
        busy = true
        scope.launch {
            try {
                write(ctx, to)
                if (to.host.isNotEmpty() && !withContext(Dispatchers.IO) { works(ctx, to.host) }) {
                    Log.w(TAG, "${to.host} did not answer, going back to ${before.host.ifEmpty { "off" }}")
                    write(ctx, before)
                    problem = "${to.name} did not answer"
                }
            } catch (e: Exception) {
                Log.w(TAG, "change failed: ${e.message}")
                problem = "The TV refused the change"
            } finally {
                busy = false
                shown = null
            }
        }
    }

    private fun write(context: Context, choice: Choice) {
        val cr = context.contentResolver
        if (choice.host.isEmpty()) {
            // "opportunistic" is Android's own default: encrypted when the network offers it.
            Settings.Global.putString(cr, MODE, "opportunistic")
        } else {
            Settings.Global.putString(cr, HOST, choice.host)
            Settings.Global.putString(cr, MODE, "hostname")
        }
    }

    /** True when the TV took the server and still has a working connection through it. */
    private suspend fun works(context: Context, host: String): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        // Not connected at all: nothing to judge by, so leave the choice alone.
        val network = cm.activeNetwork ?: return true
        delay(2_500)
        repeat(10) {
            val taken = cm.getLinkProperties(network)?.privateDnsServerName == host
            val valid = cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            if (taken && valid && runCatching { network.getAllByName("f-droid.org").isNotEmpty() }.getOrDefault(false)) return true
            delay(1_000)
        }
        return false
    }
}
