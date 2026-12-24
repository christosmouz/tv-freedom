package org.tvfreedom.phone.tv

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

/** The TV said no, and said why, in words for people. */
class Refused(message: String) : Exception(message)

/**
 * The few things this app asks of a TV with tv-freedom by itself. All the rest is asked by the TV's own page, see
 * web/PageView.kt. Every call waits for the TV, so none belongs on the main thread. One that gets no answer throws an
 * [IOException].
 */
class Door(private val waitMs: Int = 4_000) {
    enum class Proof {
        YES,
        /** It is another TV, or it has forgotten this phone. */
        NO,
        /** A tv-freedom from before it could prove anything. */
        CANNOT_SAY,
    }

    private class Answer(val status: Int, val bytes: ByteArray, val cookie: String?) {
        val json: JSONObject by lazy { runCatching { JSONObject(String(bytes)) }.getOrDefault(JSONObject()) }
    }

    private fun ask(at: String, path: String, key: PhoneKey? = null, half: String? = key?.half, wait: Int = waitMs, body: ((HttpURLConnection) -> Unit)? = null): Answer {
        val page = Address.page(at) ?: throw IOException("Not an address at home")
        val c = URL(page + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            c.connectTimeout = wait
            c.readTimeout = wait
            c.instanceFollowRedirects = false
            c.useCaches = false
            if (half != null) c.setRequestProperty("X-Tvf-Page", half)
            if (key != null) c.setRequestProperty("Cookie", "tvf=${key.key}")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("X-Tvf", "1")
                body(c)
            }
            val status = c.responseCode
            val bytes = (if (status < 400) c.inputStream else c.errorStream)?.use { it.readNBytesUpTo(MOST) } ?: ByteArray(0)
            val cookie = c.headerFields.entries.firstOrNull { it.key.equals("Set-Cookie", true) }?.value?.firstNotNullOfOrNull { COOKIE.find(it)?.groupValues?.get(1) }
            return Answer(status, bytes, cookie)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        } finally {
            c.disconnect()
        }
    }

    private fun InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < most) { val n = read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
        return out.toByteArray()
    }

    private fun text(o: JSONObject): (HttpURLConnection) -> Unit = { c ->
        val bytes = o.toString().toByteArray()
        c.setRequestProperty("Content-Type", "application/json")
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use { it.write(bytes) }
    }

    /** Whether a tv-freedom answers at [at]. */
    fun there(at: String): Boolean = Address.page(at) != null &&
        runCatching { ask(at, "/api/state", wait = 1_200).run { status == 401 && json.optString("error") == "pair" } }.getOrDefault(false)

    /** With the code on the TV, or the pass a paired page gave. */
    fun pair(at: String, code: String? = null, pass: String? = null): PhoneKey {
        val half = PhoneKey.word()
        val said = ask(at, "/api/pair", half = half, body = text(if (pass != null) JSONObject().put("pass", pass) else JSONObject().put("code", code)))
        if (said.status != 200) throw Refused(said.json.optString("error").ifEmpty { "The TV did not take that" })
        return PhoneKey(said.cookie ?: throw Refused("The TV did not take that"), half)
    }

    /** Asked before the key goes to an address, because another device may have that address by now. */
    fun proves(at: String, key: PhoneKey): Proof {
        val once = PhoneKey.word()
        val said = ask(at, "/api/proof?id=${key.asks}&n=$once")
        return when {
            said.status == 200 -> if (said.json.optString("proof") == key.proof(once)) Proof.YES else Proof.NO
            said.status == 401 && said.json.optString("error") == "pair" -> Proof.CANNOT_SAY
            else -> Proof.NO
        }
    }

    fun send(at: String, key: PhoneKey, path: String, o: JSONObject) {
        val said = ask(at, path, key, body = text(o))
        if (said.status != 200) throw Refused(said.json.optString("error").ifEmpty { "The TV did not take that" })
    }

    /** What the TV calls itself. */
    fun name(at: String, key: PhoneKey): String? = ask(at, "/api/state", key).json.optString("name").ifBlank { null }

    /** The name and the picture of an app on the TV. */
    fun app(at: String, key: PhoneKey, id: String): Pair<String, ByteArray?>? {
        val apps = ask(at, "/api/state", key).json.optJSONArray("apps") ?: JSONArray()
        val name = (0 until apps.length()).map(apps::getJSONObject).firstOrNull { it.optString("id") == id }?.optString("name") ?: return null
        val picture = runCatching { ask(at, "/api/icon?id=" + java.net.URLEncoder.encode(id, "UTF-8"), key) }.getOrNull()?.takeIf { it.status == 200 }?.bytes
        return name to picture
    }

    /** Sends a photo or a video. [sent] hears how much of it has gone, from 0 to 100. */
    fun show(at: String, key: PhoneKey, type: String, size: Long, from: InputStream, sent: (Int) -> Unit) {
        val said = ask(at, "/api/show", key, wait = 30_000) { c ->
            c.setRequestProperty("Content-Type", type)
            c.setFixedLengthStreamingMode(size)
            c.outputStream.use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (done < size) {
                    val n = from.read(buffer, 0, minOf(buffer.size.toLong(), size - done).toInt())
                    if (n < 0) throw IOException("It ended early")
                    out.write(buffer, 0, n)
                    done += n
                    sent((done * 100 / size).toInt())
                }
            }
        }
        if (said.status != 200) throw Refused(said.json.optString("error").ifEmpty { "The TV did not take it" })
    }

    private companion object {
        const val MOST = 4 * 1024 * 1024
        val COOKIE = Regex("^tvf=([0-9a-f]{32,128})(;|$)")
    }
}
