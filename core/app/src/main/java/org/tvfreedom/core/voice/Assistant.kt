package org.tvfreedom.core.voice

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the assistant heard and what it says back. [error] is in its own words. */
data class Answer(val heard: String = "", val say: String = "", val error: String? = null)

/**
 * The owner's assistant: one utterance goes out as a WAV, its words and the
 * answer come back. One plain request, so the app needs no socket library.
 *
 * Its address and key are the owner's, set from a paired phone and kept in
 * this app's private storage on the TV. Nothing is built in, so a copy of
 * the app carries nobody's assistant, and nothing is sent until both are set.
 */
object Assistant {
    private const val PREFS = "tvf_assistant"
    @Volatile private var url = ""
    @Volatile private var token = ""
    @Volatile private var loaded = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Reads what the owner set. Cheap to call again. */
    fun load(context: Context) {
        if (loaded) return
        val sp = prefs(context)
        url = sp.getString("url", "").orEmpty()
        token = sp.getString("token", "").orEmpty()
        loaded = true
    }

    /** The address in use, to show back to the owner. The key is never shown again. */
    fun address(context: Context): String {
        load(context)
        return url
    }

    /** A blank [newToken] keeps the key already set, so the address can be corrected by itself. */
    fun set(context: Context, newUrl: String, newToken: String) {
        load(context)
        url = newUrl.trimEnd('/')
        if (newToken.isNotBlank()) token = newToken
        prefs(context).edit().putString("url", url).putString("token", token).apply()
    }

    fun clear(context: Context) {
        url = ""
        token = ""
        loaded = true
        prefs(context).edit().clear().apply()
    }

    val ready get() = url.isNotBlank() && token.isNotBlank()

    /** Blocking: call it off the main thread. */
    fun ask(pcm: ShortArray, count: Int, rate: Int = MicCapture.SAMPLE_RATE): Answer = runCatching {
        val c = URL("$url/tv/turn").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 5_000
            c.readTimeout = 180_000 // a turn that looks things up takes a while
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "audio/wav")
            c.outputStream.use { it.write(wav(pcm, count, rate)) }
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            val o = runCatching { JSONObject(body) }.getOrNull() ?: return@runCatching Answer(error = "The assistant answered $code")
            Answer(o.optString("heard"), o.optString("say"), o.optString("error").takeIf { it.isNotBlank() && it != "null" })
        } finally {
            c.disconnect()
        }
    }.getOrElse { Answer(error = "Could not reach the assistant (${it.javaClass.simpleName})") }

    /** 16-bit mono PCM with the 44-byte header every speech service reads. */
    fun wav(pcm: ShortArray, count: Int, rate: Int): ByteArray {
        val data = count * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        // Brought up to a normal speaking level: the set's mic records far too quietly for speech-to-text.
        var peak = 1
        for (i in 0 until count) peak = maxOf(peak, kotlin.math.abs(pcm[i].toInt()))
        val gain = (20000.0 / peak).coerceIn(1.0, 60.0)
        for (i in 0 until count) b.putShort((pcm[i] * gain).toInt().coerceIn(-32768, 32767).toShort())
        return b.array()
    }
}
