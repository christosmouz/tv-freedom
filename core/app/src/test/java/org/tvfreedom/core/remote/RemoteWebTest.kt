package org.tvfreedom.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** The remote as a phone sees it, over real connections. */
class RemoteWebTest {
    private var rig = WebRig()

    // A connection that should have ended and did not would otherwise hold a test for good.
    @get:Rule val limit: Timeout = Timeout.seconds(20)

    @After fun end() = rig.close()

    private fun with(limits: OpenLines.Limits) {
        rig.close()
        rig = WebRig(limits)
    }

    @Test fun `a phone pairs with the code and presses a button`() {
        val phone = rig.phone()
        rig.line().use { l ->
            assertEquals(200, l.ask("POST", "/api/key", phone, """{"key":"ok"}""").status)
            assertEquals(200, l.ask("GET", "/api/now", phone).status)
        }
        assertEquals(listOf("joined", """Phone POST /api/key {"key":"ok"}""", "Phone GET /api/now "), rig.told.toList())
    }

    @Test fun `a stranger gets the page and nothing else`() = rig.line().use { l ->
        assertEquals("the page", l.ask("GET", "/").text)
        assertEquals("pair", l.ask("GET", "/api/state").json.getString("error"))
        assertEquals(401, l.ask("POST", "/api/key", body = """{"key":"ok"}""").status)
        assertEquals(409, l.ask("POST", "/api/pair", rig.page(), """{"code":"123456"}""").status)
        assertEquals(200, l.ask("GET", "/api/send?k=good&u=x").status)
    }

    @Test fun `a pass from a paired phone pairs one more page, once`() {
        val phone = rig.phone()
        rig.line().use { l ->
            val pass = l.ask("POST", "/api/pass", phone).json.getString("pass")
            assertNotNull(l.ask("POST", "/api/pair", rig.page(), """{"pass":"$pass"}""").head["set-cookie"])
            assertEquals(401, l.ask("POST", "/api/pair", rig.page(), """{"pass":"$pass"}""").status)
        }
    }

    @Test fun `the TV proves to a phone that it is the one, without being told the key`() {
        val phone = rig.phone()
        val word = KeyRing.sha(phone.getValue("Cookie").substringAfter('=')) + ":" + KeyRing.sha(phone.getValue("X-Tvf-Page"))
        val id = KeyRing.sha("id:$word").take(32)
        val once = KeyRing.newKey().take(32)
        rig.line().use { l ->
            assertEquals(KeyRing.sha("proof:$word:$once"), l.ask("GET", "/api/proof?id=$id&n=$once").json.getString("proof"))
            for (wrong in listOf("id=${KeyRing.newKey().take(32)}&n=$once", "id=$id&n=1", "id=$id", "")) assertEquals(wrong, 404, l.ask("GET", "/api/proof?$wrong").status)
            rig.ring.clear()
            assertEquals(404, l.ask("GET", "/api/proof?id=$id&n=$once").status)
        }
    }

    @Test fun `the name a TV goes by on the network fits`() {
        assertEquals("Living room", Announce.name(" Living room ", "X1"))
        assertEquals("X1", Announce.name("  ", "X1"))
        assertEquals("X1", Announce.name(null, "X1"))
        assertEquals("α".repeat(31), Announce.name("α".repeat(40), "X1"))
        assertEquals("\uD83D\uDCFA".repeat(15), Announce.name("\uD83D\uDCFA".repeat(20), "X1"))
    }

    @Test fun `the assistant's key presses buttons and hands out no keys`() {
        val key = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
        rig.line().use { l ->
            assertEquals(200, l.ask("POST", "/api/key", key, "{}").status)
            listOf("/api/token", "/api/pass", "/api/assistant", "/api/assistant/key", "/api/setup", "/api/ask").forEach { assertEquals(it, 403, l.ask("POST", it, key, "{}").status) }
        }
    }

    @Test fun `the touch pad's moves arrive in order`() {
        val phone = rig.phone()
        rig.told.clear()
        rig.touchPad(phone).use { l ->
            assertEquals(101, l.answer()!!.status)
            l.move("3 4 0 "); l.move("0 0 0 click")
            until("both moves") { rig.told.size == 2 }
        }
        assertEquals(listOf("point 3 4 0 ", "point 0 0 0 click"), rig.told.toList())
    }

    // The two halves of a phone's key.

