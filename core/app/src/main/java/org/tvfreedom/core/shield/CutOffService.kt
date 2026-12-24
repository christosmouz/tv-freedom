package org.tvfreedom.core.shield

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.tvfreedom.core.data.Prefs
import java.io.FileInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.concurrent.thread

/** What one cut-off app has tried since the cut-off started. */
data class Attempts(val packets: Int, val servers: Int)

/** The cut-off as the screens see it. */
object CutOff {
    /** True while Android is routing the chosen apps into the dead end. */
    var running by mutableStateOf(false)
        internal set

    /** The apps the running cut-off covers. */
    internal var covering: Set<String> = emptySet()

    /** Per package: how often it tried to reach the internet, and how many servers. */
    val attempts = mutableStateMapOf<String, Attempts>()

    /**
     * True while another app is the TV's VPN. Android runs one VPN at a time,
     * so the cut-off cannot run next to it.
     */
    fun otherVpn(context: Context): Boolean {
        if (running) return false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return runCatching {
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        }.getOrDefault(false)
    }

    /** What a choice came to. */
    enum class Answer(val text: String) {
        Done(""),
        NotPossible("That app cannot be cut off on its own"),
        VpnInUse("A VPN is connected. Android runs one at a time, so nothing can be cut off while it is on."),
        AskAndroid("Android has to allow it once, on the TV"),
    }

    /**
     * Cuts [c] off, or lets it go again. Android asks once before an app may do this. A page on the TV can put that
     * question, so the choice stays. A phone cannot ([canAsk]), and then nothing changes.
     */
    fun choose(context: Context, c: Candidate, cut: Boolean, canAsk: Boolean): Answer {
        val prefs = Prefs.of(context)
        if (c.blocker != null) return Answer.NotPossible
        if (cut && otherVpn(context)) return Answer.VpnInUse
        val asks = VpnService.prepare(context) != null
        if (cut && asks && !canAsk) return Answer.AskAndroid
        if (cut != c.pkg in prefs.cutOff) prefs.toggleCutOff(c.pkg)
        if (asks) return if (cut) Answer.AskAndroid else Answer.Done
        sync(context)
        return Answer.Done
    }

    /** What can be cut off: the trackers found on this TV, then the owner's own [apps]. */
    fun list(context: Context, apps: List<Pair<String, String>>): Pair<List<Candidate>, List<Candidate>> {
        val found = Trackers.found(context)
        val listed = found.map { it.pkg }.toSet()
        return found to apps.filter { it.first !in listed && it.first != context.packageName }.mapNotNull { (pkg, name) -> Trackers.of(context, pkg, name) }
    }

    /**
     * Starts, restarts or stops the service so it matches the owner's list.
     * Safe to call any time the app is on screen.
     */
    fun sync(context: Context) {
        val ctx = context.applicationContext
        val wanted = Prefs.of(ctx).cutOff
        if (wanted.isEmpty()) {
            if (running) ctx.startService(Intent(ctx, CutOffService::class.java).setAction(CutOffService.STOP))
            return
        }
        // Already cutting off exactly these: leave it alone, so there is never a gap.
        if (running && covering == wanted) return
        // Not allowed yet: the screen asks, or `tvf` grants it over ADB.
        if (VpnService.prepare(ctx) != null) return
        runCatching { ctx.startService(Intent(ctx, CutOffService::class.java).setAction(CutOffService.START)) }
    }
}

/**
 * Cuts chosen apps off from the internet.
 *
 * Android lets one app be the TV's VPN and lets that VPN name the apps it
 * applies to. This service names only the apps the owner cut off and then
 * throws away everything they send. Those apps reach no server at all,
 * whatever name or address they try, so a tracker that moves to new servers
 * is still cut off. Every other app keeps its normal connection and never
 * passes through here.
 *
 * Nothing leaves the TV from this service: it has no socket of its own.
 */
