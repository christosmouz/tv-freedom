package org.tvfreedom.core.services

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.tvfreedom.core.store.Home
import org.tvfreedom.core.store.clean
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import kotlin.coroutines.resume

/** Something that answered, for the owner to pick or leave. */
internal data class Candidate(val address: String, val name: String, val kind: String)

/**
 * Looks for services in the home, only when the owner presses the button.
 *
 * Three ways, all on the TV's own network: it asks devices to announce
 * themselves (mDNS and SSDP), and it knocks on the short list of ports in
 * [Kinds.ports] at the 254 addresses next to the TV's. Whatever answers is
 * asked for its start page to learn its name. Nothing is written down.
 */
internal object Finder {
    private const val AT_ONCE = 160
    private const val KNOCK_MS = 700L
    private const val LISTEN_MS = 5000L
    private val ANNOUNCED = listOf("_http._tcp", "_https._tcp", "_home-assistant._tcp", "_plexmediasvr._tcp", "_mass._tcp")

    /** Runs until everything has been tried, handing over each service as it is recognised. Null when the TV is on no home network. */
    suspend fun look(context: Context, onProgress: (Float) -> Unit, onFound: (Candidate) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val me = own(context) ?: return@withContext false
        val doors = Channel<Pair<String, String>>(Channel.UNLIMITED)
        coroutineScope {
            val reading = launch {
                val tried = HashSet<String>()
                val few = Semaphore(6)
                coroutineScope {
                    for ((address, hint) in doors) {
                        if (!tried.add(address)) continue
                        launch { few.withPermit { recognise(address, hint)?.let { withContext(Dispatchers.Main) { onFound(it) } } } }
                    }
                }
            }
            coroutineScope {
                launch { knock(neighbours(me), { withContext(Dispatchers.Main) { onProgress(it) } }) { host, port -> doors.send(web(host, port) to "") } }
                launch { announced(context, me, doors) }
                launch { ssdp(me, doors) }
            }
            doors.close()
            reading.join()
        }
        true
    }

