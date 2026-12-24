package org.tvfreedom.core.remote

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

/** The remote's own server on a port of this computer, with a TV behind it that only writes down what it was told. */
internal class WebRig(limits: OpenLines.Limits = OpenLines.Limits(), val store: Memory = Memory(), home: (InetAddress) -> Boolean = ::homePeer) : Closeable {
    class Memory : KeyRing.Store {
        val sets = HashMap<String, Set<String>>()
        override fun get(name: String) = sets[name].orEmpty()
        override fun put(name: String, words: Set<String>) { sets[name] = words }
    }

    var time = 1_000L
    val desk = PairingDesk({ time }, { "%06d".format((0..999_999).random()) }, { KeyRing.newKey() })
    val ring = KeyRing(store)
    val dir: File = Files.createTempDirectory("tvf").toFile()
    val told = CopyOnWriteArrayList<String>()

    @Volatile var free = Inbox.SPARE + 1_000_000

    /** What happens on the TV while a picture of its screen is taken. */
    @Volatile var during = {}

    val app = object : RemoteWeb.App {
        override fun file(path: String) = if (path == "/") WebReply(200, "text/html", "the page".toByteArray()) else null
        override val inbox = Inbox(File(dir, "coming"), File(dir, "show/current"), { free })
        override fun codeUsed() {}
        override fun joined(from: String) { told += "joined" }
        override fun shared(query: String) = if (query.startsWith("k=good&")) ok() else fail(401, "no")
        override val hasPointer = true
        override fun pointer(dx: Int, dy: Int, wheel: Int, button: String): Boolean { told += "point $dx $dy $wheel $button"; return true }
        override fun warn(what: String) { told += "warn $what" }
        override fun act(who: Who, r: WebRequest): WebReply = when (r.path) {
            "/api/show" -> if (r.headers["content-type"] == "image/png" && inbox.show(r.file!!, "image/png")) ok() else fail(400, "Only photos and videos can be shown")
            "/api/screen" -> { during(); ok() }
            "/api/slow" -> { Thread.sleep(700); ok() }
            "/api/screen/live" -> WebReply(200, "application/octet-stream", ByteArray(0), live = { c -> while (true) { c.getOutputStream().write(1); Thread.sleep(20) } })
            "/api/token" -> json(200, JSONObject().put("key", ring.give(r.headers) { ring.addShortcut() }))
            "/api/pass" -> json(200, JSONObject().put("pass", desk.pass()))
            "/api/glide" -> fail(404, "Nothing here")
            else -> { told += "$who ${r.method} ${r.path} ${r.body}"; ok() }
        }
    }
    val web = RemoteWeb(0, desk, ring, app, limits, home).also { check(it.start()) }
    val port = web.localPort

    fun line(from: String = "127.0.0.1") = Line(Socket(InetAddress.getByName("127.0.0.1"), port, InetAddress.getByName(from), 0))

    /** A phone that is paired, by the code on the TV. What it sends with every request. */
    fun phone(headers: Map<String, String> = page()): Map<String, String> {
        desk.show()
        val a = line().use { it.ask("POST", "/api/pair", headers, body = """{"code":"${desk.code}"}""") }
        desk.hide()
        check(a.status == 200) { a.text }
        return headers + mapOf("Cookie" to a.head.getValue("set-cookie").substringBefore(';'))
    }

    /** What a page has before it is paired: the second half it made for itself. */
    fun page() = mapOf("X-Tvf-Page" to KeyRing.newKey().take(32))

    fun touchPad(phone: Map<String, String>, more: Map<String, String> = emptyMap()) = line().also {
        it.send("GET", "/api/glide", phone + mapOf("Upgrade" to "websocket", "Connection" to "Upgrade", "Sec-WebSocket-Key" to "dGhlIHNhbXBsZSBub25jZQ==", "Origin" to "http://127.0.0.1:$port") + more)
    }

    override fun close() {
        web.stop()
        dir.deleteRecursively()
    }

    class Answer(val status: Int, val head: Map<String, String>, val text: String) {
        val json get() = JSONObject(text)
    }

    inner class Line(val socket: Socket) : Closeable {
        private val input: InputStream = socket.getInputStream()

        fun send(method: String, path: String, more: Map<String, String> = emptyMap(), body: String = "") {
            val head = LinkedHashMap(mapOf("Host" to "127.0.0.1:$port"))
            if (method == "POST") head += mapOf("X-Tvf" to "1", "Content-Length" to "${body.toByteArray().size}")
            head += more
            raw("$method $path HTTP/1.1\r\n" + head.map { "${it.key}: ${it.value}\r\n" }.joinToString("") + "\r\n" + body)
        }

        fun raw(text: String) { socket.getOutputStream().write(text.toByteArray()); socket.getOutputStream().flush() }

        fun ask(method: String, path: String, more: Map<String, String> = emptyMap(), body: String = ""): Answer {
            send(method, path, more, body)
            return checkNotNull(answer()) { "no answer to $path" }
        }

        private fun text(): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return null
                if (b == 10) return out.toString().trimEnd('\r')
                out.write(b)
            }
        }

        fun answer(): Answer? {
            socket.soTimeout = 5_000
            val status = text()?.split(' ')?.get(1)?.toInt() ?: return null
            val head = generateSequence { text()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            return Answer(status, head, String(input.readNBytes(head["content-length"]?.toInt() ?: 0)))
        }

        /** One message on the touch pad's line, as a browser sends it. */
        fun move(what: String) = socket.getOutputStream().write(byteArrayOf(0x81.toByte(), (0x80 or what.length).toByte(), 0, 0, 0, 0) + what.toByteArray())

        /** Whether the TV ends this connection within [ms]. What is still on its way is thrown away. */
        fun ends(ms: Long): Boolean {
            val until = System.nanoTime() + ms * 1_000_000
            while (true) {
                val left = (until - System.nanoTime()) / 1_000_000
                if (left <= 0) return false
                socket.soTimeout = left.toInt().coerceAtLeast(1)
                try { if (input.read() < 0) return true } catch (e: java.net.SocketTimeoutException) { return false } catch (e: java.io.IOException) { return true }
            }
        }

        override fun close() = socket.close()
    }
}

internal fun until(what: String, ms: Long = 3_000, yes: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!yes()) {
        check(System.nanoTime() < end) { "never: $what" }
        Thread.sleep(5)
    }
}