    @Test fun `the cookie alone opens nothing, in whatever way it is sent`() {
        val phone = rig.phone()
        val cookie = mapOf("Cookie" to phone.getValue("Cookie"))
        val key = phone.getValue("Cookie").substringAfter('=')
        rig.told.clear()
        rig.line().use { l ->
            assertEquals(200, l.ask("POST", "/api/key", phone, "{}").status)
            listOf(cookie, mapOf("X-Tvf-Key" to key), cookie + rig.page(), phone - "Cookie", phone - "Cookie" + mapOf("X-Tvf-Page" to key)).forEach {
                assertEquals(401, l.ask("POST", "/api/key", it, "{}").status)
                assertEquals(401, l.ask("GET", "/api/state", it).status)
                assertEquals(401, l.ask("GET", "/api/icon?id=a&v=", it).status)
            }
        }
        rig.touchPad(cookie).use { assertEquals(401, it.answer()!!.status) }
        assertEquals(1, rig.told.size)
    }

    @Test fun `the touch pad's line brings the second half among its protocols`() {
        val phone = rig.phone()
        val second = phone.getValue("X-Tvf-Page")
        rig.touchPad(phone - "X-Tvf-Page", mapOf("Sec-WebSocket-Protocol" to "tvf, tvf.$second")).use {
            val a = it.answer()!!
            assertEquals(101, a.status)
            assertEquals("tvf", a.head["sec-websocket-protocol"])
        }
    }

    @Test fun `a picture opens with the word for pictures, and nothing else does`() {
        val phone = rig.phone()
        val cookie = phone - "X-Tvf-Page"
        val word = rig.ring.pictures(phone.mapKeys { it.key.lowercase() })
        rig.line().use { l ->
            listOf("/api/icon?id=a&v=$word", "/api/picture?id=a&v=$word", "/api/art?x&v=$word").forEach { assertEquals(it, 200, l.ask("GET", it, cookie).status) }
            assertEquals(401, l.ask("GET", "/api/icon?id=a&v=$word").status)
            assertEquals(401, l.ask("GET", "/api/screen?v=$word", cookie).status)
            assertEquals(401, l.ask("GET", "/api/state?v=$word", cookie).status)
            assertEquals(401, l.ask("POST", "/api/icon?v=$word", cookie, "{}").status)
        }
    }

    /** A phone from before there was a second half: the TV knows the hash of its cookie, and that is all there is. */
    private fun paired(before: String = KeyRing.newKey()): Map<String, String> {
        rig.store.put(KeyRing.OLD, rig.store.get(KeyRing.OLD) + KeyRing.sha(before))
        return mapOf("Cookie" to "tvf=$before")
    }

    @Test fun `a phone paired before goes on without a code, and from then on its cookie alone is not enough`() {
        val old = paired()
        val page = old + rig.page()
        rig.line().use { l ->
            assertEquals("a page still open from before", 200, l.ask("POST", "/api/key", old, "{}").status)
            assertEquals("the new page", 200, l.ask("GET", "/api/state", page).status)
            assertEquals(200, l.ask("POST", "/api/key", page, "{}").status)
            assertEquals(401, l.ask("POST", "/api/key", old, "{}").status)
            assertEquals(401, l.ask("POST", "/api/key", old + rig.page(), "{}").status)
        }
        assertEquals(1, rig.ring.phones)
        assertEquals("after a restart too", Who.Phone, KeyRing(rig.store).who(page.mapKeys { it.key.lowercase() }))
    }

    @Test fun `a shortcut's key from before still works in its header`() {
        val key = KeyRing.newKey().also { paired(it) }
        rig.line().use { assertEquals(200, it.ask("POST", "/api/open", mapOf("X-Tvf-Key" to key), "{}").status) }
    }

    @Test fun `links saved on a phone from before are still known as its own`() {
        val key = KeyRing.newKey()
        val headers = (paired(key) + rig.page()).mapKeys { it.key.lowercase() }
        val before = KeyRing.sha("shortcut:$key").take(24)
        assertEquals(before, rig.ring.proof(mapOf("cookie" to "tvf=$key")))
        rig.ring.who(headers)
        assertEquals(before, rig.ring.proof(headers))
        val new = rig.phone().mapKeys { it.key.lowercase() }
        assertFalse(rig.ring.proof(new) == rig.ring.proof(new - "x-tvf-page"))
    }

