package org.tvfreedom.core.photos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.Collections
import java.util.Locale
import kotlin.concurrent.thread

class ImmichTest {
    private val key = "test-key-1"
    private val flat = setOf("type", "visibility", "isFavorite", "albumIds")
    private val asked: MutableList<JSONObject> = Collections.synchronizedList(ArrayList())
    private var running: Web? = null

    @After fun stop() {
        running?.close()
    }

    /** A pretend Immich that is as strict about the two forms as the real one. */
    private fun server(version: Triple<Int, Int, Int> = Triple(2, 3, 0), empty: Boolean = false, denied: String = "", slow: String = "", before: (Call) -> Answered? = { null }): ImmichServer {
        val s = Web { x ->
            before(x)?.let { return@Web it }
            val path = x.path.removePrefix("/api")
            if (slow == path) Thread.sleep(2_000)
            val open = path.startsWith("/server/")
            if (open) assertFalse("the key is not needed here", "x-api-key" in x.headers)
            when {
                !open && x.headers["x-api-key"] != key -> Answered(401, """{"message":"Invalid API key"}""")
                denied.isNotEmpty() && path.startsWith(denied) -> Answered(403, "{}")
                path == "/server/ping" -> Answered(200, """{"res":"pong"}""")
                path == "/server/version" -> Answered(200, """{"major":${version.first},"minor":${version.second},"patch":${version.third}}""")
                path == "/albums" -> Answered(200, """[{"id":"a1","albumName":"Summer","assetCount":12},{"id":"a2","albumName":"Home","assetCount":3}]""")
                path == "/search/random" -> {
                    val body = JSONObject(x.body)
                    asked += body
                    val new = version.first > 3 || version.first == 3 && version.second >= 2
                    val mixed = body.has("filter") && body.keySet().any { it in flat }
                    if (mixed || (body.has("filter") && !new)) Answered(400, "{}")
                    else Answered(200, if (empty) "[]" else photos(body))
                }
                path.endsWith("/thumbnail?size=preview") -> Answered(200, "picture")
                else -> Answered(404, "{}")
            }
        }
        running = s
        return ImmichServer(s.address, key, 500, 500)
    }

    private fun photos(body: JSONObject): String {
        val album = body.optJSONArray("albumIds")?.getString(0).orEmpty()
        return JSONArray((1..3).map { JSONObject().put("id", "$album-p$it").put("type", "IMAGE").put("localDateTime", "2024-07-14T23:30:00.000Z").put("exifInfo", JSONObject().put("city", "Nafplio").put("country", "Greece")) }).toString()
    }

    @Test
    fun theOldForm() {
        val s = server()
        assertEquals(3, s.random(s.version(), 50, Pick.All, emptyList()).size)
        assertEquals(setOf("size", "type", "visibility", "withExif"), asked[0].keySet())
        s.random(2 to 3, 50, Pick.Favorites, emptyList())
        assertTrue(asked[1].getBoolean("isFavorite"))
        // Two albums in one request would ask for the photos that are in both.
        assertEquals(6, s.random(3 to 1, 50, Pick.Albums, listOf("a1", "a2")).size)
        assertEquals(listOf("a1", "a2"), asked.drop(2).map { it.getJSONArray("albumIds").apply { assertEquals(1, length()) }.getString(0) })
    }

    @Test
    fun theNewForm() {
        val s = server(Triple(3, 2, 0))
        s.random(s.version(), 50, Pick.Albums, listOf("a1", "a2"))
        assertEquals(setOf("size", "withExif", "filter"), asked.single().keySet())
        val f = asked[0].getJSONObject("filter")
        assertEquals("IMAGE", f.getJSONObject("type").getString("eq"))
        assertEquals("timeline", f.getJSONObject("visibility").getString("eq"))
        assertEquals(2, f.getJSONObject("albumIds").getJSONArray("any").length())
        s.random(4 to 0, 50, Pick.Favorites, emptyList())
        assertTrue(asked[1].getJSONObject("filter").getJSONObject("isFavorite").getBoolean("eq"))
        assertFalse(asked[1].getJSONObject("filter").has("albumIds"))
    }

