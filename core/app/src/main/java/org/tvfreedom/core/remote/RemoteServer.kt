package org.tvfreedom.core.remote

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.loadApps
import org.tvfreedom.core.voice.Assistant
import org.tvfreedom.core.voice.PhoneQuestions
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * The phone remote: a small web page the TV serves on the home network, and
 * the few requests that page makes.
 *
 * Who may use it: a phone that typed the six-digit code the TV shows on its
 * Phone remote page. The code only exists while that page is open, so pairing
 * needs someone in front of the TV. A paired phone gets a long random key in
 * a cookie; the TV keeps only its hash, and "Forget all phones" throws them
 * away. Wrong codes are counted per address and for everyone together: a few
 * wrong ones and the TV shows a new code, many and pairing stops for a while.
 *
 * The owner's assistant may drive the TV too, with a key of its own that a
 * paired phone asks for. It can do what a phone can, except hand out keys.
 *
 * It is plain HTTP: a TV has no certificate a phone would accept without
 * warnings. So it is for the home network and for a VPN into it, not for a
 * port opened to the internet.
 */
object RemoteServer {
    private const val TAG = "tvf-remote"
    const val PORT = 8770

    private const val PREFS = "tvf_remote"
    private const val COOKIE = "tvf"
    private const val MAX_BODY = 8 * 1024
    private const val MAX_TRIES = 6
    private val HOME_ENDINGS = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")
    private const val NEW_CODE_AFTER = 5 // wrong codes, from anyone, before the TV shows a new one
    private const val MAX_WRONG = 20 // wrong codes, from anyone, in ten minutes
    private const val WAIT = 10 * 60_000L

    /** The code to type on the phone, or null when the TV is not showing one. */
    var code by mutableStateOf<String?>(null)
        private set
    var paired by mutableIntStateOf(0)
        private set
    var running by mutableStateOf(false)
        private set

    private var socket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val random = SecureRandom()
    private val tries = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val pairing = Any()
    private var wrongForCode = 0
    private var wrongAll = 0
    private var wrongSince = 0L
    private var closedUntil = 0L
    private var apps: List<TvApp> = emptyList()
    private var appsAt = 0L
    private var appsSeen = 0
    private val pictures = ConcurrentHashMap<String, ByteArray>()

    private val KEYS = mapOf(
        "up" to 19, "down" to 20, "left" to 21, "right" to 22, "ok" to 23, "back" to 4, "home" to 3,
        "play" to 85, "next" to 87, "prev" to 88, "rewind" to 89, "forward" to 90,
        "volup" to 24, "voldown" to 25, "mute" to 164, "power" to 26, "enter" to 66, "delete" to 67, "menu" to 82,
    )

    /** Buttons that can be held: how many milliseconds apart the steps get at most speed, or 0 for one long press. */
    private val HOLDS = mapOf("up" to 80, "down" to 80, "left" to 80, "right" to 80, "volup" to 110, "voldown" to 110, "ok" to 0)

    @Volatile private var lastPress = 0L

    /** Whether the TV has a text box open, so the phone can offer its keyboard. Looked up only after something was pressed. */
    @Volatile private var typing = false
    @Volatile private var typingAt = 0L
    private val looking = java.util.concurrent.atomic.AtomicBoolean()
    private fun textBoxOpen(): Boolean {
        val now = System.currentTimeMillis()
        if (TvShell.state != TvShell.State.Ready) return false
        if ((now - lastPress < 6_000 || typing && now - typingAt > 8_000) && looking.compareAndSet(false, true)) {
            kotlin.concurrent.thread(isDaemon = true) {
                try {
                    typing = runBlocking { TvShell.run("dumpsys input_method | grep -c mInputShown=true") }.text.trim().toIntOrNull().let { it != null && it > 0 }
                    typingAt = System.currentTimeMillis()
                } finally { looking.set(false) }
            }
        }
        return typing
    }

    /** Whether the last thing a phone did in a text box was typing. The keyboard on the TV is then only in the way. */
    @Volatile private var typed = false

    /**
     * What a press means after the phone typed. The TV's own keyboard takes every arrow for itself, and OK would press
     * whichever letter it has lit. So an arrow first closes it and then moves on, and OK sends off what was typed.
     */
    private fun afterTyping(key: String): String {
        if (!typed || key in STILL) return key
        val keyboard = key in ARROWS + "ok" && keyboardShown(runBlocking { TvShell.run("dumpsys input_method | grep -E 'mInputShown=|mImeWindowVis='") }.text)
        if (keyboard && key == "ok") return "enter"
        typed = false
        if (keyboard) {
            RemoteInput.key(4)
            Thread.sleep(300) // until the app has the arrows again
        }
        return key
    }
    private val ARROWS = setOf("up", "down", "left", "right")
    private val STILL = setOf("delete", "enter", "volup", "voldown", "mute", "")

    /** Only when Android is sure: with no keyboard up, closing it would leave the page. */
    internal fun keyboardShown(dump: String) = "mInputShown=true" in dump && Regex("mImeWindowVis=(\\w+)").find(dump)?.groupValues?.get(1).let { it == null || it != "0" }