    /** One cookie for https and http, or for two ports, but storage for each. */
    @Test fun `the same phone at a second address pairs once more and both go on`() {
        val first = rig.phone()
        val second = rig.phone(rig.page() + mapOf("Cookie" to first.getValue("Cookie")))
        assertEquals(first["Cookie"], second["Cookie"])
        rig.line().use { l -> listOf(first, second).forEach { assertEquals(200, l.ask("GET", "/api/now", it).status) } }
        assertEquals(1, rig.ring.phones)
    }

    @Test fun `a page from before an update is told to open again, and no code is spent on it`() {
        rig.desk.show()
        val code = rig.desk.code
        rig.line().use { assertEquals(409, it.ask("POST", "/api/pair", body = """{"code":"$code"}""").status) }
        assertEquals(code, rig.desk.code)
    }

    @Test fun `nothing is handed out to a phone that was just forgotten`() {
        val phone = rig.phone().mapKeys { it.key.lowercase() }
        assertNotNull(rig.ring.give(phone) { "a key" })
        rig.ring.clear()
        assertEquals(null, rig.ring.give(phone) { "a key" })
    }

    // Photos and videos.

    private fun files() = rig.dir.walk().filter { it.isFile }.map { it.name }.toSet()
    private fun picture(phone: Map<String, String>, size: Int) = phone + mapOf("Content-Type" to "image/png", "Content-Length" to "$size")

    @Test fun `a photo is shown and the next one takes its place`() {
        val phone = rig.phone()
        rig.line().use { l ->
            assertEquals(200, l.ask("POST", "/api/show", picture(phone, 5), "first").status)
            assertEquals(200, l.ask("POST", "/api/show", picture(phone, 6), "second").status)
            assertEquals(400, l.ask("POST", "/api/show", picture(phone, 4) + ("Content-Type" to "text/html"), "html").status)
        }
        assertEquals("second", java.io.File(rig.dir, "show/current").readText())
        assertEquals(setOf("current", "kind"), files())
    }

    @Test fun `a photo that breaks off leaves nothing behind, and the last one stays`() {
        val phone = rig.phone()
        rig.line().use { assertEquals(200, it.ask("POST", "/api/show", picture(phone, 5), "first").status) }
        rig.line().use { l ->
            l.send("POST", "/api/show", picture(phone, 900_000), "x".repeat(100_000))
            until("it is coming in") { files().size == 3 }
        }
        until("it is gone") { files() == setOf("current", "kind") }
        assertEquals("first", java.io.File(rig.dir, "show/current").readText())
    }

    @Test fun `what does not fit is turned away before it is sent, with a reason`() {
        val phone = rig.phone()
        rig.line().use { l ->
            val a = l.ask("POST", "/api/show", picture(phone, 1_000_001), "x".repeat(200_000))
            assertEquals(507, a.status)
            assertEquals("There is not enough room on the TV for that", a.json.getString("error"))
        }
        assertEquals(emptySet<String>(), files())
    }

    @Test fun `two that fit one by one but not together do not both come in`() {
        val phone = rig.phone()
        val first = rig.line()
        first.send("POST", "/api/show", picture(phone, 600_000), "x".repeat(1_000))
        until("the first is coming in") { files().size == 1 }
        rig.line().use { assertEquals(507, it.ask("POST", "/api/show", picture(phone, 600_000), "").status) }
        first.close()
        until("the first is gone") { files().isEmpty() }
        rig.line().use { assertEquals(200, it.ask("POST", "/api/show", picture(phone, 600_000), "x".repeat(600_000)).status) }
    }

    @Test fun `what an earlier run left is found, what is on the TV now is not`() {
        val phone = rig.phone()
        rig.line().use { it.ask("POST", "/api/show", picture(phone, 5), "first") }
        java.io.File(rig.dir, "coming/new1.tmp").writeText("half")
        assertEquals(listOf("new1.tmp"), rig.app.inbox.leftovers().map { it.name })
        java.io.File(rig.dir, "show/current").setLastModified(System.currentTimeMillis() - Inbox.OLD - 5_000)
        assertEquals(setOf("new1.tmp", "current"), rig.app.inbox.leftovers().map { it.name }.toSet())
    }

    // Where it may be asked from.

