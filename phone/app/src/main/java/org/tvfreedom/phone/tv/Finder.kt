// SPDX-License-Identifier: GPL-3.0-only
// From Libremote for Android TV, Copyright the Libremote authors:
// https://github.com/sonalder-darlene/libremote-android-tv (commit 20ede87, app/). Changed for tv-freedom, see NOTICE.
package org.tvfreedom.phone.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.InetAddress

/** A TV that says it is there. [name] is what its owner called it, and [own] that it runs tv-freedom. */
data class FoundTv(val name: String, val host: String, val own: Boolean = false)

interface Finder {
    /** Calls [onChange] with the whole list each time it changes, on the main thread, until [stop]. */
    fun start(onChange: (List<FoundTv>) -> Unit)
    fun stop()
}

/** A TV that is there both ways is one TV, and tv-freedom is how it is reached. */
fun oneOfEach(found: Collection<FoundTv>): List<FoundTv> {
    val own = found.filter { it.own }.map { Address.host(it.host) }.toSet()
    return found.filter { it.own || it.host !in own }.sortedBy { it.name.lowercase() }
}

/**
 * Finds TVs that announce tv-freedom's phone remote (`_tvfreedom._tcp`) or Google's (`_androidtvremote2._tcp`) on the
 * home network. Android does the looking; this app sends nothing to anybody. Main thread only.
 */
class NetworkFinder(context: Context) : Finder {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val found = LinkedHashMap<String, FoundTv>()
    private var onChange: (List<FoundTv>) -> Unit = {}
    private var searches = emptyList<Search>()

    // Before Android 14 a phone resolves one service at a time.
    private val queue = ArrayDeque<Pair<Search, NsdServiceInfo>>()
    private var resolving = false

    override fun start(onChange: (List<FoundTv>) -> Unit) {
        this.onChange = onChange
        if (searches.any { it.running }) return tell()
        found.clear()
        searches = listOf(Search(OURS, own = true), Search(GOOGLES, own = false))
        searches.forEach { it.start() }
    }

    override fun stop() {
        searches.forEach { it.stop() }
        searches = emptyList()
        onChange = {}
        queue.clear()
    }

    private fun tell() = onChange(oneOfEach(found.values))

    /** One kind of TV. */
    private inner class Search(private val type: String, private val own: Boolean) : NsdManager.DiscoveryListener {
        var running = false
            private set
        private val callbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()

        fun start() {
            running = true
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, this) }.onFailure { running = false }
        }

        fun stop() {
            if (running) runCatching { nsd.stopServiceDiscovery(this) }
            running = false
            if (Build.VERSION.SDK_INT >= 34) callbacks.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
            callbacks.clear()
        }

        override fun onServiceFound(info: NsdServiceInfo) { main.post { if (running) resolve(info) } }
        override fun onServiceLost(info: NsdServiceInfo) { main.post { if (running) lost(info.serviceName) } }
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { main.post { running = false } }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

        private fun resolve(info: NsdServiceInfo) {
            if (Build.VERSION.SDK_INT < 34) {
                queue.addLast(this to info)
                return resolveNext()
            }
            if (info.serviceName in callbacks) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceUpdated(resolved: NsdServiceInfo) { main.post { add(resolved.serviceName, resolved.hostAddresses, resolved.port) } }
                override fun onServiceLost() { main.post { lost(info.serviceName) } }
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            callbacks[info.serviceName] = callback
            runCatching { nsd.registerServiceInfoCallback(info, { main.post(it) }, callback) }
        }

        fun add(name: String, addresses: List<InetAddress>, port: Int) {
            if (!running) return
            val address = (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress ?: return
            // The page of tv-freedom is opened at an address of the usual kind only.
            val at = if (!own) address else Address.of(address, port).takeIf { Address.page(it) != null } ?: return
            val tv = FoundTv(name, at, own)
            if (found.put(type + name, tv) != tv) tell()
        }

        private fun lost(name: String) {
            if (found.remove(type + name) != null) tell()
            if (Build.VERSION.SDK_INT >= 34) callbacks.remove(name)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val (search, info) = queue.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                main.post {
                    resolving = false
                    resolved.host?.let { search.add(resolved.serviceName, listOf(it), resolved.port) }
                    resolveNext()
                }
            }

            override fun onResolveFailed(failed: NsdServiceInfo, errorCode: Int) {
                main.post {
                    resolving = false
                    resolveNext()
                }
            }
        })
    }

    private companion object {
        /** See Announce in the TV app. */
        const val OURS = "_tvfreedom._tcp"
        const val GOOGLES = "_androidtvremote2._tcp"
    }
}
