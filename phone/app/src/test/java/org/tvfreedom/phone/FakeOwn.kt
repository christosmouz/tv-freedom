package org.tvfreedom.phone

import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.phone.tv.PhoneKey
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/** A TV with tv-freedom, as far as the app itself talks to one: KeyRing and RemoteWeb in the TV app, in short. */
class FakeOwn(port: Int = 0) {
    private val server = ServerSocket(port, 20, InetAddress.getByName("127.0.0.1"))
    val at = "127.0.0.1:${server.localPort}"
    val port = server.localPort
    val code = "123456"
    val pass = "ab".repeat(32)
    val words = ConcurrentLinkedQueue<String>()
    /** What was asked by a paired phone, and with what. */
    val asked = ConcurrentLinkedQueue<String>()
    /** Every key that ever came here. */
    val keysSeen = ConcurrentLinkedQueue<String>()
    @Volatile var old = false
    @Volatile var refuses: String? = null

    init { thread(isDaemon = true) { while (true) { val s = runCatching { server.accept() }.getOrNull() ?: break; thread(isDaemon = true) { s.use { runCatching { answer(it) } } } } } }

    private fun line(i: InputStream): String { val b = StringBuilder(); while (true) { val c = i.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }

    private fun answer(s: Socket) {
        val i = s.getInputStream().buffered()
        val (method, path) = line(i).split(' ')
        val head = HashMap<String, String>()
        while (true) { val l = line(i); if (l.isEmpty()) break; head[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
        val body = ByteArray(head["content-length"]?.toInt() ?: 0).also { var n = 0; while (n < it.size) n += i.read(it, n, it.size - n) }
        fun json() = runCatching { JSONObject(String(body)) }.getOrDefault(JSONObject())
        fun say(status: Int, o: JSONObject, more: String = "") {
            val b = o.toString().toByteArray()
            s.getOutputStream().apply { write("HTTP/1.1 $status X\r\nContent-Type: application/json\r\n${more}Content-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
        }
        fun no(status: Int, why: String) = say(status, JSONObject().put("error", why))
        val key = Regex("tvf=([0-9a-f]+)").find(head["cookie"].orEmpty())?.groupValues?.get(1).orEmpty(); val half = head["x-tvf-page"].orEmpty()
        if (key.isNotEmpty()) keysSeen += key
        if (path.startsWith("/api/proof") && !old) {
            val (id, once) = Regex("id=(\\w+)&n=(\\w+)").find(path)!!.destructured
            val w = words.firstOrNull { PhoneKey.sha("id:$it").take(32) == id } ?: return no(404, "Not a phone of this TV")
            return say(200, JSONObject().put("proof", PhoneKey.sha("proof:$w:$once")))
        }
        if (path == "/api/pair") {
            val o = json()
            if (head["x-tvf"] != "1" || o.optString("code") != code && o.optString("pass") != pass) return no(403, "That is not the code on the TV")
            val given = PhoneKey.word() + PhoneKey.word()
            words += PhoneKey.sha(given) + ":" + PhoneKey.sha(half)
            return say(200, JSONObject(), "Set-Cookie: tvf=$given; Path=/; HttpOnly; SameSite=Strict\r\n")
        }
        if (PhoneKey.sha(key) + ":" + PhoneKey.sha(half) !in words) return no(401, "pair")
        refuses?.let { return no(409, it) }
        if (method == "POST") asked += "$path ${if (path == "/api/show") "${head["content-type"]} ${body.size}" else String(body)}"
        if (path == "/api/state") return say(200, JSONObject().put("name", "Living room").put("apps", JSONArray().put(JSONObject().put("id", "com.netflix.ninja").put("name", "Netflix"))))
        say(200, JSONObject())
    }

    fun close() = server.close()
}
