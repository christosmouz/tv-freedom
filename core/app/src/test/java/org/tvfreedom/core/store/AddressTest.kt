package org.tvfreedom.core.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** What an owner may type as a source, and where a download may go. */
class AddressTest {
    private val print = "3BF0D6ABFEAE2F401707B6D966BE743BF0EEE49C2561B9BA39073711F628937A"

    private fun refused(vararg typed: String) = typed.forEach { assertThrows(it, Problem::class.java) { Address.parse(it) } }

    @Test
    fun repositoriesInEveryUsualForm() {
        val want = Address.Repo("https://apt.example.org/fdroid/repo", print.lowercase())
        assertEquals(want, Address.parse("https://apt.example.org/fdroid/repo?fingerprint=$print"))
        assertEquals(want, Address.parse("fdroidrepos://apt.example.org/fdroid/repo?fingerprint=$print"))
        assertEquals(want, Address.parse("https://fdroid.link/#https://apt.example.org/fdroid/repo?fingerprint=$print"))
        assertEquals(want.copy(fingerprint = null), Address.parse(" APT.example.org/fdroid/repo/ "))
        assertEquals(Address.Repo("http://192.168.1.5:8080/repo", null), Address.parse("192.168.1.5:8080/repo"))
        assertEquals(Address.Repo("http://nas.local/fdroid/repo", null), Address.parse("nas.local/fdroid/repo"))
    }

    @Test
    fun projectPages() {
        val want = Address.Release(Forge.GitHub, "https://github.com", "owner/app")
        for (t in listOf("owner/app", "github.com/owner/app", "https://github.com/owner/app/releases/tag/v1", "https://www.github.com/owner/app.git")) assertEquals(want, Address.parse(t))
        assertEquals(Address.Release(Forge.GitLab, "https://gitlab.com", "group/sub/app"), Address.parse("gitlab.com/group/sub/app/-/releases"))
        assertEquals(Address.Release(Forge.Gitea, "https://codeberg.org", "owner/app"), Address.parse("codeberg.org/owner/app"))
    }

    @Test
    fun whatIsNotSafeOrNotAnAddressIsRefused() = refused(
        "", "http://apt.example.org/repo", "http://github.com/owner/app", "https://user:secret@example.org/repo", "https://github.com@evil.example/a/b",
        "ftp://example.org/repo", "file:///sdcard/repo", "javascript://example.org/x", "https://example.org/a/../b", "github.com/owner",
        "https://example.org/repo?fingerprint=1234", "https://", "http://8.8.8.8/repo", "http://192.168.1.5.example.org/repo",
    )

    @Test
    fun whatCountsAsHome() {
        for (h in listOf("10.0.0.2", "172.16.4.1", "192.168.0.9", "169.254.1.1", "nas", "nas.local", "box.lan", "[fe80::1]", "fd12::1")) assertTrue(h, Home.name(h))
        for (h in listOf("8.8.8.8", "172.32.0.1", "127.0.0.1", "0.0.0.0", "192.168.0.999", "example.org", "10.0.0.2.example.org", "::1", "2001:db8::1", "")) assertFalse(h, Home.name(h))
        assertFalse(Home.address(InetAddress.getByName("127.0.0.1")))
    }

    @Test
    fun redirectsStayEncryptedOrAtHome() {
        assertEquals("https://cdn.example.org/x", Fetch.redirect("https://example.org/a", "https://cdn.example.org/x"))
        assertEquals("http://nas.local/b", Fetch.redirect("http://nas.local/a", "/b"))
        assertEquals("https://example.org/x", Fetch.redirect("http://nas.local/a", "https://example.org/x"))
        for ((from, to) in listOf("https://example.org/a" to "http://example.org/a", "http://nas.local/a" to "http://10.0.0.1/a", "https://example.org/a" to "file:///x")) {
            assertThrows(Exception::class.java) { Fetch.redirect(from, to) }
        }
    }

    @Test
    fun fingerprintsHoweverTheyAreWritten() {
        val want = print.lowercase()
        assertEquals(want, Address.fingerprint(print.chunked(2).joinToString(":")))
        assertEquals(want, Address.fingerprint(grouped(want)))
        assertNull(Address.fingerprint(print.dropLast(1)))
        assertNull(Address.fingerprint(print.dropLast(1) + "g"))
    }
}
