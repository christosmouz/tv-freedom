package org.tvfreedom.core.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

class ServicesTest {
    @get:Rule
    val dir = TemporaryFolder()

    @Test
    fun addressesAsPeopleTypeThem() {
        assertEquals("http://192.168.1.20:8096", Probe.address("192.168.1.20:8096/"))
        assertEquals("https://192.168.1.20:8006", Probe.address("192.168.1.20:8006"))
        assertEquals("http://192.168.1.20:8006", Probe.address("http://192.168.1.20:8006"))
        assertEquals("https://photos.example.org/a", Probe.address("photos.example.org/a"))
        assertEquals("http://100.64.0.3:3000", Probe.address("http://100.64.0.3:3000"))
        for (bad in listOf("", "javascript:alert(1)", "intent://x#Intent;end", "file:///data", "http://a:b@nas")) assertThrows(bad, Exception::class.java) { Probe.address(bad) }
    }

    @Test
    fun namesAndIconsFromAPage() {
        val page = """<head><TITLE>
            Grafana &amp; more</TITLE><link rel="icon" href="/fav.svg"><link rel='shortcut icon' href='fav.png'><link rel="apple-touch-icon" href="/big.png"><link rel="mask-icon" href="/m.png"></head>"""
        assertEquals("Grafana & more", Probe.title(page))
        assertEquals(listOf("/big.png", "fav.png"), Probe.iconLinks(page))
        assertEquals("grafana", Kinds.byTitle("Grafana & more")?.id)
        assertNull(Kinds.byTitle("Some router"))
        assertEquals("proxmox", Kinds.byPort(8006)?.id)
        assertNull(Kinds.byPort(443))
        assertEquals("romm", Kinds.byTitle("RomM")?.id)
        assertEquals("tvheadend", Kinds.byPort(9981)?.id)
        assertNull(Kinds.byPort(8080))
    }

    @Test
    fun everyKindOpensAppsTheCatalogHas() {
        val known = org.tvfreedom.core.store.Catalog.apps.map { it.pkg } + "io.homeassistant.companion.android"
        assertEquals(Kinds.all.size, Kinds.all.map { it.id }.toSet().size)
        for (k in Kinds.all) assertTrue(k.name, known.containsAll(k.apps))
    }

    @Test
    fun aDeviceOnlySpeaksForItself() {
        assertEquals("http://10.0.0.5:80/d.xml", Finder.location("HTTP/1.1 200 OK\r\nLOCATION: http://10.0.0.5:80/d.xml\r\n", "10.0.0.5"))
        assertNull(Finder.location("Location: http://10.0.0.6/d.xml", "10.0.0.5"))
        assertNull(Finder.location("Location: http://evil.example/d.xml", "10.0.0.5"))
        val xml = "<root><friendlyName>Box</friendlyName><presentationURL>/ui</presentationURL></root>"
        assertEquals("http://10.0.0.5/ui" to "Box", Finder.described("http://10.0.0.5/d.xml", xml))
        assertNull(Finder.described("http://10.0.0.5/d.xml", xml.replace("/ui", "http://evil.example/")))
    }

    @Test
    fun onlyTheTvsOwnNeighbours() {
        val all = Finder.neighbours(InetAddress.getByName("192.168.4.20") as Inet4Address)
        assertEquals(253, all.size)
        assertTrue(all.all { it.hostAddress!!.startsWith("192.168.4.") })
        assertFalse(all.any { it.hostAddress == "192.168.4.20" })
        assertTrue(Kinds.ports.size <= 24)
    }

    @Test
    fun theListSurvivesARestart() {
        val f = File(dir.root, "s.json")
        val list = listOf(Service("1", "Films", "http://nas:8096", "jellyfin"), Service("2", "Other", "https://o.example", inBrowser = true))
        Services.write(f, list)
        assertEquals(list, Services.read(f))
        assertEquals("org.jellyfin.androidtv", Services.appFor(list[0], setOf("org.jellyfin.androidtv")))
        assertNull(Services.appFor(list[0].copy(inBrowser = true), setOf("org.jellyfin.androidtv")))
    }
}
