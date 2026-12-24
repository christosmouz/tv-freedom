package org.tvfreedom.core.remote

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.tvfreedom.core.dream.MediaListener
import java.io.ByteArrayOutputStream

/** What is playing on the TV, for the phone: its name, its picture, where it is, and a way to move it. */
object RemoteMedia {
    private var artKey: String? = null
    private var artBytes: ByteArray? = null

    private fun controller(context: Context): MediaController? {
        val manager = context.getSystemService(MediaSessionManager::class.java)
        val sessions = runCatching { manager.getActiveSessions(ComponentName(context, MediaListener::class.java)) }.getOrDefault(emptyList())
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull { it.metadata != null }
    }

    private fun title(m: MediaMetadata?) = m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: m?.getString(MediaMetadata.METADATA_KEY_TITLE)
    private fun art(m: MediaMetadata?): Bitmap? =
        m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

    fun now(context: Context, watch: Boolean = false): JSONObject {
        val c = controller(context) ?: return JSONObject()
        val m = c.metadata
        val s = c.playbackState
        val title = title(m)?.takeIf { it.isNotBlank() } ?: return JSONObject()
        val playing = s?.state == PlaybackState.STATE_PLAYING
        var position = s?.position ?: 0L
        val duration = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        // A playing session reports where it was when it last spoke, so the time since is added.
        var sure = true
        if (playing && s != null) {
            position += ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime - clocks.late(context, c.packageName)) * s.playbackSpeed).toLong()
            // Past the end: that player's clock is off, and by how much is not known until it speaks again.
            sure = position >= -2_000 && (duration <= 0 || position <= duration + 5_000)
        }
        val pm = context.packageManager
        val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() }.getOrDefault("")
        val seek = ((s?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO) != 0L && duration > 0
        return JSONObject().put("title", title)
            .put("artist", m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "")
            .put("app", app).put("playing", playing)
            .put("position", if (sure) position.coerceAtLeast(0) else 0).put("duration", if (sure) duration else 0).put("seek", seek && sure)
            .put("art", art(m)?.let(::mark) ?: false)
            .also { o ->
                val id = youtube(c.packageName, m)
                    ?: if (watch && c.packageName in YOUTUBE_APPS) find(title, m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "", duration) else null
                id?.let { o.put("youtube", it) }
            }
            .also { o -> if (debug) o.put("meta", JSONObject().also { j -> m?.keySet()?.forEach { k -> runCatching { m.getString(k) }.getOrNull()?.let { j.put(k, it.take(300)) } } }.put("package", c.packageName)) }
    }

    private val clocks = PlayerClocks()
    fun follow(context: Context) = clocks.follow(context)

    @Volatile var debug = false

    private var findKey: String? = null
    private var findId: String? = null
    private var finding = false

    /**
     * Which YouTube video this is, for a player that gives only a title. YouTube is asked once per video, from the TV,
     * and only while a phone is watching along. The answer has to match the title and the length, or there is none.
     */
    private fun find(title: String, artist: String, duration: Long): String? {
        val key = title + "\n" + artist + "\n" + duration
        synchronized(this) {
            if (key == findKey) return findId
            if (finding) return null
            findKey = key; findId = null; finding = true
        }
        Thread {
            val id = runCatching { search(title, artist, duration) }.getOrNull()
            synchronized(this) { if (findKey == key) findId = id; finding = false }
        }.start()
        return null
    }

    private fun letters(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private val ESCAPE = Regex("""\\\\u([0-9a-fA-F]{4})""")
    private val LENGTH = Regex(""""lengthText":\{.*?"simpleText":"([0-9:]+)"""")
    private val NAME = Regex(""""title":\{"runs":\[\{"text":"((?:[^"\\\\]|\\\\.)*)"""")

    private fun search(title: String, artist: String, duration: Long): String? {
        val q = java.net.URLEncoder.encode("$title $artist".trim(), "UTF-8")
        val c = java.net.URL("https://www.youtube.com/results?search_query=$q").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36")
        c.setRequestProperty("Accept-Language", "en")
        c.setRequestProperty("Cookie", "SOCS=CAI")
        val page = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
        val want = letters(title)
        return page.split("\"videoRenderer\":{\"videoId\":\"").drop(1).firstNotNullOfOrNull { part ->
            val head = part.take(8000)
            val id = head.take(11).takeIf { BARE.matches(it) } ?: return@firstNotNullOfOrNull null
            val name = NAME.find(head)?.groupValues?.get(1)?.let { n -> ESCAPE.replace(n) { it.groupValues[1].toInt(16).toChar().toString() } } ?: return@firstNotNullOfOrNull null
            if (letters(name) != want) return@firstNotNullOfOrNull null
            if (duration > 0) {
                val secs = LENGTH.find(head)?.groupValues?.get(1)?.split(":")?.fold(0L) { a, b -> a * 60 + b.toLong() } ?: return@firstNotNullOfOrNull null
                if (kotlin.math.abs(secs - duration / 1000) > 2) return@firstNotNullOfOrNull null
            }
            id
        }
    }

    private val YOUTUBE_APPS = setOf("io.gh.reisxd.tizentube.cobalt", "org.smarttube.stable", "com.google.android.youtube.tv", "com.teamsmart.videomanager.tv")
    private val IN_ADDRESS = Regex("""(?:/vi(?:_webp)?/|[?&]v=|youtu\.be/|/embed/|/shorts/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")
    private val BARE = Regex("""^[A-Za-z0-9_-]{11}$""")

    /** The YouTube video a YouTube player is showing, when the player says which. Its picture's address usually carries it. */
    private fun youtube(pkg: String, m: MediaMetadata?): String? {
        if (m == null || pkg !in YOUTUBE_APPS) return null
        val texts = listOf(
            MediaMetadata.METADATA_KEY_MEDIA_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, MediaMetadata.METADATA_KEY_MEDIA_ID,
        ).mapNotNull { runCatching { m.getString(it) }.getOrNull() }
        texts.forEach { t -> IN_ADDRESS.find(t)?.let { return it.groupValues[1] } }
        return texts.firstOrNull { BARE.matches(it) }
    }

    /** Tells one picture from another. The title cannot: some players name the next film first and bring its picture later. */
    private fun mark(image: Bitmap): String = runCatching {
        val soft = if (image.config == Bitmap.Config.HARDWARE) image.copy(Bitmap.Config.ARGB_8888, false) else image
        var sum = soft.width * 31 + soft.height
        for (y in 0 until 16) for (x in 0 until 16) sum = sum * 31 + soft.getPixel(x * soft.width / 16, y * soft.height / 16)
        Integer.toHexString(sum)
    }.getOrDefault("${image.width}x${image.height}")

    @Synchronized
    fun picture(context: Context): ByteArray? {
        val m = controller(context)?.metadata ?: return null
        val image = art(m) ?: return null
        val key = mark(image)
        if (key == artKey) return artBytes
        val small = if (image.width > 480) Bitmap.createScaledBitmap(image, 480, image.height * 480 / image.width, true) else image
        val out = ByteArrayOutputStream()
        small.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.JPEG, 85, out)
        artKey = key
        artBytes = out.toByteArray()
        return artBytes
    }

    fun seek(context: Context, position: Long): Boolean {
        val c = controller(context) ?: return false
        c.transportControls.seekTo(position.coerceAtLeast(0))
        return true
    }
}

/**
 * How far behind each player's clock is.
 *
 * A session says where it was and when. Some players, the YouTube app among them, give that time on a clock that
 * stops while the TV sleeps, which puts the place hours off. So the moment a change arrives is noted here, and the
 * difference is kept for when nobody was listening.
 */
internal class PlayerClocks {
    private val following = HashMap<MediaSession.Token, MediaController>()
    private var started = false

    fun follow(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val manager = app.getSystemService(MediaSessionManager::class.java)
        val listener = ComponentName(app, MediaListener::class.java)
        val main = Handler(Looper.getMainLooper())
        fun add(sessions: List<MediaController>?) = sessions.orEmpty().forEach { c ->
            if (following.containsKey(c.sessionToken)) return@forEach
            following[c.sessionToken] = c
            c.registerCallback(object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (state?.state == PlaybackState.STATE_PLAYING) heard(app, c.packageName, state.lastPositionUpdateTime, SystemClock.elapsedRealtime())
                }
                override fun onSessionDestroyed() { following.remove(c.sessionToken) }
            }, main)
        }
        main.post {
            started = runCatching {
                manager.addOnActiveSessionsChangedListener({ add(it) }, listener, main)
                add(manager.getActiveSessions(listener))
            }.isSuccess
        }
    }

    private val seen = HashMap<String, Long>()

    private fun heard(context: Context, pkg: String, said: Long, now: Long) {
        // The same moment told again says nothing new.
        if (said <= 0 || seen.put(pkg, said) == said) return
        val late = behind(said, now)
        if (late != late(context, pkg)) prefs(context).edit().putLong("late:$pkg", late).apply()
    }

    fun late(context: Context, pkg: String): Long = prefs(context).getLong("late:$pkg", 0)

    private fun prefs(context: Context) = context.getSharedPreferences("tvf_clocks", Context.MODE_PRIVATE)

    companion object {
        /** A change takes a moment to arrive; only more than that means another clock. */
        fun behind(said: Long, now: Long): Long = (now - said).let { if (it in -5_000..5_000) 0 else it }
    }
}

/** Turns the TV off after a while. Lives only as long as the app does; a restart of the TV forgets it. */
object SleepTimer {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var at = 0L
    private val off = Runnable {
        at = 0
        Standby.sleep()
    }

    /** Seconds left, or 0 when no timer runs. */
    fun left(): Long = if (at == 0L) 0 else ((at - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)

    fun set(minutes: Int) {
        main.removeCallbacks(off)
        if (minutes <= 0) {
            at = 0
            return
        }
        at = SystemClock.elapsedRealtime() + minutes * 60_000L
        main.postDelayed(off, minutes * 60_000L)
    }
}