    /** True when a phone pressed a button a moment ago, so the press the TV just saw was likely the phone's. */
    fun pressedJustNow() = System.currentTimeMillis() - lastPress < 2_000

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun hashes(context: Context) = prefs(context).getStringSet("phones", emptySet()).orEmpty()
    private fun assistants(context: Context) = prefs(context).getStringSet("assistants", emptySet()).orEmpty()
    private fun newKey() = ByteArray(32).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    fun enabled(context: Context) = prefs(context).getBoolean("on", true)
    fun setEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    /** Shows a fresh code. Called while the TV's Phone remote page is open. */
    fun showCode() {
        synchronized(pairing) { wrongForCode = 0 }
        code = "%06d".format(random.nextInt(1_000_000))
    }

    /** What the TV shows as a square to scan: the page at [address] with the code in it, so nothing is typed on the phone. */
    fun scanLink(address: String): String = address.trimEnd('/') + (code?.let { "/#c=$it" } ?: "")

    fun hideCode() {
        code = null
    }

    fun forgetPhones(context: Context) {
        // The assistant's key goes with them: "forget" leaves nothing that can still press buttons.
        prefs(context).edit().remove("phones").remove("assistants").remove("send").apply()
        paired = 0
        Mirror.dropAll()
    }

    fun start(context: Context) {
        if (socket != null) return
        val ctx = context.applicationContext
        paired = hashes(ctx).size
        Assistant.load(ctx)
        RemoteMedia.follow(ctx)
        val s = runCatching { ServerSocket(PORT) }.getOrElse {
            Log.w(TAG, "port $PORT is taken: ${it.message}")
            return
        }
        socket = s
        running = true
        thread(isDaemon = true, name = "tvf-remote") {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { serve(ctx, client) } }
            }
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        running = false
    }

    private const val MAX_FILE = 700L * 1024 * 1024
    private const val MAX_SOUND = 44 + 30 * 16_000 * 2 // thirty seconds of speech
    private const val MAX_QUESTION = 500

    private class Request(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String, val saved: Boolean = false, val sound: ByteArray? = null)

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

    private fun read(context: Context, input: InputStream): Request? {
        val first = readLine(input)?.split(' ') ?: return null
        if (first.size < 2) return null
        val headers = HashMap<String, String>()
        var n = 0
        while (n++ < 60) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val path = first[1].substringBefore('?')
        // A photo or video from a paired phone goes straight to a file, never through memory.
        if (first[0] == "POST" && path == "/api/show") {
            val size = headers["content-length"]?.toLongOrNull() ?: return null
            if (size <= 0 || size > MAX_FILE || !homeName(headers["host"]) || !known(context, headers) || headers["x-tvf"] != "1") return null
            val file = ViewerActivity.file(context)
            var left = size
            file.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) return null
                    out.write(buf, 0, n)
                    left -= n
                }
            }
            return Request(first[0], path, "", headers, "", saved = true)
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        // A spoken question may be longer than anything else that is sent, but only from a paired phone.
        val sound = first[0] == "POST" && path == "/api/ask" && headers["content-type"].orEmpty().startsWith("audio/wav")
        if (sound && (!homeName(headers["host"]) || who(context, headers) != Who.Phone || headers["x-tvf"] != "1")) return null
        if (length > (if (sound) MAX_SOUND else MAX_BODY) || length < 0) return null
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val r = input.read(body, got, length - got)
            if (r < 0) return null
            got += r
        }
        if (sound) return Request(first[0], path, "", headers, "", sound = body)
        return Request(first[0], first[1].substringBefore('?'), first[1].substringAfter('?', ""), headers, String(body))
    }

    /** [live] is for an answer without an end: it is given the connection and keeps writing until the phone leaves. */
    private class Reply(val status: Int, val type: String, val body: ByteArray, val cookie: String? = null, val cache: Boolean = false, val live: ((Socket) -> Unit)? = null)

    private fun json(status: Int, o: JSONObject, cookie: String? = null) = Reply(status, "application/json", o.toString().toByteArray(), cookie)
    private fun ok() = json(200, JSONObject().put("ok", true))
    private fun fail(status: Int, why: String) = json(status, JSONObject().put("error", why))

    private fun serve(context: Context, client: Socket) = client.use { c ->
        c.soTimeout = 60_000
        c.tcpNoDelay = true
        val input = BufferedInputStream(c.getInputStream())
        val output = c.getOutputStream()
        while (true) {
            val request = read(context, input) ?: break
            if (request.path == "/api/glide" && mayGlide(context, request)) return@use PadLine.serve(c, input, request.headers.getValue("sec-websocket-key"))
            val reply = runCatching { answer(context, request, c.inetAddress.hostAddress.orEmpty()) }
                .getOrElse {
                    Log.w(TAG, "request failed: ${it.message}")
                    fail(500, "Something went wrong on the TV")
                }
            val head = buildString {
                append("HTTP/1.1 ${reply.status} ${if (reply.status == 200) "OK" else "Error"}\r\n")
                append("Content-Type: ${reply.type}\r\n")
                // No length means "until the connection closes", which also makes proxies pass each piece on at once.
                if (reply.live == null) append("Content-Length: ${reply.body.size}\r\n")
                append(if (reply.cache) "Cache-Control: private, max-age=86400\r\n" else if (reply.live != null) "Cache-Control: no-store, no-transform\r\nX-Accel-Buffering: no\r\n" else "Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n")
                reply.cookie?.let { append("Set-Cookie: $COOKIE=$it; Max-Age=31536000; Path=/; HttpOnly; SameSite=Strict\r\n") }
                append(if (reply.live == null) "Connection: keep-alive\r\n\r\n" else "Connection: close\r\n\r\n")
            }
            output.write(head.toByteArray())
            if (reply.live != null) return@use reply.live.invoke(c)
            output.write(reply.body)
            output.flush()
        }
    }

    /** The touch pad's open line. A browser cannot add our header to one, but it says truthfully which page opened it. */
    private fun mayGlide(context: Context, r: Request): Boolean =
        r.method == "GET" && r.headers["upgrade"].equals("websocket", ignoreCase = true) && r.headers["sec-websocket-key"] != null &&
            homeName(r.headers["host"]) && r.headers["host"] != null && r.headers["origin"].orEmpty().substringAfter("://") == r.headers["host"] &&
            who(context, r.headers) == Who.Phone && RemoteInput.ready && RemoteInput.hasPointer

    private enum class Who { Phone, Assistant }

    /** A paired phone shows its key in a cookie; a shortcut on the phone, or the assistant, sends its key in a header. */
    private fun presented(headers: Map<String, String>): String? =
        (headers["x-tvf-key"] ?: headers["cookie"].orEmpty().split(';').map { it.trim() }
            .firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('='))?.takeIf { it.length >= 32 }

    /** Who is asking, or null for a stranger. Only hashes are kept, so a copy of the TV's storage opens nothing. */
    private fun who(context: Context, headers: Map<String, String>): Who? {
        val hash = sha(presented(headers) ?: return null)
        return when (hash) {
            in hashes(context) -> Who.Phone
            in assistants(context) -> Who.Assistant
            else -> null
        }
    }

    private fun known(context: Context, headers: Map<String, String>) = who(context, headers) != null

    /**
     * A page on the internet can point its own name at the TV's address and
     * then talk to the TV as if it were that site. Names like that are turned
     * away: the remote is opened by address, or by a name of the home network.
     */
    internal fun homeName(host: String?): Boolean {
        val name = host.orEmpty().trim().lowercase().let {
            if (it.startsWith("[")) it.substringBefore(']').drop(1) else it.substringBefore(':')
        }
        if (name.isEmpty()) return true // HTTP/1.0 and bare tools send none; a browser always does
        if (name == "localhost" || ':' in name) return true
        if (name.all { it.isDigit() || it == '.' }) return true
        return '.' !in name || HOME_ENDINGS.any { name.endsWith(it) }
    }

    private fun answer(context: Context, r: Request, from: String): Reply {
        if (!homeName(r.headers["host"])) return fail(403, "Open the remote by the address the TV shows")
        if (r.method == "GET" && (r.path == "/" || r.path == "/index.html")) {
            return Reply(200, "text/html; charset=utf-8", context.assets.open("remote/index.html").use { it.readBytes() })
        }
        if (r.method == "GET" && r.path == "/screen.js") {
            return Reply(200, "text/javascript; charset=utf-8", context.assets.open("remote/screen.js").use { it.readBytes() })
        }
        // The iPhone shortcut that puts Send to TV in every Share menu. The same file for everyone: it asks for the TV's address.
        if (r.method == "GET" && r.path == "/Send%20to%20TV.shortcut") {
            return Reply(200, "application/octet-stream", context.assets.open("remote/send-to-tv.shortcut").use { it.readBytes() })
        }
        if (r.method == "GET" && r.path == "/icon.png") return Reply(200, "image/png", icon, cache = true)
        if (!r.path.startsWith("/api/")) return fail(404, "Nothing here")
        // A page on another site cannot set this header, so it cannot press buttons through a paired phone.
        if (r.method == "POST" && r.headers["x-tvf"] != "1") return fail(403, "Not from the remote page")

        if (r.method == "POST" && r.path == "/api/pair") {
            val now = System.currentTimeMillis()
            val given = JSONObject(r.body.ifEmpty { "{}" }).optString("code")
            // One at a time, so many phones guessing at once are counted as one crowd.
            synchronized(pairing) {
                if (now < closedUntil) return fail(429, "Too many wrong codes. Wait ten minutes")
                val (count, since) = tries[from] ?: (0 to now)
                if (now - since > WAIT) tries.remove(from) else if (count >= MAX_TRIES) return fail(429, "Too many wrong codes. Wait ten minutes")
                val shown = code ?: return fail(409, "Open Settings, Tools, Phone remote on the TV to see the code")
                if (!MessageDigest.isEqual(given.toByteArray(), shown.toByteArray())) {
                    tries[from] = ((tries[from]?.first ?: 0) + 1) to (tries[from]?.second ?: now)
                    if (now - wrongSince > WAIT) { wrongAll = 0; wrongSince = now }
                    wrongAll++
                    wrongForCode++
                    if (wrongAll >= MAX_WRONG) {
                        // Guessing from many addresses: nobody pairs for a while, and the code they were after is gone.
                        closedUntil = now + WAIT
                        wrongAll = 0
                        showCode()
                        Log.w(TAG, "pairing is closed for ten minutes after $MAX_WRONG wrong codes")
                        return fail(429, "Too many wrong codes. Wait ten minutes")
                    }
                    if (wrongForCode >= NEW_CODE_AFTER) {
                        showCode()
                        return fail(401, "That is not the code. The TV is showing a new one")
                    }
                    return fail(401, "That is not the code on the TV")
                }
                tries.remove(from)
                val key = newKey()
                val all = hashes(context) + sha(key)
                prefs(context).edit().putStringSet("phones", all).apply()
                paired = all.size
                showCode()
                Log.i(TAG, "a phone was paired from $from")
                return json(200, JSONObject().put("ok", true), cookie = key)
            }
        }
        if (r.method == "GET" && r.path == "/api/send") return shared(context, r.query)
        val who = who(context, r.headers) ?: return fail(401, "pair")
        // Keys, the assistant's own settings and questions to it are for a phone the owner paired by hand.
        if (who != Who.Phone && (r.path == "/api/token" || r.path.startsWith("/api/assistant") || r.path.startsWith("/api/ask"))) return fail(403, "Only a paired phone can do that")

        return when {
            r.method == "GET" && r.path == "/api/state" -> {
                val list = JSONArray()
                val favorites = favorites(context)
                appList(context).forEach {
                    list.put(JSONObject().put("id", it.packageName).put("name", it.label).put("favorite", it.packageName in favorites).put("mine", removable(context, it.packageName)))
                }
                // Proof that a link was made on this phone's own remote page: other sites cannot read it, so they cannot forge one.
                val shortcut = sha("shortcut:" + presented(r.headers)).take(24)
                json(200, JSONObject().put("name", tvName(context)).put("ready", RemoteInput.ready).put("apps", list).put("sleep", SleepTimer.left()).put("shortcut", shortcut).apply { if (who == Who.Phone) put("send", sendKey(context)) })
            }
            r.method == "GET" && r.path == "/api/picture" -> {
                val id = r.query.split('&').firstOrNull { it.startsWith("id=") }?.substringAfter('=').orEmpty()
                val bytes = picture(context, id) ?: return fail(404, "No picture")
                Reply(200, "image/png", bytes, cache = true)
            }
            r.method == "POST" && r.path == "/api/key" -> {
                val arrived = SystemClock.elapsedRealtime()
                val o = JSONObject(r.body)
                lastPress = System.currentTimeMillis()
                if (o.has("lane")) presses(context, r, o, arrived) else press(context, afterTyping(o.optString("key")))
            }
            // The phone's touch pad: how far the finger went since the last time, and what the button does after it.
            r.method == "POST" && r.path == "/api/pointer" -> {
                val o = JSONObject(r.body)
                lastPress = System.currentTimeMillis()
                if (!RemoteInput.ready) return notReady(context)
                if (!RemoteInput.hasPointer) return fail(409, "This TV does not allow a pointer")
                if (RemoteInput.pointer(o.optInt("x"), o.optInt("y"), o.optInt("w"), o.optString("b"))) ok() else notReady(context)
            }
            // A touch on the live picture: the same spot on the TV, from 0 to 1 across and down.
            r.method == "POST" && r.path == "/api/touch" -> {
                val o = JSONObject(r.body)
                val x = o.optDouble("x", -1.0)
                val y = o.optDouble("y", -1.0)
                if (x !in 0.0..1.0 || y !in 0.0..1.0) return fail(400, "Outside the screen")
                lastPress = System.currentTimeMillis()
                typed = false
                if (!RemoteInput.ready) return notReady(context)
                val size = android.graphics.Point()
                @Suppress("DEPRECATION")
                context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0).getRealSize(size)
                if (RemoteInput.touch((x * (size.x - 1)).toInt(), (y * (size.y - 1)).toInt())) ok() else notReady(context)
            }
            // The TV's screen as one small picture. The phone asks again as soon as it has drawn the last one.
            r.method == "GET" && r.path == "/api/screen" -> {
                val width = r.query.split('&').firstOrNull { it.startsWith("w=") }?.substringAfter('=')?.toIntOrNull()?.coerceIn(160, 1280) ?: 640
                if (!RemoteInput.ready) return notReady(context)
                val bytes = Mirror.frame(context, width) ?: return fail(503, "The TV could not show its screen")
                Reply(200, "image/jpeg", bytes)
            }
            // The same, live: one answer that goes on for as long as the phone looks. See ScreenPacket for what is in it.
            r.method == "GET" && r.path == "/api/screen/live" -> {
                // Another site cannot set this header, so it cannot make the TV film for nobody.
                if (r.headers["x-tvf"] != "1") return fail(403, "Not from the remote page")
                val asked = r.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                val id = asked["id"].orEmpty()
                if (!VIEWER.matches(id)) return fail(400, "No name for this viewer")
                val width = asked["w"]?.toIntOrNull() ?: 640
                if (!RemoteInput.ready) return notReady(context)
                if (!Mirror.prepare(context)) return fail(503, "The TV could not show its screen")
                Reply(200, "application/octet-stream", ByteArray(0), live = { c ->
                    // A small buffer here, so that a slow link is noticed and not hidden.
                    c.sendBufferSize = 128 * 1024
                    Mirror.watch(context, id, width, asked["as"] != "jpeg", c.getOutputStream()) { runCatching { c.close() } }
                })
            }
            r.method == "POST" && r.path == "/api/screen/ack" -> {
                val o = JSONObject(r.body)
                if (o.optBoolean("bye")) {
                    Mirror.leave(o.optString("id"))
                    return ok()
                }
                val width = if (o.has("w")) o.optInt("w", 640) else null
                if (Mirror.heard(o.optString("id"), o.optInt("seq"), width, o.optBoolean("whole"))) ok() else fail(410, "This picture has ended")
            }
            r.method == "GET" && r.path == "/api/now" -> {
                RemoteMedia.follow(context)
                RemoteMedia.debug = r.query == "meta"
                json(200, RemoteMedia.now(context, r.query == "watch").put("sleep", SleepTimer.left()).put("browser", HomeKeyService.front in org.tvfreedom.core.services.Browsers.packages)
                    .put("front", HomeKeyService.front.orEmpty()).put("typing", textBoxOpen()))
            }
            r.method == "GET" && r.path == "/api/art" -> {
                val bytes = RemoteMedia.picture(context) ?: return fail(404, "No picture")
                Reply(200, "image/jpeg", bytes)
            }
            r.method == "POST" && r.path == "/api/seek" -> {
                if (RemoteMedia.seek(context, JSONObject(r.body).optLong("position"))) ok() else fail(409, "Nothing is playing")
            }
            r.method == "POST" && r.path == "/api/sleep" -> {
                val minutes = JSONObject(r.body).optInt("minutes").coerceIn(0, 600)
                if (minutes > 0 && !RemoteInput.ready) return notReady(context)
                SleepTimer.set(minutes)
                json(200, JSONObject().put("sleep", SleepTimer.left()))
            }
            // A key for a shortcut on the phone, such as "share to TV". It counts as one more paired phone.
            r.method == "POST" && r.path == "/api/token" -> {
                val key = newKey()
                val all = hashes(context) + sha(key)
                prefs(context).edit().putStringSet("phones", all).apply()
                paired = all.size
                json(200, JSONObject().put("key", key))
            }
            // The owner's assistant: where the TV sends what it heard, and the key the assistant uses to drive the TV.
            r.method == "GET" && r.path == "/api/assistant" -> {
                json(200, JSONObject().put("url", Assistant.address(context)).put("name", Assistant.name).put("ready", Assistant.ready).put("key", assistants(context).isNotEmpty()))
            }
            r.method == "POST" && r.path == "/api/assistant" -> {
                val o = JSONObject(r.body.ifEmpty { "{}" })
                val url = o.optString("url").trim()
                val token = o.optString("token").trim()
                if (url.isEmpty()) {
                    // Disconnected: nothing more is sent to it, and its key stops working.
                    Assistant.clear(context)
                    prefs(context).edit().remove("assistants").apply()
                    return ok()
                }
                if (!ASSISTANT_URL.matches(url)) return fail(400, "That is not an address. It starts with http:// or https://")
                if (token.isEmpty() && !Assistant.ready) return fail(400, "Type the key your assistant expects")
                if (token.isNotEmpty() && !ASSISTANT_TOKEN.matches(token)) return fail(400, "The key needs 16 or more letters and numbers, with no spaces")
                Assistant.set(context, url, token)
                if (o.has("name")) Assistant.rename(context, o.optString("name"))
                ok()
            }
            // A question for the owner's assistant. The answer can take minutes, so it is not waited for here: the phone asks for it.
            r.method == "POST" && r.path == "/api/ask" -> {
                val phone = sha(presented(r.headers).orEmpty())
                val o = if (r.sound == null) JSONObject(r.body.ifEmpty { "{}" }) else JSONObject()
                if (o.optBoolean("stop")) {
                    PhoneQuestions.stop(phone)
                    return ok()
                }
                if (!Assistant.ready) return fail(409, "No assistant is connected")
                val text = o.optString("text").trim().take(MAX_QUESTION)
                val id = when {
                    r.sound != null -> {
                        if (r.sound.size <= 44 || !String(r.sound, 0, 4, Charsets.US_ASCII).equals("RIFF")) return fail(400, "That recording cannot be read")
                        PhoneQuestions.ask(phone) { Assistant.ask(r.sound, r.headers["x-voice"] == "1", it) }
                    }
                    text.isEmpty() -> return fail(400, "Nothing was asked")
                    else -> PhoneQuestions.ask(phone) { Assistant.ask(text, o.optBoolean("voice"), it) }
                } ?: return fail(409, "Still working on the last question")
                json(200, JSONObject().put("id", id))
            }
            r.method == "GET" && r.path == "/api/ask" -> json(200, PhoneQuestions.state(sha(presented(r.headers).orEmpty())))
            r.method == "GET" && r.path == "/api/ask/audio" ->
                PhoneQuestions.audio(sha(presented(r.headers).orEmpty()))?.let { Reply(200, "audio/wav", it) } ?: fail(404, "No recording")
            // A new key for the assistant. The one before it stops working, and it is shown this once.
            r.method == "POST" && r.path == "/api/assistant/key" -> {
                val key = newKey()
                prefs(context).edit().putStringSet("assistants", setOf(sha(key))).apply()
                json(200, JSONObject().put("key", key))
            }
            r.method == "POST" && r.path == "/api/show" -> {
                if (!r.saved) return fail(400, "Nothing was sent")
                val kind = r.headers["content-type"].orEmpty()
                if (!kind.startsWith("image/") && !kind.startsWith("video/")) return fail(400, "Only photos and videos can be shown")
                java.io.File(ViewerActivity.file(context).parentFile, "kind").writeText(kind)
                RemoteInput.key(224)
                if (runBlocking { RemoteInput.shell(context, "am start -n ${context.packageName}/.remote.ViewerActivity") }) ok() else notReady(context)
            }
            // Get apps from the phone: the catalog's own downloads, installed without covering the screen.
            r.method == "GET" && r.path == "/api/store" -> {
                val list = JSONArray()
                org.tvfreedom.core.store.Catalog.apps
                    .filter { it.listed }
                    .forEach { a ->
                        val o = JSONObject().put("id", a.pkg).put("name", a.name).put("blurb", a.blurb).put("shelf", a.group).put("mb", a.mb)
                            .put("store", a.source is org.tvfreedom.core.store.Source.Store)
                            .put("installed", runCatching { context.packageManager.getPackageInfo(a.pkg, 0) }.isSuccess)
                        when (val s = org.tvfreedom.core.store.Installer.states[a.pkg]) {
                            is org.tvfreedom.core.store.InstallState.Downloading -> o.put("state", "Downloading").put("progress", s.fraction?.let { (it * 100).toInt() } ?: -1)
                            is org.tvfreedom.core.store.InstallState.Checking -> o.put("state", "Checking")
                            is org.tvfreedom.core.store.InstallState.Installing -> o.put("state", "Installing")
                            is org.tvfreedom.core.store.InstallState.Failed -> o.put("error", s.reason)
                            null -> {}
                        }
                        list.put(o)
                    }
                json(200, JSONObject().put("apps", list).put("shelves", JSONArray(org.tvfreedom.core.store.Shelf.all)))
            }
            // The icon of an app that is not on the TV yet. They ship with this app, so nothing is fetched.
            r.method == "GET" && r.path == "/api/icon" -> {
                val id = r.query.split('&').firstOrNull { it.startsWith("id=") }?.substringAfter('=').orEmpty()
                val app = org.tvfreedom.core.store.Catalog.apps.firstOrNull { it.pkg == id } ?: return fail(404, "No picture")
                val bytes = runCatching { context.assets.open("icons/${app.pkg}.webp").use { it.readBytes() } }.getOrNull() ?: return fail(404, "No picture")
                Reply(200, "image/webp", bytes, cache = true)
            }
            // Only what the owner could remove from Settings too: never a part of the TV, never this app.
            r.method == "POST" && r.path == "/api/remove" -> {
                val id = JSONObject(r.body).optString("id")
                val app = appList(context).firstOrNull { it.packageName == id } ?: return fail(404, "That app is not on this TV")
                if (!removable(context, app.packageName)) return fail(400, "${app.label} is part of the TV")
                if (!RemoteInput.ready) return notReady(context)
                val gone = runBlocking { RemoteInput.shell(context, "pm uninstall ${app.packageName}") }
                appsAt = 0
                if (gone) ok() else fail(500, "The TV did not remove it")
            }
            r.method == "POST" && r.path == "/api/install" -> {
                val id = JSONObject(r.body).optString("id")
                val app = org.tvfreedom.core.store.Catalog.apps.firstOrNull { it.pkg == id && it.listed } ?: return fail(404, "That app is not in the list")
                if (!RemoteInput.ready) return notReady(context)
                if (app.source is org.tvfreedom.core.store.Source.Store) {
                    // Only a store may hand these out, so its page opens on the TV.
                    val page = "am start -a android.intent.action.VIEW -d market://details?id=${app.pkg}"
                    return if (runBlocking { RemoteInput.shell(context, page) }) ok() else fail(500, "This TV has no app store. Get Aurora Store first.")
                }
                appsAt = 0
                org.tvfreedom.core.store.Installer.installQuietly(context, app)
                ok()
            }
            r.method == "POST" && r.path == "/api/text" -> {
                val text = JSONObject(r.body).optString("text").take(500)
                if (RemoteInput.text(text)) ok().also { typed = true } else notReady(context)
            }
            r.method == "POST" && r.path == "/api/launch" -> {
                val id = JSONObject(r.body).optString("id")
                val app = appList(context).firstOrNull { it.packageName == id } ?: return fail(404, "That app is not on the TV")
                val component = app.launchIntent.component?.flattenToShortString() ?: return fail(404, "That app cannot be opened")
                if (!SAFE.matches(component)) return fail(400, "That app cannot be opened")
                RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
                if (runBlocking { RemoteInput.shell(context, "am start -n '$component'") }) ok() else notReady(context)
            }
            r.method == "POST" && r.path == "/api/open" -> open(context, JSONObject(r.body).optString("url").trim())
            else -> fail(404, "Nothing here")
        }
    }

    private fun open(context: Context, url: String): Reply {
        if (!URL.matches(url)) return fail(400, "Only web links can be sent")
        // YouTube links go to an ad-free player when one is installed.
        val youtube = Regex("""^https?://((www|m|music)\.)?(youtube\.com|youtu\.be)/""").containsMatchIn(url)
        val player = if (youtube) YOUTUBE.firstOrNull { p -> appList(context).any { it.packageName == p } } else null
        val command = "am start -a android.intent.action.VIEW -d '$url'" + (player?.let { " -p $it" } ?: "")
        RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
        return if (runBlocking { RemoteInput.shell(context, command) }) ok() else notReady(context)
    }

    /**
     * A link from an iPhone's Share menu: `/api/send?k=<key>&u=<what was shared>`. The shortcut that asks for this
     * only knows this key, and all the key can do is open a web link. The answer is a sentence, shown as a notification.
     */
    private fun shared(context: Context, query: String): Reply {
        fun say(status: Int, text: String) = Reply(status, "text/plain; charset=utf-8", text.toByteArray())
        val key = Regex("^k=([0-9a-f]{32})&u=").find(query)?.groupValues?.get(1).orEmpty()
        if (!MessageDigest.isEqual(key.toByteArray(), sendKey(context).toByteArray())) return say(401, "The TV does not know this phone any more. Add Send to TV again from its remote")
        val url = sharedLink(query.substringAfter("&u=")) ?: return say(400, "There is no web link in that")
        return if (open(context, url).status == 200) say(200, "It is on the TV") else say(503, "The TV is not ready yet. Try again")
    }

    /** The first web link in what an app shared, which is often a title and a link, and encoded or not. */
    internal fun sharedLink(text: String): String? {
        val plain = if (Regex("^https?://").containsMatchIn(text)) text else runCatching { java.net.URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        return Regex("""https?://[^\s"'<>]+""").find(plain)?.value?.replace("|", "%7C")?.takeIf { URL.matches(it) }
    }

    private fun sendKey(context: Context): String = synchronized(this) {
        prefs(context).getString("send", null) ?: newKey().take(32).also { prefs(context).edit().putString("send", it).apply() }
    }

    /** Presses one button and lets go. */
    private fun press(context: Context, name: String): Reply {
        // Home opens this home screen whatever the TV does with its own Home button.
        if (name == "home") {
            return if (runBlocking { RemoteInput.shell(context, "am start -a android.intent.action.MAIN -c android.intent.category.HOME -n ${context.packageName}/.home.HomeActivity") }) ok() else notReady(context)
        }
        // The screensaver: Android 13 and later have a command for it, older ones a small system screen.
        if (name == "screensaver") {
            return if (runBlocking { RemoteInput.shell(context, "cmd dreams start-dreaming 2>/dev/null || am start -n com.android.systemui/.Somnambulator") }) ok() else notReady(context)
        }
        val code = KEYS[name] ?: return fail(400, "No such button")
        return if (RemoteInput.key(code)) ok() else notReady(context)
    }

    private val lanes = object : LinkedHashMap<String, KeyLane>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KeyLane>) = size > 32
    }

    /** What the remote page sends: a few numbered presses, and whether a finger is still on a button. See [KeyLane]. */
    private fun presses(context: Context, r: Request, o: JSONObject, arrived: Long): Reply {
        val id = sha(presented(r.headers).orEmpty()) + o.optString("lane").take(40)
        val lane = synchronized(lanes) { lanes.getOrPut(id) { KeyLane() } }
        val offset = lane.offset(arrived, o.optLong("t"))
        val list = o.optJSONArray("ev") ?: JSONArray()
        val sent = (0 until list.length()).map { list.getJSONObject(it) }.map {
            KeyLane.Press(it.optLong("n"), it.optLong("t"), it.optString("k"), it.optString("a"), it.optLong("ms"), it.optString("text"), it.optBoolean("keep"))
        }
        return synchronized(lane) {
            val replies = lane.take(arrived, offset, sent).map { p ->
                lane.holding = 0
                val key = if (p.act == "up") "" else afterTyping(p.key)
                when {
                    p.act == "up" -> if (RemoteInput.release(lane, p.ms)) ok() else notReady(context)
                    p.act == "hold" && key in HOLDS -> {
                        lane.holding = p.n
                        if (RemoteInput.hold(lane, KEYS.getValue(key), HOLDS.getValue(key))) ok() else notReady(context)
                    }
                    p.key.isEmpty() -> if (RemoteInput.text(p.text.take(500))) ok().also { typed = true } else notReady(context)
                    else -> press(context, key)
                }
            }
            val hold = o.optLong("hold")
            if (hold != 0L && hold == lane.holding) RemoteInput.stillHeld(lane)
            replies.firstOrNull { it.status != 200 } ?: ok()
        }
    }

    private fun notReady(context: Context): Reply {
        RemoteInput.wake(context)
        return fail(503, "The TV is getting ready. If it asks to allow debugging, choose Allow, then try again")
    }

    private fun tvName(context: Context) =
        Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // Home's own lists, read fresh each time so a change on the TV shows on the phone at once.
    private fun home(context: Context) = context.getSharedPreferences("tvf", Context.MODE_PRIVATE)
    private fun favorites(context: Context) = home(context).getString("favorites", "").orEmpty().split('\n').filter { it.isNotBlank() }
    private fun hidden(context: Context) = home(context).getStringSet("hidden", emptySet()).orEmpty()

    /** What Home shows, in Home's order: favorites as picked, then the rest by name. Hidden apps are left out. */
    private fun appList(context: Context): List<TvApp> {
        val all = installed(context)
        val hidden = hidden(context)
        val shown = all.filterNot { it.packageName in hidden }
        val first = favorites(context).mapNotNull { pkg -> shown.firstOrNull { it.packageName == pkg } }
        return first + shown.filterNot { it in first }
    }

    private fun removable(context: Context, pkg: String): Boolean = pkg != context.packageName && runCatching {
        context.packageManager.getApplicationInfo(pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0
    }.getOrDefault(false)

    @Synchronized
    private fun installed(context: Context): List<TvApp> {
        // Something was installed, removed or updated since the last look, whoever did it.
        val changed = runCatching { context.packageManager.getChangedPackages(appsSeen) }.getOrNull()
        if (changed != null) appsSeen = changed.sequenceNumber
        if (changed != null || System.currentTimeMillis() - appsAt > 60_000 || apps.isEmpty()) {
            apps = runCatching { loadApps(context) }.getOrDefault(apps).filter { it.input == null }.sortedBy { it.label.lowercase() }
            appsAt = System.currentTimeMillis()
            pictures.clear()
        }
        return apps
    }

    /** The picture a phone shows when the remote is added to its home screen. */
    private val icon: ByteArray by lazy {
        val size = 360
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(0f, 0f, size.toFloat(), size.toFloat(),
            intArrayOf(0xFF1FA2B8.toInt(), 0xFF2B5FB8.toInt(), 0xFF5B3FC4.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        paint.color = 0x38FFFFFF
        canvas.drawCircle(180f, 180f, 104f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(180f, 180f, 44f, paint)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }

    private fun picture(context: Context, id: String): ByteArray? {
        pictures[id]?.let { return it }
        val app = appList(context).firstOrNull { it.packageName == id } ?: return null
        val image = (app.banner ?: app.icon)?.asAndroidBitmap() ?: app.brand?.let { tile(app.label, it) } ?: return null
        val small = if (image.width > 320) Bitmap.createScaledBitmap(image, 320, image.height * 320 / image.width, true) else image
        val out = ByteArrayOutputStream()
        small.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray().also { pictures[id] = it }
    }

    /** A stand-in app's tile, drawn as Home draws it: the service's mark and name on its colour. */
    private fun tile(name: String, brand: org.tvfreedom.core.home.Brand): Bitmap {
        val w = 320; val h = 180
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(brand.background.toArgb())
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        paint.textSize = 40f
        paint.letterSpacing = -0.03f
        val mark = 64f; val gap = 14f
        val text = paint.measureText(name)
        val left = (w - (mark + gap + text)) / 2
        val path = androidx.core.graphics.PathParser.createPathFromPathData(brand.path)
        canvas.save()
        canvas.translate(left, (h - mark) / 2)
        canvas.scale(mark / 24f, mark / 24f)
        paint.color = brand.markColor.toArgb()
        canvas.drawPath(path, paint)
        canvas.restore()
        paint.color = brand.textColor.toArgb()
        canvas.drawText(name, left + mark + gap, h / 2f - (paint.descent() + paint.ascent()) / 2, paint)
        return bitmap
    }

    private val VIEWER = Regex("""^[0-9a-f]{16,64}$""")
    private val SAFE = Regex("""^[A-Za-z0-9_.$/]+$""")
    private val URL = Regex("""^https?://[A-Za-z0-9\-._~:/?#\[\]@!$&()*+,;=%]{3,1500}$""")
    private val ASSISTANT_URL = Regex("""^https?://[A-Za-z0-9\-._~:/\[\]@%]{3,300}$""")
    private val ASSISTANT_TOKEN = Regex("""^[\x21-\x7e]{16,512}$""")
    private val YOUTUBE = listOf("io.gh.reisxd.tizentube.cobalt", "org.smarttube.stable", "com.google.android.youtube.tv")
}
