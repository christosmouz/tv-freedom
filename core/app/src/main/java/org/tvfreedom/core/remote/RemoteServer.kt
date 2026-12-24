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
import androidx.core.graphics.drawable.toBitmap
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.core.dream.ScreensaverActivity
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.home.HomeOrder
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.loadApps
import org.tvfreedom.core.setup.PhoneSetup
import org.tvfreedom.core.setup.SetupSession
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.ui.PhoneTyping
import org.tvfreedom.core.voice.Assistant
import org.tvfreedom.core.voice.PhoneQuestions

/**
 * The phone remote: a small web page the TV serves on the home network, and
 * the few requests that page makes.
 *
 * Who may use it: a phone that typed the six-digit code the TV shows on its
 * Phone remote page, or scanned it from there or from setup. The code only
 * exists while such a page is on screen, so pairing needs someone in front of
 * the TV. [PairingDesk] has the rules. A paired phone gets a long random key in
 * a cookie and keeps a second half of it itself, see [KeyRing]; the TV keeps
 * only hashes, and "Forget all phones" throws them away. Wrong codes are counted per address and for everyone together: a few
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
    /**
     * A name of the owner's own for the remote, for a proxy at home whose name has none of the endings below. Off until it is
     * set over adb: `settings put global tvf_remote_name NAME`. Only that exact name, since anyone can buy one next to it.
     */
    private const val OWN_NAME = "tvf_remote_name"
    @Volatile internal var ownName = ""
    private val HOME_ENDINGS = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

    /** The code to type on the phone, or null when the TV is not showing one. */
    var code by mutableStateOf<String?>(null)
        private set
    var paired by mutableIntStateOf(0)
        private set
    var running by mutableStateOf(false)
        private set

    private var ring: KeyRing? = null
    @Volatile private var web: RemoteWeb? = null
    private val random = SecureRandom()
    // The time since the TV started, so that a clock set later on makes no code older or younger.
    private val desk = PairingDesk({ SystemClock.elapsedRealtime() }, { "%06d".format(random.nextInt(1_000_000)) }, { KeyRing.newKey() })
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
        if (PhoneTyping.open || TubeSearch.open) return true
        if (TvKeyboard.away) return TvKeyboard.box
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
     * What a press means after the phone typed. OK sends off what was typed, as long as the text box is open. Where the
     * TV's keyboard could not be kept away (see [TvKeyboard]) it takes every arrow for itself, so an arrow first closes
     * it and then moves on.
     */
    private fun afterTyping(key: String): String {
        if (!typed || key in STILL) return key
        if (TvKeyboard.away) {
            if (key == "ok" && TvKeyboard.takesText) return "enter"
            typed = false
            return key
        }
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

    /** A phone pressed something, by another way than a button. */
    internal fun pressed() { lastPress = System.currentTimeMillis() }

    /** True when a phone pressed a button a moment ago, so the press the TV just saw was likely the phone's. */
    fun pressedJustNow() = System.currentTimeMillis() - lastPress < 2_000 && lastPress > remoteAt

    @Volatile private var remoteAt = 0L

    /** Somebody pressed a button on the TV's own remote. Only told where the Home button's service is on. */
    internal fun remotePressed() {
        remoteAt = System.currentTimeMillis()
        typed = false
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // A lock of its own, held for this only, so that it can be asked for at any point.
    private val making = Any()
    private fun ring(context: Context): KeyRing = synchronized(making) { ring ?: context.applicationContext.let { ctx ->
        KeyRing(object : KeyRing.Store {
            override fun get(name: String) = prefs(ctx).getStringSet(name, emptySet()).orEmpty()
            override fun put(name: String, words: Set<String>) = prefs(ctx).edit().putStringSet(name, words).apply()
        })
    }.also { ring = it } }

    fun enabled(context: Context) = prefs(context).getBoolean("on", true)
    fun setEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    /** A page that shows the code came up. Each one says so with [hideCode] when it goes. See [PairingCode]. */
    fun showCode() {
        desk.show()
        web?.codeShown()
        code = desk.code
    }

    /** Puts a new code on the screen when the one there has been up for long. */
    fun renewCode() { desk.renew(); code = desk.code }

    /** What the TV shows as a square to scan: the page at [address] with the code in it, so nothing is typed on the phone. */
    fun scanLink(address: String): String = address.trimEnd('/') + (code?.let { "/#c=$it" } ?: "")

    fun hideCode() { desk.hide(); code = desk.code }

    /** Cancels every key and ends every open connection, the touch pad's line and the live picture among them. */
    fun forgetPhones(context: Context) {
        // The assistant's key goes with them: "forget" leaves nothing that can still press buttons.
        ring(context).clear {
            prefs(context).edit().remove("send").apply()
            desk.forgetPasses()
        }
        paired = 0
        web?.hangUp()
        TvKeyboard.phoneGone()
    }

    @Synchronized
    fun start(context: Context) {
        if (running) return
        val ctx = context.applicationContext
        ownName = Settings.Global.getString(ctx.contentResolver, OWN_NAME).orEmpty().trim().lowercase()
        paired = ring(ctx).phones
        Assistant.load(ctx)
        RemoteMedia.follow(ctx)
        val w = web ?: RemoteWeb(PORT, desk, ring(ctx), OnThisTv(ctx)).also { web = it }
        val old = inbox(ctx).leftovers()
        running = w.start()
        if (old.isNotEmpty()) thread(isDaemon = true) { old.forEach { it.delete() } }
    }

    /** Ends the connections that are open too, so that off is off at once. */
    @Synchronized
    fun stop() {
        web?.stop()
        running = false
        TvKeyboard.phoneGone()
    }

    private var inbox: Inbox? = null

    @Synchronized
    private fun inbox(context: Context): Inbox = inbox ?: context.applicationContext.cacheDir.let { cache ->
        Inbox(java.io.File(cache, "coming"), ViewerActivity.file(context), { cache.usableSpace })
    }.also { inbox = it }

    /** Nothing more is sent to the assistant, and it can no longer drive the TV. */
    fun disconnectAssistant(context: Context) {
        Assistant.clear(context)
        dropAssistant(context)
    }

    /** The assistant's key stops working, on connections it has open too. */
    private fun dropAssistant(context: Context) {
        ring(context).dropAssistant()
        web?.hangUp { it.who == Who.Assistant }
    }

    /** What [RemoteWeb] asks of the TV. */
    private class OnThisTv(private val context: Context) : RemoteWeb.App {
        override fun file(path: String): WebReply? = page(context, path)
        override val inbox = inbox(context)
        override fun codeUsed() { code = desk.code }
        override fun joined(from: String) {
            paired = ring(context).phones
            Log.i(TAG, "a phone was paired from $from")
            // Setup goes on from it when that is on the TV.
            SetupSession.phoneJoined()
        }
        override fun shared(query: String) = shared(context, query)
        override fun act(who: Who, r: WebRequest) = act(context, who, r)
        override val hasPointer get() = RemoteInput.ready && RemoteInput.hasPointer
        override fun pointer(dx: Int, dy: Int, wheel: Int, button: String): Boolean {
            // A click may open a text box, and the phone wants to know.
            if (button == "click" || button == "up") {
                pressed()
                TvKeyboard.phone(context, "click")
            }
            return RemoteInput.pointer(dx, dy, wheel, button)
        }
        override fun warn(what: String) { Log.w(TAG, what) }
    }

    private const val MAX_QUESTION = 500

    /**
     * What a phone may know about the owner's assistant: that there is one, what it is called, and, when [check] asks for
     * it, whether it can be reached. Not where it is, and not the key it expects.
     */
    internal fun assistantState(hasKey: Boolean, check: Boolean): JSONObject =
        JSONObject().put("ready", Assistant.ready).put("name", Assistant.name).put("key", hasKey).apply { if (check) put("answers", Assistant.answers()) }

    /** Handing out keys and setting the TV up are for a phone the owner paired, not for the assistant. */
    internal fun phoneOnly(path: String) =
        path == "/api/token" || path == "/api/pass" || path == PhoneSetup.PATH || path in PhonePages.PATHS || path.startsWith("/api/assistant") || path.startsWith("/api/ask")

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
        return '.' !in name || name == ownName || HOME_ENDINGS.any { name.endsWith(it) }
    }

    /** What anyone may have: the page and what belongs to it. */
    private fun page(context: Context, path: String): WebReply? {
        fun asset(name: String) = context.assets.open("remote/$name").use { it.readBytes() }
        return when (path) {
            "/", "/index.html" -> WebReply(200, "text/html; charset=utf-8", asset("index.html"))
            "/screen.js" -> WebReply(200, "text/javascript; charset=utf-8", asset("screen.js"))
            "/settings.js" -> WebReply(200, "text/javascript; charset=utf-8", asset("settings.js"))
            // The iPhone shortcut that puts Send to TV in every Share menu. The same file for everyone: it asks for the TV's address.
            "/Send%20to%20TV.shortcut" -> WebReply(200, "application/octet-stream", asset("send-to-tv.shortcut"))
            "/icon.png" -> WebReply(200, "image/png", icon, cache = true)
            else -> null
        }
    }

    private fun act(context: Context, who: Who, r: WebRequest): WebReply {
        return when {
            r.method == "GET" && r.path == "/api/state" -> {
                val list = JSONArray()
                val favorites = favorites(context)
                appList(context).forEach {
                    list.put(JSONObject().put("id", it.packageName).put("name", it.label).put("favorite", it.packageName in favorites).put("mine", removable(context, it.packageName)))
                }
                json(200, JSONObject().put("name", tvName(context)).put("ready", RemoteInput.ready).put("apps", list).put("sleep", SleepTimer.left()).put("shortcut", ring(context).proof(r.headers)).apply {
                    ring(context).pictures(r.headers)?.let { put("pictures", it) }
                    ring(context).give(r.headers) { sendKey(context) }?.let { put("send", it) }
                })
            }
            r.method == "GET" && r.path == "/api/picture" -> {
                val id = r.query.split('&').firstOrNull { it.startsWith("id=") }?.substringAfter('=').orEmpty()
                val bytes = picture(context, id) ?: return fail(404, "No picture")
                WebReply(200, "image/png", bytes, cache = true)
            }
            r.method == "POST" && r.path == "/api/key" -> {
                val arrived = SystemClock.elapsedRealtime()
                val o = JSONObject(r.body)
                lastPress = System.currentTimeMillis()
                if (o.has("lane")) presses(context, who, r, o, arrived) else pressed(context, who, o.optString("key")) { press(context, it) }
            }
            // The phone's touch pad: how far the finger went since the last time, and what the button does after it.
            r.method == "POST" && r.path == "/api/pointer" -> {
                val o = JSONObject(r.body)
                lastPress = System.currentTimeMillis()
                if (!RemoteInput.ready) return notReady(context)
                if (!RemoteInput.hasPointer) return fail(409, "This TV does not allow a pointer")
                if (who == Who.Phone && o.optString("b") in setOf("click", "up")) TvKeyboard.phone(context, "click")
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
                if (who == Who.Phone) TvKeyboard.phone(context, "touch")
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
                WebReply(200, "image/jpeg", bytes)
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
                WebReply(200, "application/octet-stream", ByteArray(0), live = { c ->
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
                if (who == Who.Phone) {
                    TvKeyboard.phoneThere()
                    RemoteInput.beReady(context)
                    TubeSearch.follow()
                }
                RemoteMedia.follow(context)
                RemoteMedia.debug = r.query == "meta"
                json(200, RemoteMedia.now(context, r.query == "watch").put("sleep", SleepTimer.left()).put("browser", HomeKeyService.front in org.tvfreedom.core.services.Browsers.packages)
                    .put("front", HomeKeyService.front.orEmpty()).put("typing", textBoxOpen()).put("setup", SetupSession.forPhone).put("volume", volume(context)).put("asleep", Standby.asleep(context)).apply {
                        // A trial somebody has to answer, wherever it was started.
                        if (who == Who.Phone) org.tvfreedom.core.tv.Cleanup.trial?.let { put("trial", JSONObject().put("count", it.packages.size).put("left", it.left)) }
                    })
            }
            r.method == "GET" && r.path == "/api/art" -> {
                val bytes = RemoteMedia.picture(context) ?: return fail(404, "No picture")
                WebReply(200, "image/jpeg", bytes)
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
                val key = ring(context).give(r.headers) { ring(context).addShortcut() } ?: return fail(401, "pair")
                paired = ring(context).phones
                json(200, JSONObject().put("key", key))
            }
            // For the page this phone puts on its home screen: pairs that page once, within the hour.
            r.method == "POST" && r.path == "/api/pass" -> json(200, JSONObject().put("pass", ring(context).give(r.headers) { desk.pass() } ?: return fail(401, "pair")))
            // First-run setup from the phone. What it may do is a short list, see PhoneSetup.
            r.path == PhoneSetup.PATH && r.method == "GET" -> {
                val setup = PhoneSetup.read(context, r.query.split('&').firstOrNull { it.startsWith("rev=") }?.substringAfter('=').orEmpty())
                json(200, setup)
            }
            r.path == PhoneSetup.PATH && r.method == "POST" -> {
                PhoneSetup.act(context, JSONObject(r.body.ifEmpty { "{}" }))?.let { return fail(409, it) }
                json(200, PhoneSetup.read(context, ""))
            }
            // The TV's settings, its apps and the clean-up. What each may do is in PhonePages.
            r.path in PhonePages.PATHS -> PhonePages.answer(context, r, object : PhonePages.Shelf {
                override val all get() = installed(context)
                override fun removable(pkg: String) = removable(context, pkg)
            })
            // The owner's assistant: where the TV sends what it heard, and the key the assistant uses to drive the TV.
            r.method == "GET" && r.path == "/api/assistant" -> {
                json(200, assistantState(ring(context).hasAssistant, r.query == "check"))
            }
            r.method == "POST" && r.path == "/api/assistant" -> {
                val o = JSONObject(r.body.ifEmpty { "{}" })
                val url = o.optString("url").trim()
                val token = o.optString("token").trim()
                // The page does not know the address in use, so it leaves it out when only the name or the key changes.
                val same = !o.has("url") && Assistant.ready
                if (url.isEmpty() && !same) {
                    disconnectAssistant(context)
                    return ok()
                }
                if (!same && !ASSISTANT_URL.matches(url)) return fail(400, "That is not an address. It starts with http:// or https://")
                if (token.isEmpty() && !Assistant.ready) return fail(400, "Type the key your assistant expects")
                if (token.isNotEmpty() && !ASSISTANT_TOKEN.matches(token)) return fail(400, "The key needs 16 or more letters and numbers, with no spaces")
                Assistant.set(context, url, token)
                if (o.has("name")) Assistant.rename(context, o.optString("name"))
                ok()
            }
            // A question for the owner's assistant. The answer can take minutes, so it is not waited for here: the phone asks for it.
            r.method == "POST" && r.path == "/api/ask" -> {
                val phone = KeyRing.sha(KeyRing.presented(r.headers).orEmpty())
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
            r.method == "GET" && r.path == "/api/ask" -> json(200, PhoneQuestions.state(KeyRing.sha(KeyRing.presented(r.headers).orEmpty())))
            r.method == "GET" && r.path == "/api/ask/audio" ->
                PhoneQuestions.audio(KeyRing.sha(KeyRing.presented(r.headers).orEmpty()))?.let { WebReply(200, "audio/wav", it) } ?: fail(404, "No recording")
            // A new key for the assistant. The one before it stops working, and it is shown this once.
            r.method == "POST" && r.path == "/api/assistant/key" -> {
                val key = ring(context).give(r.headers) { ring(context).newAssistant() } ?: return fail(401, "pair")
                web?.hangUp { it.who == Who.Assistant }
                json(200, JSONObject().put("key", key))
            }
            r.method == "POST" && r.path == "/api/show" -> {
                val file = r.file ?: return fail(400, "Nothing was sent")
                val kind = r.headers["content-type"].orEmpty()
                if (!kind.startsWith("image/") && !kind.startsWith("video/")) return fail(400, "Only photos and videos can be shown")
                if (!inbox(context).show(file, kind)) return fail(500, "The TV could not keep that")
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
            // An app's square icon: the one that ships with this app, else the one the installed app came with. Nothing is fetched.
            r.method == "GET" && r.path == "/api/icon" -> {
                val id = r.query.split('&').firstOrNull { it.startsWith("id=") }?.substringAfter('=').orEmpty()
                val app = org.tvfreedom.core.store.Catalog.apps.firstOrNull { it.pkg == id }
                val shipped = app?.let { runCatching { context.assets.open("icons/${it.pkg}.webp").use { s -> s.readBytes() } }.getOrNull() }
                if (shipped != null) WebReply(200, "image/webp", shipped, cache = true)
                else WebReply(200, "image/png", ownIcon(context, id) ?: return fail(404, "No picture"), cache = true)
            }
            // Only what the owner could remove from Settings too: never a part of the TV, never this app.
            r.method == "POST" && r.path == "/api/remove" -> {
                val id = JSONObject(r.body).optString("id")
                val app = reach(context, who).firstOrNull { it.packageName == id } ?: return fail(404, "That app is not on this TV")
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
            // Where the apps stand on Home, as moved about on the phone. Only what Home shows can be placed.
            r.method == "POST" && r.path == "/api/order" -> {
                val o = JSONObject(r.body)
                fun list(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.optString(it) } }?.distinct().orEmpty()
                val shown = appList(context).map { it.packageName }.toSet()
                val favorites = list("favorites").filter { it in shown }
                val rest = list("rest").filter { it in shown && it !in favorites }
                // A favorite that is hidden keeps its place for when it is shown again.
                val kept = favorites(context).filter { it !in shown }
                home(context).edit().putString("favorites", (favorites + kept).joinToString("\n")).putString("order", rest.joinToString("\n")).apply()
                ok()
            }
            r.method == "POST" && r.path == "/api/text" -> {
                val text = JSONObject(r.body).optString("text").take(500)
                pressed(context, who, "") { write(context, text) }
            }
            r.method == "POST" && r.path == "/api/launch" -> {
                val id = JSONObject(r.body).optString("id")
                val app = reach(context, who).firstOrNull { it.packageName == id } ?: return fail(404, "That app is not on the TV")
                val component = app.launchIntent.component?.flattenToShortString() ?: return fail(404, "That app cannot be opened")
                if (!SAFE.matches(component)) return fail(400, "That app cannot be opened")
                // Some apps open on their search box.
                if (who == Who.Phone) TvKeyboard.phone(context, "launch")
                RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
                if (runBlocking { RemoteInput.shell(context, "am start -n '$component'") }) ok() else notReady(context)
            }
            r.method == "POST" && r.path == "/api/open" -> open(context, JSONObject(r.body).optString("url").trim())
            else -> fail(404, "Nothing here")
        }
    }

    private fun open(context: Context, url: String): WebReply {
        if (isLibraryLink(url)) return openInLibrary(context, url)
        if (!URL.matches(url)) return fail(400, "Only web links can be sent")
        // YouTube links go to an ad-free player when one is installed.
        val youtube = Regex("""^https?://((www|m|music)\.)?(youtube\.com|youtu\.be)/""").containsMatchIn(url)
        val player = if (youtube) YOUTUBE.firstOrNull { p -> appList(context).any { it.packageName == p } } else null
        val command = "am start -a android.intent.action.VIEW -d '$url'" + (player?.let { " -p $it" } ?: "")
        RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
        return if (runBlocking { RemoteInput.shell(context, command) }) ok() else notReady(context)
    }

    /** A film or a series in the home library player, by the link that player documents. An assistant sends these. */
    internal fun isLibraryLink(url: String): Boolean = LIBRARY_LINK.matches(url)

    /** The player goes by the action before it looks at the link: told to "view", it shows the film's page and never plays it. */
    internal fun libraryCommand(url: String): String {
        val action = if (url.startsWith("wholphin://play")) "$LIBRARY_PLAYER.PLAYBACK" else "android.intent.action.VIEW"
        return "am start -a $action -d '$url' -p $LIBRARY_PLAYER"
    }

    private fun openInLibrary(context: Context, url: String): WebReply {
        if (appList(context).none { it.packageName == LIBRARY_PLAYER }) return fail(404, "The player for that is not on the TV")
        RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
        return if (runBlocking { RemoteInput.shell(context, libraryCommand(url)) }) ok() else notReady(context)
    }

    /**
     * A link from an iPhone's Share menu: `/api/send?k=<key>&u=<what was shared>`. The shortcut that asks for this
     * only knows this key, and all the key can do is open a web link. The answer is a sentence, shown as a notification.
     */
    private fun shared(context: Context, query: String): WebReply {
        fun say(status: Int, text: String) = WebReply(status, "text/plain; charset=utf-8", text.toByteArray())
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

    private fun sendKey(context: Context): String = synchronized(ring(context)) {
        prefs(context).getString("send", null) ?: KeyRing.newKey().take(32).also { prefs(context).edit().putString("send", it).apply() }
    }

    /** Presses one button and lets go. */
    private fun press(context: Context, name: String): WebReply {
        // Home opens this home screen whatever the TV does with its own Home button.
        if (name == "home") {
            return if (runBlocking { RemoteInput.shell(context, "am start -a android.intent.action.MAIN -c android.intent.category.HOME -n ${context.packageName}/.home.HomeActivity") }) ok() else notReady(context)
        }
        // The screensaver: Android 13 and later have a command for it, older ones a small system screen.
        if (name == "screensaver") {
            // From 13 on neither works for everyone, and ours can simply be opened.
            if (Build.VERSION.SDK_INT >= 33 && ScreensaverActivity.isOurs(context)) {
                return if (runBlocking { RemoteInput.shell(context, "am start -n ${context.packageName}/org.tvfreedom.core.dream.ScreensaverActivity") }) ok() else notReady(context)
            }
            return if (runBlocking { RemoteInput.shell(context, "cmd dreams start-dreaming 2>/dev/null || am start -n com.android.systemui/.Somnambulator") }) ok() else notReady(context)
        }
        // In a text field of this app the words came from the phone, and so do these.
        if (name == "delete" && PhoneTyping.delete() || (name == "enter" || name == "ok") && PhoneTyping.done()) return ok()
        if (name == "delete" && TubeSearch.delete() || name == "enter" && TubeSearch.enter(context)) return ok()
        if (name == "delete" && TvKeyboard.delete() || name == "enter" && TvKeyboard.enter()) return ok()
        if (name == "power") return if (Standby.power(context)) ok() else notReady(context)
        val code = KEYS[name] ?: return fail(400, "No such button")
        return if (RemoteInput.key(code)) ok() else notReady(context)
    }

    private val lanes = object : LinkedHashMap<String, KeyLane>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KeyLane>) = size > 32
    }

    /** What the remote page sends: a few numbered presses, and whether a finger is still on a button. See [KeyLane]. */
    private fun presses(context: Context, who: Who, r: WebRequest, o: JSONObject, arrived: Long): WebReply {
        val id = KeyRing.sha(KeyRing.presented(r.headers).orEmpty()) + o.optString("lane").take(40)
        val lane = synchronized(lanes) { lanes.getOrPut(id) { KeyLane() } }
        val offset = lane.offset(arrived, o.optLong("t"))
        val list = o.optJSONArray("ev") ?: JSONArray()
        val sent = (0 until list.length()).map { list.getJSONObject(it) }.map {
            KeyLane.Press(it.optLong("n"), it.optLong("t"), it.optString("k"), it.optString("a"), it.optLong("ms"), it.optString("text"), it.optBoolean("keep"))
        }
        return synchronized(lane) {
            val replies = lane.take(arrived, offset, sent).map { p ->
                lane.holding = 0
                if (p.act == "up") return@map if (RemoteInput.release(lane, p.ms)) ok() else notReady(context)
                pressed(context, who, p.key) { key ->
                    when {
                        // OK in a text field of this app is being done with it.
                        key == "ok" && PhoneTyping.done() -> ok()
                        p.act == "hold" && key in HOLDS -> {
                            lane.holding = p.n
                            if (RemoteInput.hold(lane, KEYS.getValue(key), HOLDS.getValue(key))) ok() else notReady(context)
                        }
                        p.key.isEmpty() -> write(context, p.text.take(500))
                        else -> press(context, key)
                    }
                }
            }
            val hold = o.optLong("hold")
            if (hold != 0L && hold == lane.holding) RemoteInput.stillHeld(lane)
            replies.firstOrNull { it.status != 200 } ?: ok()
        }
    }

    /** Carries out a press, once the TV's keyboard is out of the phone's way. The assistant has no keyboard to offer, so it changes nothing. */
    private inline fun pressed(context: Context, who: Who, key: String, then: (String) -> WebReply): WebReply {
        val used = who == Who.Phone && !PhoneTyping.open && TvKeyboard.phone(context, key)
        return if (used) ok() else then(afterTyping(if (who == Who.Phone) TubeSearch.press(key) else key))
    }

    private fun write(context: Context, text: String): WebReply = when {
        PhoneTyping.add(text) || TubeSearch.type(text) -> ok()
        TvKeyboard.type(text) -> ok().also { typed = true }
        RemoteInput.text(text) -> ok().also { typed = true }
        else -> notReady(context)
    }

    private fun notReady(context: Context): WebReply {
        RemoteInput.wake(context)
        TvKeyboard.phoneGone()
        if (TvShell.state == TvShell.State.Off) return fail(503, "One step is left on the TV: open Settings, This TV, Control of this TV")
        return fail(503, "The TV is getting ready. If it asks to allow debugging, choose Allow, then try again")
    }

    /** How loud the TV is. Nothing where its volume is fixed, as with a receiver that has its own. */
    private fun volume(context: Context): JSONObject? = runCatching {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val music = android.media.AudioManager.STREAM_MUSIC
        if (audio.isVolumeFixed) null
        else JSONObject().put("level", audio.getStreamVolume(music)).put("max", audio.getStreamMaxVolume(music)).put("muted", audio.isStreamMute(music))
    }.getOrNull()

    private fun tvName(context: Context) =
        Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    // Home's own lists, read fresh each time so a change on the TV shows on the phone at once.
    private fun home(context: Context) = context.getSharedPreferences("tvf", Context.MODE_PRIVATE)
    private fun favorites(context: Context) = home(context).getString("favorites", "").orEmpty().split('\n').filter { it.isNotBlank() }
    private fun order(context: Context) = home(context).getString("order", "").orEmpty().split('\n').filter { it.isNotBlank() }
    private fun hidden(context: Context) = home(context).getStringSet("hidden", emptySet()).orEmpty()

    /** What Home shows, in Home's order: favorites as picked, then the rest as the owner put them. Hidden apps are left out. */
    private fun appList(context: Context): List<TvApp> {
        val all = installed(context)
        val hidden = hidden(context)
        val shown = all.filterNot { it.packageName in hidden }
        val by = shown.associateBy { it.packageName }
        val first = favorites(context).filter { it in by }
        return (first + HomeOrder.rest(by.keys.toList(), first, order(context))).map(by::getValue)
    }

    /** The owner's phone also sees the apps that are not on Home, under Your apps. The assistant knows only what is on Home. */
    private fun reach(context: Context, who: Who): List<TvApp> = if (who == Who.Phone) installed(context) else appList(context)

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

    /** The icon an app on this TV came with. Only for apps Home shows, so a phone cannot ask what else is installed. */
    private fun ownIcon(context: Context, id: String): ByteArray? {
        pictures["icon:$id"]?.let { return it }
        if (installed(context).none { it.packageName == id }) return null
        return runCatching {
            val out = ByteArrayOutputStream()
            context.packageManager.getApplicationIcon(id).toBitmap(162, 162).compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }.getOrNull()?.also { pictures["icon:$id"] = it }
    }

    private fun picture(context: Context, id: String): ByteArray? {
        pictures[id]?.let { return it }
        val app = installed(context).firstOrNull { it.packageName == id } ?: return null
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
    private const val LIBRARY_PLAYER = "com.github.damontecres.wholphin"
    private val LIBRARY_LINK = Regex("""^wholphin://(play|view)\?itemId=[0-9a-fA-F-]{32,36}$""")
    private val ASSISTANT_URL = Regex("""^https?://[A-Za-z0-9\-._~:/\[\]@%]{3,300}$""")
    private val ASSISTANT_TOKEN = Regex("""^[\x21-\x7e]{16,512}$""")
    private val YOUTUBE = listOf("io.gh.reisxd.tizentube.cobalt", "org.smarttube.stable", "com.google.android.youtube.tv")
}