    /** The TV's own address at home. A VPN is passed over: what is behind it is not the home. */
    private fun own(context: Context): Inet4Address? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.filter { n ->
            cm.getNetworkCapabilities(n)?.let {
                !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && !it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            } == true
        }.flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }.map { it.address }
            .filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }
    }

    /** The 254 addresses that share the TV's first three numbers, without the TV. */
    internal fun neighbours(me: Inet4Address): List<Inet4Address> {
        val b = me.address
        return (1..254).filter { it.toByte() != b[3] }.map { InetAddress.getByAddress(byteArrayOf(b[0], b[1], b[2], it.toByte())) as Inet4Address }
    }

    internal fun web(host: String, port: Int) = when {
        port == 80 -> "http://$host"
        port == 443 -> "https://$host"
        port in Kinds.secure -> "https://$host:$port"
        else -> "http://$host:$port"
    }

    /** Opens and closes a connection to each door, many at a time. Nothing is sent through it. */
    private suspend fun knock(hosts: List<Inet4Address>, onProgress: suspend (Float) -> Unit, onOpen: suspend (String, Int) -> Unit) = coroutineScope {
        // Door by door across the house, so no single device gets twenty knocks at once.
        val todo = Kinds.ports.flatMap { port -> hosts.map { it to port } }
        val waiting = HashMap<SocketChannel, Pair<InetSocketAddress, Long>>()
        var next = 0
        Selector.open().use { selector ->
            try {
                while (isActive && (next < todo.size || waiting.isNotEmpty())) {
                    while (next < todo.size && waiting.size < AT_ONCE) {
                        val (host, port) = todo[next++]
                        val to = InetSocketAddress(host, port)
                        val ch = SocketChannel.open()
                        val started = runCatching {
                            ch.configureBlocking(false)
                            if (!ch.connect(to)) ch.register(selector, SelectionKey.OP_CONNECT)
                        }
                        if (started.isFailure) runCatching { ch.close() } else waiting[ch] = to to System.nanoTime()
                    }
                    selector.select(50)
                    val keys = selector.selectedKeys().toList()
                    selector.selectedKeys().clear()
                    for (key in keys) {
                        val ch = key.channel() as SocketChannel
                        val open = runCatching { ch.finishConnect() }.getOrDefault(false)
                        val (to, _) = waiting.remove(ch) ?: continue
                        runCatching { ch.close() }
                        if (open) onOpen(to.address.hostAddress!!, to.port)
                    }
                    val late = System.nanoTime() - KNOCK_MS * 1_000_000
                    waiting.entries.filter { it.value.second < late }.forEach {
                        waiting.remove(it.key)
                        runCatching { it.key.close() }
                    }
                    onProgress(next.toFloat() / todo.size)
                }
            } finally {
                waiting.keys.forEach { runCatching { it.close() } }
            }
        }
    }

    /** Services that announce themselves by name. Android does the asking. */
    private suspend fun announced(context: Context, me: Inet4Address, doors: Channel<Pair<String, String>>) = coroutineScope {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return@coroutineScope
        val names = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listeners = ANNOUNCED.map { type ->
            object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) { names.trySend(info) }
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            }.also { runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, it) } }
        }
        try {
            withTimeoutOrNull(LISTEN_MS) {
                // Android looks up one name at a time.
                for (info in names) {
                    val found = withTimeoutOrNull(1500) { resolve(nsd, info) } ?: continue
                    val host = found.host as? Inet4Address ?: continue
                    if (host == me || !Home.address(host)) continue
                    val secure = "_https" in info.serviceType
                    val at = if (secure) "https://${host.hostAddress}:${found.port}" else web(host.hostAddress!!, found.port)
                    doors.send(at.removeSuffix(":443") to clean(info.serviceName, 40))
                }
            }
        } finally {
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
    }

    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
        @Suppress("DEPRECATION")
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(info: NsdServiceInfo) { if (c.isActive) c.resume(info) }
        })
    }

    /** Devices that answer the older UPnP call, when they say they have a page to open. */
    private suspend fun CoroutineScope.ssdp(me: Inet4Address, doors: Channel<Pair<String, String>>) {
        val seen = HashSet<String>()
        runCatching {
            DatagramSocket(InetSocketAddress(me, 0)).use { s ->
                s.soTimeout = 400
                val ask = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: upnp:rootdevice\r\n\r\n").toByteArray()
                val to = InetAddress.getByName("239.255.255.250")
                repeat(2) {
                    s.send(DatagramPacket(ask, ask.size, to, 1900))
                    delay(100)
                }
                val until = System.nanoTime() + LISTEN_MS * 1_000_000
                val buf = ByteArray(2048)
                while (isActive && System.nanoTime() < until && seen.size < 64) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(p)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    if (p.address == me || !Home.address(p.address)) continue
                    val at = location(String(p.data, 0, p.length, Charsets.UTF_8), p.address.hostAddress!!) ?: continue
                    if (!seen.add(at)) continue
                    page(at)?.let { (address, name) -> doors.send(address to name) }
                }
            }
        }
    }

    /** Where a device's description is, when that is on the device itself. */
    internal fun location(answer: String, from: String): String? {
        val at = answer.lineSequence().firstOrNull { it.startsWith("location:", ignoreCase = true) }?.substringAfter(':')?.trim() ?: return null
        return at.takeIf { runCatching { URL(it) }.getOrNull()?.let { u -> u.protocol == "http" && u.host == from } == true }
    }

    private fun page(at: String): Pair<String, String>? = runCatching { described(at, String(Probe.raw(at) ?: return null, Charsets.UTF_8)) }.getOrNull()

    /** The page and name a device's description gives. Null when it has no page, or one elsewhere. */
    internal fun described(at: String, xml: String): Pair<String, String>? {
        fun tag(name: String) = Regex("<$name>([^<]*)</$name>").find(xml)?.groupValues?.get(1)?.trim().orEmpty()
        val page = tag("presentationURL").ifEmpty { return null }
        val url = runCatching { URL(URL(at), page) }.getOrNull() ?: return null
        if (!Probe.sameHost(url, URL(at))) return null
        return url.toString().removeSuffix("/").removeSuffix("/index.html") to clean(tag("friendlyName"), 40)
    }

    private fun recognise(address: String, hint: String): Candidate? {
        val seen = Probe.look(address, quick = true)
        if (!seen.answered) return null
        val kind = Kinds.byId(seen.kind)
        // Without a name there is nothing to recognise it by, and most such answers are no page at all.
        val name = kind?.name ?: hint.ifEmpty { seen.title }.ifEmpty { return null }
        return Candidate(address, name, kind?.id.orEmpty())
    }
}