    @Test
    fun noAlbumsMeansNoPhotosAndNoQuestion() {
        assertTrue(server().random(2 to 3, 50, Pick.Albums, emptyList()).isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun connects() {
        val s = server(Triple(3, 2, 1))
        val c = ImmichServer.connect("192.168.1.20:2283", key) { s }
        assertEquals(listOf("Summer", "Home"), c.albums.map { it.name })
        assertFalse(c.empty)
        assertArrayEquals("picture".toByteArray(), s.picture("p1"))
    }

    @Test
    fun anEmptyLibraryIsNotAnError() {
        val s = server(empty = true)
        assertTrue(ImmichServer.connect("192.168.1.20:2283", key) { s }.empty)
    }

    private fun wrong(s: ImmichServer): String = assertThrows(IOException::class.java) { ImmichServer.connect("192.168.1.20:2283", key) { s } }.message.orEmpty()

    @Test
    fun saysWhatIsWrong() {
        val s = server()
        assertTrue(wrong(ImmichServer(s.address, "another-key", 500, 500)).startsWith("Immich did not accept the key"))
        stop2()
        for ((path, permission) in listOf("/albums" to "album.read", "/search" to "asset.read", "/assets" to "asset.view")) {
            assertTrue(path, wrong(server(denied = path)).endsWith("give it the permission $permission"))
            stop2()
        }
        // Another program on that port.
        assertTrue(wrong(server { Answered(200, "<html>") }).contains("not Immich"))
        stop2()
        assertTrue(wrong(server { Answered(502, "") }).isNotEmpty())
        stop2()
        // Readable, but not what was asked for. It must be a message and not a crash.
        val odd = server { x -> if (x.path == "/api/server/ping") null else Answered(200, if (x.path == "/api/albums") "[{}]" else "{}") }
        assertThrows(IOException::class.java) { odd.version() }
        assertThrows(IOException::class.java) { odd.albums() }
        assertThrows(IOException::class.java) { odd.random(2 to 3, 5, Pick.All, emptyList()) }
    }

    private fun stop2() = running!!.close()

    @Test
    fun aServerThatDoesNotAnswer() {
        val slow = server(slow = "/server/ping")
        assertTrue(wrong(slow).startsWith("Nothing answered"))
        stop2()
        assertThrows(ImmichServer.Unreachable::class.java) { slow.version() }
        val stuck = server(slow = "/search/random")
        assertThrows(ImmichServer.Unreachable::class.java) { stuck.random(2 to 3, 5, Pick.All, emptyList()) }
    }

    @Test
    fun theKeyNeverFollowsARedirect() {
        var elsewhere = 0
        Web { elsewhere++; Answered(200, "[]") }.use { other ->
            val s = server { Answered(302, "", other.address + "/") }
            assertThrows(IOException::class.java) { s.albums() }
            assertEquals(0, elsewhere)
        }
    }

    @Test
    fun addresses() {
        assertEquals(listOf("http://192.168.1.20:2283", "http://192.168.1.20"), ImmichServer.addresses("192.168.1.20"))
        assertEquals(listOf("http://192.168.1.20:8080"), ImmichServer.addresses(" 192.168.1.20:8080/photos "))
        assertEquals(listOf("https://photos.example.org"), ImmichServer.addresses("photos.example.org/api"))
        assertEquals(listOf("http://100.64.0.3:2283", "http://100.64.0.3"), ImmichServer.addresses("100.64.0.3"))
        // A key in the open does not go over the internet.
        for (bad in listOf("http://photos.example.org", "http://100.20.0.3", "", "ftp://nas")) assertThrows(bad, IOException::class.java) { ImmichServer.addresses(bad) }
        assertThrows(IOException::class.java) { ImmichServer.connect("192.168.1.20", " ") }
    }

    @Test
    fun captions() {
        fun c(place: String?, time: String) = ImmichServer.caption(place, time, Locale.UK)
        // The date where it was taken, whatever time zone the TV is in.
        assertEquals("Nafplio, 14 July 2024", c("Nafplio", "2024-07-14T23:30:00.000Z"))
        assertEquals("14 July 2024", c(null, "2024-07-14T00:10:00.000Z"))
        assertEquals("Nafplio", c("Nafplio", ""))
        assertEquals("", c(null, "null"))
        val some = ImmichServer.shots("""[{"id":"1","type":"IMAGE","localDateTime":"2020-01-02T00:00:00.000Z","exifInfo":{"city":null,"country":"Greece"}},{"id":"2","type":"VIDEO"},{"id":"3"}]""", Locale.UK)
        assertEquals(listOf("1" to "Greece, 2 January 2020", "3" to ""), some.map { it.id to it.caption })
        assertThrows(IOException::class.java) { ImmichServer.shots("<html>") }
    }
}

private class Call(val path: String, val headers: Map<String, String>, val body: String)

private class Answered(val code: Int, val body: String, val location: String? = null)

/** Just enough of a web server to answer a test. */
private class Web(answer: (Call) -> Answered) : AutoCloseable {
    private val door = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val address = "http://127.0.0.1:${door.localPort}"

    init {
        thread(isDaemon = true) {
            try {
                while (true) door.accept().let { s ->
                    thread(isDaemon = true) {
                        runCatching {
                            s.use {
                                val input = s.getInputStream().bufferedReader()
                                val path = input.readLine().split(' ')[1]
                                val headers = generateSequence { input.readLine().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                                val body = CharArray(headers["content-length"]?.toInt() ?: 0).also { if (it.isNotEmpty()) input.read(it) }
                                val a = answer(Call(path, headers, String(body)))
                                val head = "HTTP/1.1 ${a.code} x\r\nContent-Length: ${a.body.length}\r\nConnection: close\r\n" + (a.location?.let { "Location: $it\r\n" } ?: "") + "\r\n"
                                s.getOutputStream().write((head + a.body).toByteArray())
                            }
                        }
                    }
                }
            } catch (e: SocketException) {
                // Closed: the test is over.
            }
        }
    }

    override fun close() = door.close()
}
