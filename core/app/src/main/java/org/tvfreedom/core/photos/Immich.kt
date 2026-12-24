package org.tvfreedom.core.photos

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.tvfreedom.core.store.Address
import org.tvfreedom.core.store.Fetch
import org.tvfreedom.core.store.Problem
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException

/** An album on the owner's server. */
internal data class Album(val id: String, val name: String, val count: Int)

/** One photo on the server: how to ask for it, and the words that go with it. */
internal data class Shot(val id: String, val caption: String)

/** Which photos to show. */
internal enum class Pick { All, Favorites, Albums }

/** One Immich server, spoken to with the owner's key. Everything here blocks: call it off the main thread. */
internal class ImmichServer(val address: String, private val key: String, private val connectMs: Int = 6_000, private val readMs: Int = 15_000) {
    /** Major and minor. The way to ask for photos changed in 3.2. */
    fun version(): Pair<Int, Int> = parse(call("/server/version", withKey = false)) { text ->
        JSONObject(text).let { it.getInt("major") to it.getInt("minor") }
    }

    fun isImmich(): Boolean = runCatching { JSONObject(call("/server/ping", withKey = false).text()).optString("res") == "pong" }
        .getOrElse { if (it is Unreachable) throw it else false }

    fun albums(): List<Album> = parse(call("/albums", needs = "album.read")) { text ->
        val list = JSONArray(text)
        (0 until list.length()).map { list.getJSONObject(it) }.map { Album(it.getString("id"), it.optString("albumName"), it.optInt("assetCount")) }
    }

    /** Photos picked by the server at random. */
    fun random(version: Pair<Int, Int>, size: Int, pick: Pick, albums: List<String>): List<Shot> {
        if (pick == Pick.Albums && albums.isEmpty()) return emptyList()
        return bodies(version, size, pick, albums)
            .flatMap { shots(call("/search/random", body = it.toString(), needs = "asset.read").text()) }
            .distinctBy { it.id }.shuffled().take(size)
    }

    /** A photo at about the size of a screen, already the right way up. */
    fun picture(id: String): ByteArray = call("/assets/$id/thumbnail?size=preview", needs = "asset.view", max = MAX_PICTURE)