class CutOffService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            close()
            stopSelf()
            return START_NOT_STICKY
        }
        // START, or Android starting an always-on VPN at boot.
        open()
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over, or the owner switched this one off in settings.
        close()
        super.onRevoke()
    }

    override fun onDestroy() {
        close()
        super.onDestroy()
    }

    private fun open() {
        val builder = Builder()
            .setSession("tv-freedom cut-off")
            .addAddress("10.111.222.1", 32)
            .addAddress("fd00:7476:6672::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        // A VPN that names no app applies to every app. Never start that way.
        val wanted = Prefs.of(this).cutOff
        var named = 0
        for (pkg in wanted) {
            if (pkg == packageName) continue
            try {
                builder.addAllowedApplication(pkg)
                named++
            } catch (e: PackageManager.NameNotFoundException) {
                // Uninstalled since it was chosen.
            }
        }
        if (named == 0) {
            close()
            stopSelf()
            return
        }
        val fd = try {
            builder.establish()
        } catch (e: Exception) {
            Log.w(TAG, "could not start", e)
            null
        }
        if (fd == null) {
            close()
            stopSelf()
            return
        }
        // The new dead end is in place before the old one goes.
        close()
        tunnel = fd
        CutOff.covering = wanted
        CutOff.running = true
        reader = thread(name = "tvf-cutoff", isDaemon = true) { drain(fd) }
        Log.i(TAG, "cutting off $named app(s)")
    }

    private fun close() {
        reader?.interrupt()
        reader = null
        runCatching { tunnel?.close() }
        tunnel = null
        CutOff.covering = emptySet()
        CutOff.running = false
    }

    /** Reads what the cut-off apps send and drops it, keeping count. */
    private fun drain(fd: ParcelFileDescriptor) {
        val cm = getSystemService(ConnectivityManager::class.java)
        val packets = HashMap<String, Int>()
        val servers = HashMap<String, HashSet<String>>()
        val names = HashMap<Int, String>()
        val buf = ByteArray(32 * 1024)
        var published = 0L
        try {
            FileInputStream(fd.fileDescriptor).use { input ->
                while (!Thread.interrupted()) {
                    val n = input.read(buf)
                    if (n <= 0) continue
                    val flow = parse(buf, n) ?: continue
                    val pkg = owner(cm, flow, names) ?: UNKNOWN
                    packets[pkg] = (packets[pkg] ?: 0) + 1
                    servers.getOrPut(pkg) { HashSet() }.let { if (it.size < MAX_SERVERS) it.add(flow.remote.hostAddress.orEmpty()) }
                    val now = System.currentTimeMillis()
                    if (now - published > 1_000) {
                        published = now
                        val snapshot = packets.mapValues { (k, v) -> Attempts(v, servers[k]?.size ?: 0) }
                        main.post { CutOff.attempts.putAll(snapshot) }
                    }
                }
            }
        } catch (e: Exception) {
            // The tunnel was closed.
        }
    }

    private class Flow(val protocol: Int, val local: InetAddress, val localPort: Int, val remote: InetAddress, val remotePort: Int)

    private fun parse(b: ByteArray, n: Int): Flow? {
        fun u16(at: Int) = ((b[at].toInt() and 0xff) shl 8) or (b[at + 1].toInt() and 0xff)
        return try {
            when ((b[0].toInt() and 0xf0) shr 4) {
                4 -> {
                    val header = (b[0].toInt() and 0x0f) * 4
                    val protocol = b[9].toInt() and 0xff
                    val ports = protocol == OsConstants.IPPROTO_TCP || protocol == OsConstants.IPPROTO_UDP
                    if (n < header + 4) return null
                    Flow(
                        protocol,
                        InetAddress.getByAddress(b.copyOfRange(12, 16)), if (ports) u16(header) else 0,
                        InetAddress.getByAddress(b.copyOfRange(16, 20)), if (ports) u16(header + 2) else 0,
                    )
                }
                6 -> {
                    if (n < 44) return null
                    val protocol = b[6].toInt() and 0xff
                    val ports = protocol == OsConstants.IPPROTO_TCP || protocol == OsConstants.IPPROTO_UDP
                    Flow(
                        protocol,
                        InetAddress.getByAddress(b.copyOfRange(8, 24)), if (ports) u16(40) else 0,
                        InetAddress.getByAddress(b.copyOfRange(24, 40)), if (ports) u16(42) else 0,
                    )
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Which app sent this. Android only tells the active VPN, and only from Android 10. */
    private fun owner(cm: ConnectivityManager, f: Flow, names: HashMap<Int, String>): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        if (f.protocol != OsConstants.IPPROTO_TCP && f.protocol != OsConstants.IPPROTO_UDP) return null
        val uid = runCatching {
            cm.getConnectionOwnerUid(f.protocol, InetSocketAddress(f.local, f.localPort), InetSocketAddress(f.remote, f.remotePort))
        }.getOrDefault(-1)
        if (uid < 0) return null
        return names.getOrPut(uid) {
            val all = packageManager.getPackagesForUid(uid).orEmpty()
            val chosen = Prefs.of(this).cutOff
            all.firstOrNull { it in chosen } ?: all.firstOrNull() ?: return null
        }
    }

    companion object {
        const val START = "org.tvfreedom.core.shield.START"
        const val STOP = "org.tvfreedom.core.shield.STOP"
        const val UNKNOWN = "?"
        private const val TAG = "tvf-cutoff"
        private const val MAX_SERVERS = 500
    }
}
