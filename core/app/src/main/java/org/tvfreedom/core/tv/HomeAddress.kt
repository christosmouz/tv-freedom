package org.tvfreedom.core.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress

/** One address this TV has, and what is known about the network it belongs to. */
internal class Spot(val address: InetAddress, val vpn: Boolean, val home: Boolean, val inUse: Boolean, val router: Boolean)

/**
 * The address a phone at home can reach. A VPN's tunnel has one too, but nothing at home gets there. With a cable and
 * Wi-Fi at once the network the TV itself uses goes first, then one that has a router. An address a socket gave itself
 * because nobody answered (169.254) leads nowhere.
 */
internal fun homeAddress(spots: List<Spot>): String? = spots
    .filter { it.home && !it.vpn && it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress && !it.address.isAnyLocalAddress }
    .sortedWith(compareByDescending<Spot> { it.inUse }.thenByDescending { it.router }.thenByDescending { it.address.isSiteLocalAddress })
    .firstOrNull()?.address?.hostAddress

/** The TV's address on the home network, or null when it has none. */
fun lanAddress(context: Context): String? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val active = cm.activeNetwork
    @Suppress("DEPRECATION")
    return homeAddress(cm.allNetworks.flatMap { n ->
        val caps = cm.getNetworkCapabilities(n) ?: return@flatMap emptyList()
        val link = cm.getLinkProperties(n) ?: return@flatMap emptyList()
        link.linkAddresses.map { a ->
            Spot(
                a.address,
                vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                home = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                inUse = n == active,
                router = link.routes.any { it.isDefaultRoute },
            )
        }
    })
}