    private fun call(path: String, body: String? = null, withKey: Boolean = true, needs: String = "", max: Int = MAX_LIST): ByteArray {
        val c = URL("$address/api$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            // The key goes to the address the owner typed and nowhere else.
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "tv-freedom")
            c.setRequestProperty("Accept", if (max == MAX_PICTURE) "image/*" else "application/json")
            if (withKey) c.setRequestProperty("x-api-key", key)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            when (val code = c.responseCode) {
                200, 201 -> return c.inputStream.use { Fetch.limited(it, max) } ?: throw Problem("The server sent more than the TV can hold")
                401 -> throw Problem("Immich did not accept the key. Check that all of it is there, or make a new one")
                403 -> throw Problem("The key is not allowed to do this. In Immich, give it the permission $needs")
                in 300..399 -> throw Problem("The server sent the TV to another address. Type the address Immich itself has")
                400, 422 -> throw Problem("This Immich did not understand the TV. It may be too old: update it and try again")
                404 -> throw Problem("Something answered at that address, but it is not Immich")
                else -> throw Problem("Immich answered with an error ($code). Try again in a moment")
            }
        } catch (e: Problem) {
            throw e
        } catch (e: SSLException) {
            throw Problem("The TV does not trust the certificate at that address. Use the http:// address on your home network, or a certificate from a known issuer")
        } catch (e: UnknownHostException) {
            throw Unreachable("There is nothing with that name. Check the address")
        } catch (e: IOException) {
            throw Unreachable("Nothing answered at that address. Check that the server is on and that the TV is on the same network")
        } finally {
            c.disconnect()
        }
    }

    private fun <T> parse(bytes: ByteArray, read: (String) -> T): T = try {
        read(bytes.text())
    } catch (e: JSONException) {
        throw Problem("Something answered at that address, but it is not Immich")
    }

    private fun ByteArray.text() = String(this, Charsets.UTF_8)

    /** The server could not be reached at all, as opposed to saying no. */
    class Unreachable(message: String) : IOException(message)

    companion object {
        private const val MAX_LIST = 4 * 1024 * 1024
        private const val MAX_PICTURE = 12 * 1024 * 1024
        const val PORT = 2283

        /**
         * What to send to ask for photos. Immich 3.2 brought a new form and refuses a request that mixes the two.
         * Before it, several albums in one request meant photos that are in all of them at once, so each gets its own.
         */
        fun bodies(version: Pair<Int, Int>, size: Int, pick: Pick, albums: List<String>): List<JSONObject> {
            val (major, minor) = version
            if (major > 3 || (major == 3 && minor >= 2)) {
                fun eq(value: Any) = JSONObject().put("eq", value)
                val filter = JSONObject().put("type", eq("IMAGE")).put("visibility", eq("timeline"))
                if (pick == Pick.Favorites) filter.put("isFavorite", eq(true))
                if (pick == Pick.Albums) filter.put("albumIds", JSONObject().put("any", JSONArray(albums)))
                return listOf(JSONObject().put("size", size).put("withExif", true).put("filter", filter))
            }
            fun plain() = JSONObject().put("size", size).put("type", "IMAGE").put("visibility", "timeline").put("withExif", true)
            return when (pick) {
                Pick.All -> listOf(plain())
                Pick.Favorites -> listOf(plain().put("isFavorite", true))
                Pick.Albums -> albums.map { plain().put("albumIds", JSONArray(listOf(it))) }
            }
        }

        fun shots(json: String, locale: Locale = Locale.getDefault()): List<Shot> = try {
            val list = JSONArray(json)
            (0 until list.length()).map { list.getJSONObject(it) }.filter { it.optString("type", "IMAGE") == "IMAGE" }.map { a ->
                val exif = a.optJSONObject("exifInfo")
                val place = listOf("city", "country").firstNotNullOfOrNull { k -> exif?.takeIf { !it.isNull(k) }?.optString(k)?.takeIf(String::isNotBlank) }
                Shot(a.getString("id"), caption(place, a.optString("localDateTime"), locale))
            }
        } catch (e: JSONException) {
            throw Problem("Immich sent an answer the TV could not read")
        }

        /** "Nafplio, 14 July 2024", or as much of it as is known. The server's time is the wall clock where the photo was taken. */
        fun caption(place: String?, localTime: String, locale: Locale): String {
            val utc = TimeZone.getTimeZone("UTC")
            val day = runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc; isLenient = false }.parse(localTime.take(10)) }.getOrNull()
            val date = day?.let { SimpleDateFormat("d MMMM yyyy", locale).apply { timeZone = utc }.format(it) }
            return listOfNotNull(place, date).joinToString(", ")
        }

        /** The addresses worth trying for what was typed, best first: as typed, then with Immich's usual port. */
        fun addresses(typed: String): List<String> {
            val text = typed.trim()
            val bare = "://" !in text
            val host = text.substringAfter("://").substringBefore('/').substringBefore(':')
            // A private network between the owner's own devices is encrypted by itself, so plain http is fine there.
            val tunnel = Regex("""100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d+\.\d+""").matches(host)
            val uri = Address.web(if (bare && tunnel) "http://$text" else text, anyHttp = tunnel)
            val base = "${uri.scheme}://${uri.host}"
            return when {
                uri.port > 0 -> listOf("$base:${uri.port}")
                uri.scheme == "http" -> listOf("$base:$PORT", base)
                else -> listOf(base)
            }
        }

        /** Tries the address and every permission the screensaver needs. Throws, in plain words, at the first thing that is wrong. */
        fun connect(typed: String, key: String, make: (String) -> ImmichServer = { ImmichServer(it, key) }): Connected {
            if (key.isBlank()) throw Problem("Type the key too. Immich makes one under Account settings, API keys")
            if (key.any { it.code !in 33..126 }) throw Problem("That key has characters no Immich key has. Copy it again")
            var last: Exception? = null
            for (address in addresses(typed)) {
                val server = make(address)
                try {
                    if (!server.isImmich()) throw Problem("Something answered at that address, but it is not Immich")
                } catch (e: IOException) {
                    last = last ?: e
                    continue
                }
                val version = server.version()
                val albums = server.albums()
                val first = server.random(version, 1, Pick.All, emptyList()).firstOrNull()
                if (first != null) server.picture(first.id)
                return Connected(address, albums, empty = first == null)
            }
            throw last!!
        }
    }

    class Connected(val address: String, val albums: List<Album>, val empty: Boolean)
}

/**
 * The owner's Immich, as they set it up. The address and the key stay in this
 * app's private storage on the TV, like the assistant's. The key is never
 * shown again and never logged.
 */
internal object Immich {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("tvf_immich", Context.MODE_PRIVATE)

    fun address(context: Context): String = prefs(context).getString("url", "").orEmpty()

    fun ready(context: Context) = prefs(context).let { !it.getString("url", "").isNullOrBlank() && !it.getString("key", "").isNullOrBlank() }

    fun server(context: Context): ImmichServer? = prefs(context).let {
        if (ready(context)) ImmichServer(it.getString("url", "")!!, it.getString("key", "")!!) else null
    }

    fun set(context: Context, address: String, key: String) {
        prefs(context).edit().putString("url", address).putString("key", key).apply()
        PhotoCache(context).clear()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        PhotoCache(context).clear()
    }

    fun pick(context: Context): Pick = prefs(context).getString("pick", null)?.let { n -> Pick.entries.firstOrNull { it.name == n } } ?: Pick.All

    fun albums(context: Context): Set<String> = prefs(context).getStringSet("albums", emptySet()).orEmpty().toSet()

    /** What was kept for the last choice may not belong to this one, so it goes. */
    fun choose(context: Context, pick: Pick, albums: Set<String>) {
        prefs(context).edit().putString("pick", pick.name).putStringSet("albums", albums).apply()
        PhotoCache(context).clear()
    }
}
