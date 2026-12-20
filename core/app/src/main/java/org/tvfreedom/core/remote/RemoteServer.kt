package org.tvfreedom.core.remote

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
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
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.loadApps
import org.tvfreedom.core.voice.Assistant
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
    private val pictures = ConcurrentHashMap<String, ByteArray>()

    private val KEYS = mapOf(
        "up" to 19, "down" to 20, "left" to 21, "right" to 22, "ok" to 23, "back" to 4, "home" to 3,
        "play" to 85, "next" to 87, "prev" to 88, "rewind" to 89, "forward" to 90,
        "volup" to 24, "voldown" to 25, "mute" to 164, "power" to 26, "enter" to 66, "delete" to 67, "menu" to 82,
    )

    @Volatile private var lastPress = 0L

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

    fun hideCode() {
        code = null
    }

    fun forgetPhones(context: Context) {
        // The assistant's key goes with them: "forget" leaves nothing that can still press buttons.
        prefs(context).edit().remove("phones").remove("assistants").apply()
        paired = 0
    }

    fun start(context: Context) {
        if (socket != null) return
        val ctx = context.applicationContext
        paired = hashes(ctx).size
        Assistant.load(ctx)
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

    private class Request(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String, val saved: Boolean = false)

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
        if (length > MAX_BODY) return null
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            val r = input.read(body, got, length - got)
            if (r < 0) return null
            got += r
        }
        return Request(first[0], first[1].substringBefore('?'), first[1].substringAfter('?', ""), headers, String(body))
    }

    private class Reply(val status: Int, val type: String, val body: ByteArray, val cookie: String? = null, val cache: Boolean = false)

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
            val reply = runCatching { answer(context, request, c.inetAddress.hostAddress.orEmpty()) }
                .getOrElse {
                    Log.w(TAG, "request failed: ${it.message}")
                    fail(500, "Something went wrong on the TV")
                }
            val head = buildString {
                append("HTTP/1.1 ${reply.status} ${if (reply.status == 200) "OK" else "Error"}\r\n")
                append("Content-Type: ${reply.type}\r\n")
                append("Content-Length: ${reply.body.size}\r\n")
                append(if (reply.cache) "Cache-Control: private, max-age=86400\r\n" else "Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n")
                reply.cookie?.let { append("Set-Cookie: $COOKIE=$it; Max-Age=31536000; Path=/; HttpOnly; SameSite=Strict\r\n") }
                append("Connection: keep-alive\r\n\r\n")
            }
            output.write(head.toByteArray())
            output.write(reply.body)
            output.flush()
        }
    }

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
        val who = who(context, r.headers) ?: return fail(401, "pair")
        // Keys and the assistant's own settings are for a phone the owner paired by hand.
        if (who != Who.Phone && (r.path == "/api/token" || r.path.startsWith("/api/assistant"))) return fail(403, "Only a paired phone can do that")

        return when {
            r.method == "GET" && r.path == "/api/state" -> {
                val list = JSONArray()
                val favorites = favorites(context)
                appList(context).forEach {
                    list.put(JSONObject().put("id", it.packageName).put("name", it.label).put("favorite", it.packageName in favorites))
                }
                // Proof that a link was made on this phone's own remote page: other sites cannot read it, so they cannot forge one.
                val shortcut = sha("shortcut:" + presented(r.headers)).take(24)
                json(200, JSONObject().put("name", tvName(context)).put("ready", RemoteInput.ready).put("apps", list).put("sleep", SleepTimer.left()).put("shortcut", shortcut))
            }
            r.method == "GET" && r.path == "/api/picture" -> {
                val id = r.query.split('&').firstOrNull { it.startsWith("id=") }?.substringAfter('=').orEmpty()
                val bytes = picture(context, id) ?: return fail(404, "No picture")
                Reply(200, "image/png", bytes, cache = true)
            }
            r.method == "POST" && r.path == "/api/key" -> {
                val name = JSONObject(r.body).optString("key")
                lastPress = System.currentTimeMillis()
                // Home opens this home screen whatever the TV does with its own Home button.
                if (name == "home") {
                    return if (runBlocking { RemoteInput.shell(context, "am start -a android.intent.action.MAIN -c android.intent.category.HOME -n ${context.packageName}/.home.HomeActivity") }) ok() else notReady(context)
                }
                // The screensaver: Android 13 and later have a command for it, older ones a small system screen.
                if (name == "screensaver") {
                    return if (runBlocking { RemoteInput.shell(context, "cmd dreams start-dreaming 2>/dev/null || am start -n com.android.systemui/.Somnambulator") }) ok() else notReady(context)
                }
                val code = KEYS[name] ?: return fail(400, "No such button")
                if (RemoteInput.key(code)) ok() else notReady(context)
            }
            // The TV's screen as one small picture. The phone asks again as soon as it has drawn the last one.
            r.method == "GET" && r.path == "/api/screen" -> {
                val width = r.query.split('&').firstOrNull { it.startsWith("w=") }?.substringAfter('=')?.toIntOrNull()?.coerceIn(160, 1280) ?: 640
                if (!RemoteInput.ready) return notReady(context)
                val bytes = Mirror.frame(context, width) ?: return fail(503, "The TV could not show its screen")
                Reply(200, "image/jpeg", bytes)
            }
            r.method == "GET" && r.path == "/api/now" -> {
                RemoteMedia.debug = r.query == "meta"
                json(200, RemoteMedia.now(context, r.query == "watch").put("sleep", SleepTimer.left()))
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
                json(200, JSONObject().put("url", Assistant.address(context)).put("ready", Assistant.ready).put("key", assistants(context).isNotEmpty()))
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
                ok()
            }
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
                    .filter { it.listed && it.source !is org.tvfreedom.core.store.Source.Store }
                    .forEach { a ->
                        val o = JSONObject().put("id", a.pkg).put("name", a.name).put("blurb", a.blurb)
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
                json(200, JSONObject().put("apps", list))
            }
            r.method == "POST" && r.path == "/api/install" -> {
                val id = JSONObject(r.body).optString("id")
                val app = org.tvfreedom.core.store.Catalog.apps.firstOrNull { it.pkg == id && it.listed } ?: return fail(404, "That app is not in the list")
                if (!RemoteInput.ready) return notReady(context)
                appsAt = 0
                org.tvfreedom.core.store.Installer.installQuietly(context, app)
                ok()
            }
            r.method == "POST" && r.path == "/api/text" -> {
                val text = JSONObject(r.body).optString("text").take(500)
                if (RemoteInput.text(text)) ok() else notReady(context)
            }
            r.method == "POST" && r.path == "/api/launch" -> {
                val id = JSONObject(r.body).optString("id")
                val app = appList(context).firstOrNull { it.packageName == id } ?: return fail(404, "That app is not on the TV")
                val component = app.launchIntent.component?.flattenToShortString() ?: return fail(404, "That app cannot be opened")
                if (!SAFE.matches(component)) return fail(400, "That app cannot be opened")
                RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
                if (runBlocking { RemoteInput.shell(context, "am start -n '$component'") }) ok() else notReady(context)
            }
            r.method == "POST" && r.path == "/api/open" -> {
                val url = JSONObject(r.body).optString("url").trim()
                if (!URL.matches(url)) return fail(400, "Only web links can be sent")
                // YouTube links go to an ad-free player when one is installed.
                val youtube = Regex("""^https?://((www|m|music)\.)?(youtube\.com|youtu\.be)/""").containsMatchIn(url)
                val player = if (youtube) YOUTUBE.firstOrNull { p -> appList(context).any { it.packageName == p } } else null
                val command = "am start -a android.intent.action.VIEW -d '$url'" + (player?.let { " -p $it" } ?: "")
                if (runBlocking { RemoteInput.shell(context, command) }) ok() else notReady(context)
            }
            else -> fail(404, "Nothing here")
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

    @Synchronized
    private fun installed(context: Context): List<TvApp> {
        if (System.currentTimeMillis() - appsAt > 60_000 || apps.isEmpty()) {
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

    private val SAFE = Regex("""^[A-Za-z0-9_.$/]+$""")
    private val URL = Regex("""^https?://[A-Za-z0-9\-._~:/?#\[\]@!$&()*+,;=%]{3,1500}$""")
    private val ASSISTANT_URL = Regex("""^https?://[A-Za-z0-9\-._~:/\[\]@%]{3,300}$""")
    private val ASSISTANT_TOKEN = Regex("""^[\x21-\x7e]{16,512}$""")
    private val YOUTUBE = listOf("io.gh.reisxd.tizentube.cobalt", "org.smarttube.stable", "com.google.android.youtube.tv")
}
