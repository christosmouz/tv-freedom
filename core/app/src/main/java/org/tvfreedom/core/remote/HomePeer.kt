package org.tvfreedom.core.remote

import java.net.Inet4Address
import java.net.InetAddress

/**
 * Whether an address can only be on one of the owner's own networks. The remote listens on every network the TV has, and
 * a TV may have an address the whole internet reaches, over IPv6 above all. A reverse proxy at home counts by its own
 * address, which is one of these. So does a phone on a VPN into the home: some VPNs hand out 100.64 to 100.127.
 */
internal fun homePeer(a: InetAddress): Boolean {
    if (a.isLoopbackAddress || a.isLinkLocalAddress) return true
    val b = a.address.map { it.toInt() and 255 }
    return if (a is Inet4Address) b[0] == 10 || b[0] == 172 && b[1] in 16..31 || b[0] == 192 && b[1] == 168 || b[0] == 100 && b[1] in 64..127
    else b[0] and 0xFE == 0xFC // unique local, fc00::/7
}
