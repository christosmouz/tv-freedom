package org.tvfreedom.core.tv

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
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
import org.tvfreedom.core.voice.Assistant
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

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

    /**
     * Public filtering servers, each run by the people named, who then see the
     * names the TV asks for (Control D says it keeps no logs). On 2026-12-23 the
     * first stopped Samba TV's and Alphonso's servers and the second only
     * Alphonso's (https://controld.com/free-dns, "Ads & Tracking").
     */
    private val SERVERS = listOf(
        Choice("Control D", "p2.freedns.controld.com"),
        Choice("AdGuard DNS", "dns.adguard-dns.com"),
        Choice("Mullvad DNS", "adblock.dns.mullvad.net"),
    )

    var busy by mutableStateOf(false)
        private set

    /** What the last change ran into. Shown once, in place of the value. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** The network the TV is on filters by itself, as last found out by [networkFilters]. */
    var byNetwork by mutableStateOf(false)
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
        byNetwork(context) -> "On your network"
        else -> current(context).name
    }

    private fun byNetwork(context: Context) = byNetwork && current(context).host.isEmpty()

    /** Known ad and tracking addresses are stopped, by a server set here or by the network itself. */
    fun blocking(context: Context) = current(context).host.isNotEmpty() || byNetwork(context)

    /** Names that only advertise or track. Where all of them are refused and an ordinary one is found, a filter is at work. */
    private val REFUSED = listOf("doubleclick.net", "app-measurement.com", "googleadservices.com")

    /** Whether these answers, given for [REFUSED] and for an ordinary name, come from a filter. */
    internal fun filters(refusedFound: List<Boolean>, ordinaryFound: Boolean) = ordinaryFound && refusedFound.isNotEmpty() && refusedFound.none { it }

    private class Tried(val network: Long, val at: Long, val filters: Boolean)
    private var lastTried: Tried? = null

    /**
     * Whether the network the TV is on already filters: a blocker at home, on the
     * router or behind a VPN. A server set here would take its place for no gain,
     * and the names only that network knows would be lost. Asks the network four
     * names, and remembers the answer for a while.
     */
    suspend fun networkFilters(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (current(context).host.isNotEmpty()) return@withContext false
        val network = context.getSystemService(ConnectivityManager::class.java)?.activeNetwork?.networkHandle ?: return@withContext false
        val now = SystemClock.elapsedRealtime()
        lastTried?.let { if (it.network == network && now - it.at < 10 * 60_000) return@withContext it.filters.also { on -> byNetwork = on } }
        val ordinary = found(context, "f-droid.org")
        filters(if (ordinary) REFUSED.map { found(context, it) } else emptyList(), ordinary)
            .also { if (ordinary) { lastTried = Tried(network, now, it); byNetwork = it } }
    }

    /** With a VPN up the names go through it, and one that leads only home never reaches a public server. */
    private fun vpn(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    /** Moves to the next choice, checks that the TV still gets answers, and goes back when it does not. */
    fun next(context: Context) {
        val all = choices(context)
        change(context, all[(all.indexOfFirst { it.host == current(context).host } + 1) % all.size])
    }

    /** What can be chosen, by name. */
    fun names(context: Context): List<String> = choices(context).map { it.name }

    /** What a phone may see: a server the owner typed in themselves is theirs, so it goes without its address. */
    fun shownName(context: Context): String = current(context).let { c -> if (choices(context).any { it.host == c.host }) c.name else "Your own" }

    /** False when there is no such choice. */
    fun choose(context: Context, name: String): Boolean {
        change(context, choices(context).firstOrNull { it.name == name } ?: return false)
        return true
    }

    /** On with the first server, or off. */
    fun set(context: Context, on: Boolean) = change(context, if (on) first else OFF)

    private fun change(context: Context, to: Choice) {
        if (busy || !allowed(context)) return
        val ctx = context.applicationContext
        val before = current(ctx)
        if (to.host == before.host) return
        problem = null
        shown = to
        busy = true
        scope.launch {
            try {
                // On already, and a server set here would take the place of the owner's own.
                if (before.host.isEmpty() && networkFilters(ctx)) return@launch
                val home = homeName(ctx)
                write(ctx, to)
                if (to.host.isNotEmpty() && !withContext(Dispatchers.IO) { works(ctx, to.host) }) {
                    Log.w(TAG, "${to.host} did not answer, going back to ${before.host.ifEmpty { "off" }}")
                    write(ctx, before)
                    problem = if (vpn(ctx)) "Your VPN does not let ${to.name} through" else "${to.name} did not answer"
                } else if (to.host.isNotEmpty() && home != null && !finds(ctx, home)) {
                    write(ctx, before)
                    problem = "Your assistant was not found with it"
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

    /** The filter used when the owner asks for one without naming it. */
    val first: Choice get() = SERVERS.first()

    /** One of the servers offered here, and not one the owner typed in. */
    fun offered(host: String) = SERVERS.any { it.host == host }

    /** True when the TV took [host] and still gets answers through it. For a change made elsewhere. */
    suspend fun answers(context: Context, host: String): Boolean = withContext(Dispatchers.IO) { works(context, host) }

    /**
     * The name of the owner's assistant, when its address is a name that can be
     * found now. With a filtering server set, Android asks that server for every
     * name, and it does not know the ones only a home router or a VPN has.
     * Addresses written as numbers need no name server.
     */
    suspend fun homeName(context: Context): String? {
        val host = Uri.parse(Assistant.address(context)).host.orEmpty()
        if (host.none { it.isLetter() } || ':' in host || host == "localhost") return null
        return host.takeIf { finds(context, it) }
    }

    /** Whether the TV can turn [name] into an address. */
    suspend fun finds(context: Context, name: String): Boolean = withContext(Dispatchers.IO) {
        repeat(3) {
            if (found(context, name)) return@withContext true
            delay(2_500) // Android remembers a failed lookup for two seconds
        }
        false
    }

    /**
     * One lookup, past Android's memory of earlier answers: right after the
     * switch that would still say yes. Before Android 10 there is no way past it.
     * A filter says no with 0.0.0.0, which can arrive here as 127.0.0.1.
     */
    fun found(context: Context, name: String): Boolean {
        fun real(a: InetAddress) = !a.isAnyLocalAddress && !a.isLoopbackAddress
        // Names in .local are asked of the devices at home, never of the filter.
        if (Build.VERSION.SDK_INT < 29 || name.endsWith(".local")) return runCatching { InetAddress.getAllByName(name).any(::real) }.getOrDefault(false)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        // Named, because with a VPN up Android takes "the usual one" for none at all.
        val network = cm?.activeNetwork ?: return false
        val home = if ('.' in name) emptyList() else cm.getLinkProperties(network)?.domains.orEmpty().split(' ', ',').filter { it.isNotBlank() }
        return (home.map { "$name.$it" } + name).any { full -> ask(network, full).any(::real) }
    }

    @RequiresApi(29)
    private fun ask(network: Network, name: String): List<InetAddress> {
        val got = CompletableFuture<List<InetAddress>>()
        return runCatching {
            DnsResolver.getInstance().query(network, name, DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, null, object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) { got.complete(answer) }
                override fun onError(error: DnsResolver.DnsException) { got.completeExceptionally(error) }
            })
            got.get(8, TimeUnit.SECONDS)
        }.onFailure { Log.w(TAG, "lookup failed: $it") }.getOrDefault(emptyList())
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