    @Test fun `only an address of the owner's own networks is answered`() {
        fun home(text: String) = homePeer(java.net.InetAddress.getByName(text))
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.254", "192.168.1.20", "169.254.3.4", "100.64.0.1", "100.127.255.254", "::1", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:192.168.1.20")
            .forEach { assertTrue(it, home(it)) }
        listOf("8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.0.1", "100.63.255.255", "100.128.0.1", "11.0.0.1", "2001:db8::1", "2a02:1::1", "::ffff:8.8.8.8", "fec0::1", "ff02::1")
            .forEach { assertFalse(it, home(it)) }
    }

    @Test fun `any other address is hung up on`() {
        rig.close()
        rig = WebRig(home = { false })
        rig.line().use { l ->
            runCatching { l.send("GET", "/") }
            assertTrue(l.ends(500))
        }
        assertEquals(0, rig.web.open)
    }

    @Test fun `through a proxy at home everything works under its name`() {
        val phone = rig.phone() + mapOf("Host" to "tv.lan", "X-Forwarded-For" to "192.168.1.30")
        rig.line().use { assertEquals(200, it.ask("POST", "/api/key", phone, "{}").status) }
        rig.touchPad(phone, mapOf("Origin" to "https://tv.lan")).use { assertEquals(101, it.answer()!!.status) }
        rig.touchPad(phone, mapOf("Origin" to "https://example.com")).use { assertEquals(404, it.answer()!!.status) }
        rig.line().use { assertEquals(403, it.ask("GET", "/api/now", phone + ("Host" to "example.com")).status) }
    }

    // The code on the TV is for people in front of it, not for the assistant.

    @Test fun `while a code is on the TV the assistant cannot see the screen`() {
        val key = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
        val phone = rig.phone()
        rig.line().use { l ->
            assertEquals(200, l.ask("GET", "/api/screen?w=640", key).status)
            rig.desk.show()
            assertEquals(403, l.ask("GET", "/api/screen?w=640", key).status)
            assertEquals(403, l.ask("GET", "/api/screen/live?id=1", key).status)
            assertEquals("buttons still work", 200, l.ask("POST", "/api/key", key, "{}").status)
            assertEquals("a phone still sees it", 200, l.ask("GET", "/api/screen?w=640", phone).status)
            rig.desk.hide()
            assertEquals(200, l.ask("GET", "/api/screen?w=640", key).status)
        }
    }

    @Test fun `a picture taken while a code comes up or goes is not handed to the assistant`() {
        val key = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
        rig.line().use { l ->
            rig.during = { rig.desk.show(); rig.desk.hide() }
            assertEquals(403, l.ask("GET", "/api/screen", key).status)
            rig.during = { rig.desk.show() }
            assertEquals(403, l.ask("GET", "/api/screen", key).status)
        }
    }

    @Test fun `a live picture the assistant has ends when a code comes up, a phone's goes on`() {
        val key = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
        val phone = rig.phone()
        val its = rig.line().also { it.send("GET", "/api/screen/live", key); assertEquals(200, it.answer()!!.status) }
        val ours = rig.line().also { it.send("GET", "/api/screen/live", phone); assertEquals(200, it.answer()!!.status) }
        rig.desk.show()
        rig.web.codeShown()
        assertTrue(its.ends(500))
        assertFalse(ours.ends(200))
    }

    // Off is off, and forgotten is forgotten, for whoever is connected at that moment.

    private fun everythingEnds(how: () -> Unit) {
        val phone = rig.phone()
        val pad = rig.touchPad(phone).also { it.answer() }
        val picture = rig.line().also { it.send("GET", "/api/screen/live", phone); it.answer() }
        val quiet = rig.line().also { it.ask("GET", "/api/now", phone) }
        val stranger = rig.line().also { it.ask("GET", "/") }
        val busy = rig.line().also { it.send("GET", "/api/slow", phone) }
        until("all of them are open") { rig.web.open >= 5 }
        rig.told.clear()
        how()
        assertEquals(0, rig.web.open)
        runCatching { pad.move("9 9 0 click") }
        listOf(pad, picture, quiet, stranger, busy).forEachIndexed { i, l -> assertTrue("line $i goes on", l.ends(500)) }
        assertTrue("${rig.told}", rig.told.isEmpty())
    }

    @Test fun `switching the remote off ends every open connection`() {
        everythingEnds { rig.web.stop() }
        assertTrue(runCatching { rig.line() }.isFailure)
        assertTrue("it comes back", rig.web.start())
    }

    @Test fun `forgetting all phones ends every open connection`() = everythingEnds { rig.ring.clear(); rig.web.hangUp() }

    @Test fun `the remote comes back on the same port, and the phone goes on`() {
        val phone = rig.phone()
        val port = rig.port
        val open = rig.line().also { it.ask("GET", "/api/now", phone) }
        rig.web.stop()
        val again = RemoteWeb(port, rig.desk, KeyRing(rig.store), rig.app)
        assertTrue(again.start())
        assertTrue(open.ends(500))
        assertEquals(200, rig.line().use { it.ask("GET", "/api/now", phone).status })
        again.stop()
    }

    // How many, and for how long.

    @Test fun `a connection that says nothing is ended soon, a paired phone's is not`() {
        with(OpenLines.Limits(patience = 300))
        val phone = rig.phone()
        val quiet = rig.line().also { it.ask("GET", "/api/now", phone) }
        val silent = rig.line()
        val drip = rig.line()
        Thread { runCatching { repeat(100) { drip.raw("G"); Thread.sleep(50) } } }.start()
        val asks = rig.line()
        Thread { runCatching { repeat(100) { asks.ask("GET", "/"); Thread.sleep(50) } } }.start()
        assertTrue("silent", silent.ends(1_500))
        assertTrue("a letter at a time", drip.ends(1_500))
        until("one that only fetches the page") { rig.web.open == 1 }
        assertFalse("the phone's", quiet.ends(500))
        assertEquals(200, quiet.ask("GET", "/api/now", phone).status)
    }

    @Test fun `the time the TV needs is not held against anyone`() {
        with(OpenLines.Limits(patience = 300))
        val phone = rig.phone()
        assertEquals(200, rig.line().use { it.ask("GET", "/api/slow", phone).status })
    }

    @Test fun `an answer nobody takes does not hold a connection`() {
        with(OpenLines.Limits(patience = 300))
        rig.line().use { l ->
            l.socket.receiveBufferSize = 4096
            runCatching { repeat(200_000) { l.send("GET", "/") } }
            until("it is ended") { rig.web.open == 0 }
        }
    }

    @Test fun `a flood of silent connections leaves room for the phones`() {
        val phone = rig.phone()
        val quiet = rig.line().also { it.ask("GET", "/api/now", phone) }
        val before = Thread.activeCount()
        val flood = (1..400).mapNotNull { runCatching { rig.line() }.getOrNull() }
        val most = OpenLines.Limits()
        until("the flood is held back") { rig.web.open <= most.strangersPerAddress + 1 }
        assertTrue("threads: ${Thread.activeCount() - before}", Thread.activeCount() - before <= most.all + 32)
        assertEquals(200, quiet.ask("GET", "/api/now", phone).status)
        assertEquals(200, rig.line().use { it.ask("GET", "/api/now", phone).status })
        flood.forEach { it.close() }
    }

    /** Behind a proxy all phones have one address, and each may have the remote open twice: in the browser and on its home screen. */
    @Test fun `four phones with everything open at once never meet a limit`() {
        val phones = (1..4).flatMap { rig.phone().let { p -> listOf(p, p) } }
        val pads = phones.map { rig.touchPad(it) }
        val pictures = phones.map { p -> rig.line().also { it.send("GET", "/api/screen/live", p) } }
        val rest = phones.flatMap { p -> List(5) { rig.line() to p } }
        // Each browser opens all it wants before it asks for anything.
        repeat(3) {
            rest.forEach { (l, p) -> l.send("POST", "/api/key", p, "{}") }
            rest.forEach { (l, _) -> assertEquals(200, l.answer()!!.status) }
        }
        pads.forEach { assertEquals(101, it.answer()!!.status) }
        pictures.forEach { assertEquals(200, it.answer()!!.status) }
        assertEquals(56, rig.web.open)
        rig.told.clear()
        pads.forEach { it.move("1 1 0 ") }
        until("every pad still works") { rig.told.size == 8 }
        assertFalse(pictures.any { it.ends(30) })
    }

    @Test fun `the assistant's open connections end with its key`() {
        val key = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
        val phone = rig.phone()
        val its = rig.line().also { it.ask("GET", "/api/now", key) }
        val ours = rig.line().also { it.ask("GET", "/api/now", phone) }
        rig.ring.newAssistant()
        rig.web.hangUp { it.who == Who.Assistant }
        assertTrue(its.ends(500))
        assertEquals(200, ours.ask("GET", "/api/now", phone).status)
    }
}
