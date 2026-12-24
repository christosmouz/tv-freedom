package org.tvfreedom.core.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class HomeAddressTest {
    private fun spot(ip: String, vpn: Boolean = false, home: Boolean = true, inUse: Boolean = false, router: Boolean = true) =
        Spot(InetAddress.getByName(ip), vpn, home, inUse, router)

    @Test
    fun `a VPN's address is never the one, not even while the TV uses it`() {
        assertEquals("192.168.1.5", homeAddress(listOf(spot("10.8.0.2", vpn = true, inUse = true), spot("192.168.1.5"))))
        assertNull(homeAddress(listOf(spot("10.8.0.2", vpn = true, inUse = true))))
    }

    @Test
    fun `with a cable and Wi-Fi the network in use wins, then one with a router`() {
        assertEquals("192.168.1.6", homeAddress(listOf(spot("192.168.2.5"), spot("192.168.1.6", inUse = true))))
        assertEquals("192.168.1.6", homeAddress(listOf(spot("192.168.49.1", router = false), spot("192.168.1.6"))))
    }

    @Test
    fun `addresses that lead nowhere are left out`() {
        assertNull(homeAddress(listOf(spot("169.254.10.1"), spot("127.0.0.1"), spot("fe80::1"), spot("10.0.0.4", home = false))))
        assertNull(homeAddress(emptyList()))
    }
}
