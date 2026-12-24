package org.tvfreedom.core.remote

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal enum class Who { Phone, Assistant }

/** One request, read whole. What a photo or video brought is in [file], and [refused] is the answer when it was not taken. */
internal class WebRequest(
    val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String,
    val file: File? = null, val sound: ByteArray? = null, val refused: WebReply? = null,
)

/** [live] is for an answer without an end: it is given the connection and keeps writing until the phone leaves. */
internal class WebReply(
    val status: Int, val type: String, val body: ByteArray, val cookie: String? = null, val cache: Boolean = false,
    val live: ((Socket) -> Unit)? = null,
)

internal fun json(status: Int, o: JSONObject, cookie: String? = null) = WebReply(status, "application/json", o.toString().toByteArray(), cookie)
internal fun ok() = json(200, JSONObject().put("ok", true))
internal fun fail(status: Int, why: String) = json(status, JSONObject().put("error", why))

/**
 * The phone remote's door: it takes connections, reads requests, and decides who may ask for what. What a request then
 * does to the TV is [App]'s part. Nothing here is Android's, so it is tested with real connections.
 */
internal class RemoteWeb(
    private val port: Int,
    private val desk: PairingDesk,
    private val ring: KeyRing,
    private val app: App,
    private val limits: OpenLines.Limits = OpenLines.Limits(),
    private val home: (InetAddress) -> Boolean = ::homePeer,
) {
    interface App {
        /** A file that anyone may have, such as the page itself, or null. */
        fun file(path: String): WebReply?
        /** Where a photo or video from a phone goes. */
        val inbox: Inbox
        /** The code may have changed, or a phone was paired. */
        fun codeUsed()
        fun joined(from: String)
        /** A link sent with the Send to TV key, which is checked there. */
        fun shared(query: String): WebReply
        fun act(who: Who, r: WebRequest): WebReply
        val hasPointer: Boolean
        fun pointer(dx: Int, dy: Int, wheel: Int, button: String): Boolean
        fun warn(what: String)
    }

    private val lines = OpenLines(limits)
    @Volatile private var server: ServerSocket? = null
    private val made = AtomicInteger()
    // More threads than connections, because one that was just ended needs a moment to leave its thread.
    private val pool = ThreadPoolExecutor(0, limits.all + 32, 30, TimeUnit.SECONDS, SynchronousQueue()) { work ->
        Thread(work, "tvf-remote-${made.incrementAndGet()}").apply { isDaemon = true }
    }

    val open get() = lines.size
    val localPort get() = server?.localPort ?: 0

    /** False when the port is taken. */
    @Synchronized
    fun start(): Boolean {
        if (server != null) return true
        val s = ServerSocket()
        try {
            // Without it a remote that was switched off could not come back until its last connections are forgotten.
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
        } catch (e: Exception) {
            app.warn("port $port is taken: ${e.message}")
            runCatching { s.close() }
            return false
        }
        server = s
        thread(isDaemon = true, name = "tvf-remote") { while (!s.isClosed) take(s) }
        thread(isDaemon = true, name = "tvf-remote-sweep") {
            while (!s.isClosed) {
                Thread.sleep((limits.patience / 10).coerceIn(20, 1_000))
                lines.sweep()
            }
        }
        return true
    }

    /** Nobody new is let in, and everybody who is here is sent away. */
    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        lines.closeAll()
    }

    /** Ends every connection. Who still has a key may come back at once. */
    fun hangUp(which: (OpenLines.Line) -> Boolean = { true }) = lines.closeAll(which)

    private fun take(s: ServerSocket) {
        val client = try { s.accept() } catch (e: Exception) {
            // Out of file handles, say. That passes, and the remote has to be there afterwards.
            if (!s.isClosed) Thread.sleep(200)
            return
        }
        val line = if (!home(client.inetAddress)) null else lines.open(client, client.inetAddress.hostAddress.orEmpty())
        if (line == null) {
            runCatching { client.close() }
            return
        }
        // Switched off in the moment between: this one was not there yet when the others were sent away.
        if (s.isClosed) return lines.close(line)
        try {
            pool.execute { try { serve(line) } catch (_: Exception) {} finally { lines.close(line) } }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            lines.close(line)
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString("UTF-8")
            if (b == '\n'.code) return out.toString("UTF-8").trimEnd('\r')
            if (out.size() > 4096) return null
            out.write(b)
        }
    }

    private fun read(line: OpenLines.Line, input: InputStream): WebRequest? {
        val first = readLine(input)?.split(' ') ?: return null
        if (first.size < 2) return null
        val headers = HashMap<String, String>()
        var n = 0
        while (n++ < 60) {
            val text = readLine(input) ?: return null
            if (text.isEmpty()) break
            val i = text.indexOf(':')
            if (i > 0) headers[text.substring(0, i).trim().lowercase()] = text.substring(i + 1).trim()
        }
        val who = ring.who(headers)
        line.who = who
        if (ring.familiar(headers)) line.trust()
        if (who != null) line.working()
        val path = first[1].substringBefore('?')
        // A photo or video from a paired phone goes straight to a file, never through memory.
        if (first[0] == "POST" && path == "/api/show") {
            val size = headers["content-length"]?.toLongOrNull() ?: return null
            if (size <= 0 || size > MAX_FILE || !RemoteServer.homeName(headers["host"]) || who == null || headers["x-tvf"] != "1") return null
            val file = app.inbox.take(input, size)
            return WebRequest(first[0], path, "", headers, "", file = file, refused = if (file == null) fail(507, "There is not enough room on the TV for that") else null)
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        // A spoken question may be longer than anything else that is sent, but only from a paired phone.
        val sound = first[0] == "POST" && path == "/api/ask" && headers["content-type"].orEmpty().startsWith("audio/wav")
        if (sound && (!RemoteServer.homeName(headers["host"]) || who != Who.Phone || headers["x-tvf"] != "1")) return null
        if (length > (if (sound) MAX_SOUND else MAX_BODY) || length < 0) return null
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val r = input.read(body, got, length - got)
            if (r < 0) return null
            got += r
        }
        if (sound) return WebRequest(first[0], path, "", headers, "", sound = body)
        return WebRequest(first[0], path, first[1].substringAfter('?', ""), headers, String(body))
    }

    private fun serve(line: OpenLines.Line) {
        val c = line.socket
        c.soTimeout = 60_000
        c.tcpNoDelay = true
        val input = BufferedInputStream(c.getInputStream())
        val output = c.getOutputStream()
        while (true) {
            line.waiting()
            val request = read(line, input) ?: break
            line.working()
            if (request.path == "/api/glide" && mayGlide(line.who, request)) {
                // Of the protocols the page offers, one is only a name and the other is its second half. The name goes back.
                val name = request.headers["sec-websocket-protocol"]?.split(',')?.map { it.trim() }?.firstOrNull { it == KeyRing.COOKIE }
                return PadLine.serve(c, input, request.headers.getValue("sec-websocket-key"), name, app::pointer)
            }
            val reply = request.refused ?: runCatching { answer(line, request) }.getOrElse {
                app.warn("request failed: ${it.message}")
                fail(500, "Something went wrong on the TV")
            }
            request.file?.delete() // still there only when it was not shown
            val head = buildString {
                append("HTTP/1.1 ${reply.status} ${if (reply.status == 200) "OK" else "Error"}\r\n")
                append("Content-Type: ${reply.type}\r\n")
                // No length means "until the connection closes", which also makes proxies pass each piece on at once.
                if (reply.live == null) append("Content-Length: ${reply.body.size}\r\n")
                append(if (reply.cache) "Cache-Control: private, max-age=86400\r\n" else if (reply.live != null) "Cache-Control: no-store, no-transform\r\nX-Accel-Buffering: no\r\n" else "Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n")
                reply.cookie?.let { append("Set-Cookie: ${KeyRing.COOKIE}=$it; Max-Age=31536000; Path=/; HttpOnly; SameSite=Strict\r\n") }
                append(if (reply.live == null) "Connection: keep-alive\r\n\r\n" else "Connection: close\r\n\r\n")
            }
            if (reply.live == null) line.waiting()
            output.write(head.toByteArray())
            if (reply.live != null) return reply.live.invoke(c)
            output.write(reply.body)
            output.flush()
            if (request.refused != null) return letGo(c, input)
        }
    }

    /** Ends a connection on which more is coming than is wanted, in a way that lets the phone read why. */
    private fun letGo(c: Socket, input: InputStream) {
        c.shutdownOutput()
        c.soTimeout = 1_000
        val until = System.nanoTime() + 3_000_000_000
        val buf = ByteArray(1 shl 16)
        while (System.nanoTime() < until && input.read(buf) >= 0) Unit
    }

    /** The touch pad's open line. A browser cannot add our header to one, but it says truthfully which page opened it. */
    private fun mayGlide(who: Who?, r: WebRequest): Boolean =
        r.method == "GET" && r.headers["upgrade"].equals("websocket", ignoreCase = true) && r.headers["sec-websocket-key"] != null &&
            RemoteServer.homeName(r.headers["host"]) && r.headers["host"] != null && r.headers["origin"].orEmpty().substringAfter("://") == r.headers["host"] &&
            who == Who.Phone && app.hasPointer

    private fun answer(line: OpenLines.Line, r: WebRequest): WebReply {
        if (!RemoteServer.homeName(r.headers["host"])) return fail(403, "Open the remote by the address the TV shows")
        if (r.method == "GET") app.file(r.path)?.let { return it }
        if (!r.path.startsWith("/api/")) return fail(404, "Nothing here")
        // A page on another site cannot set this header, so it cannot press buttons through a paired phone.
        if (r.method == "POST" && r.headers["x-tvf"] != "1") return fail(403, "Not from the remote page")
        if (r.method == "POST" && r.path == "/api/pair") return pair(line, r)
        if (r.method == "GET" && r.path == "/api/send") return app.shared(r.query)
        if (r.method == "GET" && r.path == "/api/proof") return ring.prove(r.query)?.let { json(200, JSONObject().put("proof", it)) } ?: fail(404, "Not a phone of this TV")
        val who = line.who ?: if (picture(r)) Who.Phone else return fail(401, "pair")
        if (who != Who.Phone && RemoteServer.phoneOnly(r.path)) return fail(403, "Only a paired phone can do that")
        if (who == Who.Assistant && r.path.startsWith("/api/screen") && r.path != "/api/screen/ack") return withoutCode(line, r)
        return app.act(who, r)
    }

    /**
     * The TV's screen for the assistant, which must never read a pairing code off it: with one it could pair as a phone
     * and keep that key after its own was taken away. A picture counts only if no code was up from before it was taken
     * until after. The line is marked before the look at the desk, so a code that comes up now ends it. See [codeShown].
     */
    private fun withoutCode(line: OpenLines.Line, r: WebRequest): WebReply {
        val before = desk.shows
        line.picture = true
        val reply = if (desk.code == null) app.act(Who.Assistant, r) else null
        if (reply == null || desk.code != null || desk.shows != before) {
            line.picture = false
            return fail(403, "The TV is showing a pairing code")
        }
        if (reply.live == null) line.picture = false
        return reply
    }

    /** Call this when the desk has a code and before the TV draws it. */
    fun codeShown() = hangUp { it.who == Who.Assistant && it.picture }

    /** A picture that the browser itself fetches for the page. See [KeyRing]. */
    private fun picture(r: WebRequest) = r.method == "GET" && r.path in PICTURES &&
        ring.mayHavePicture(r.headers, r.query.split('&').firstOrNull { it.startsWith("v=") }?.substringAfter('=').orEmpty())

    private fun pair(line: OpenLines.Line, r: WebRequest): WebReply {
        // A page from before an update is still open on the phone. It is told before a code is spent on it.
        if (KeyRing.second(r.headers) == null) return fail(409, "Close this page and open it again")
        val o = JSONObject(r.body.ifEmpty { "{}" })
        if (o.has("pass")) {
            val key = synchronized(ring) { if (desk.usePass(o.optString("pass"))) ring.addPage(r.headers) else null }
            return key?.let { admit(line, it) } ?: fail(401, "Pair this phone again")
        }
        val answer = desk.pair(line.from, o.optString("code"))
        app.codeUsed()
        return when (answer) {
            PairingDesk.Answer.Paired -> admit(line, ring.addPage(r.headers)!!)
            PairingDesk.Answer.Closed -> fail(429, "Too many wrong codes. Wait ten minutes")
            PairingDesk.Answer.NotShown -> fail(409, "The TV is not showing a code right now")
            PairingDesk.Answer.Old, PairingDesk.Answer.WrongAndNew -> fail(401, "That is not the code. The TV is showing a new one")
            PairingDesk.Answer.Wrong -> fail(401, "That is not the code on the TV")
        }
    }

    private fun admit(line: OpenLines.Line, key: String): WebReply {
        app.joined(line.from)
        return json(200, JSONObject().put("ok", true), cookie = key)
    }

    companion object {
        private val PICTURES = setOf("/api/picture", "/api/icon", "/api/art")
        private const val MAX_BODY = 8 * 1024
        private const val MAX_FILE = 700L * 1024 * 1024
        private const val MAX_SOUND = 44 + 30 * 16_000 * 2 // thirty seconds of speech
    }
}
