package org.tvfreedom.core.voice

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** What the assistant heard and what it says back. [error] is in its own words. [audio] is a WAV in its own voice, when it sent one. */
class Answer(val heard: String = "", val say: String = "", val error: String? = null, val audio: ByteArray? = null)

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
    private const val MAX_REPLY = 6 * 1024 * 1024
    private const val PARTS = "application/x-ndjson"
    @Volatile private var url = ""
    @Volatile private var token = ""
    @Volatile private var loaded = false

    /** What the owner calls it, for the phone remote. Empty when they gave no name. */
    @Volatile var name = ""
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Reads what the owner set. Cheap to call again. */
    fun load(context: Context) {
        if (loaded) return
        val sp = prefs(context)
        url = sp.getString("url", "").orEmpty()
        token = sp.getString("token", "").orEmpty()
        name = sp.getString("name", "").orEmpty()
        loaded = true
    }

    /** The address in use, for the TV itself. It is never sent to a phone. */
    fun address(context: Context): String {
        load(context)
        return url
    }

    /** Whether something listens where the assistant is said to be. Blocking, for two seconds at most. Nothing is sent. */
    fun answers(): Boolean = ready && runCatching {
        val at = URL(url)
        Socket().use { it.connect(InetSocketAddress(at.host.trim('[', ']'), if (at.port > 0) at.port else at.defaultPort), 2_000) }
    }.isSuccess

    /** A blank [newUrl] or [newToken] keeps the one already set. Neither is shown again. */
    fun set(context: Context, newUrl: String, newToken: String) {
        load(context)
        if (newUrl.isNotBlank()) url = newUrl.trimEnd('/')
        if (newToken.isNotBlank()) token = newToken
        prefs(context).edit().putString("url", url).putString("token", token).apply()
    }

    fun rename(context: Context, newName: String) {
        load(context)
        name = newName.filterNot { it.isISOControl() }.trim().take(24)
        prefs(context).edit().putString("name", name).apply()
    }

    fun clear(context: Context) {
        name = ""
        url = ""
        token = ""
        loaded = true
        prefs(context).edit().clear().apply()
    }

    val ready get() = url.isNotBlank() && token.isNotBlank()

    /**
     * Blocking: call it off the main thread. The assistant may send the reply spoken as well, and may send it in parts
     * as they are ready: [part] gets each one, with only what is new in it. The whole answer without its sound is returned.
     */
    fun ask(pcm: ShortArray, count: Int, opened: (HttpURLConnection) -> Unit, part: (Answer) -> Unit): Answer =
        turn("audio/wav", wav(pcm, count, MicCapture.SAMPLE_RATE), true, opened, part).second

    /** The same with a recording that is a WAV file already. [opened] gets the line to the assistant, to hang up on it. */
    fun ask(wav: ByteArray, voice: Boolean, opened: (HttpURLConnection) -> Unit): Answer = turn("audio/wav", wav, voice, opened).second

    /** The same with typed words. Not every assistant takes them. */
    fun ask(text: String, voice: Boolean, opened: (HttpURLConnection) -> Unit): Answer {
        val question = JSONObject().put("text", text)
        if (voice) question.put("voice", true)
        val (code, answer) = turn("application/json", question.toString().toByteArray(), voice, opened)
        val refused = code == 415 || (code in listOf(400, 422, 501) && answer.error == noAnswer(code))
        val silent = code in 200..299 && answer.error == null && answer.say.isBlank() && answer.heard.isBlank()
        return if (refused || silent) Answer(error = "This assistant did not take typed words. It may only take voice, from the microphone button on the TV's remote") else answer
    }

    /** One JSON object on each line. What was heard comes first, then the words, then the sound of each sentence. */
    internal fun readParts(input: InputStream, part: (Answer) -> Unit): Answer {
        var whole = Answer()
        var size = 0
        val lines = input.bufferedReader()
        while (true) {
            val line = lines.readLine() ?: break
            size += line.length
            if (size > MAX_REPLY) break
            val o = runCatching { JSONObject(line) }.getOrNull() ?: continue
            val p = Answer(o.words("heard"), o.words("say"), o.words("error").ifBlank { null }, o.sound())
            whole = Answer(p.heard.ifBlank { whole.heard }, p.say.ifBlank { whole.say }, p.error ?: whole.error)
            part(p)
        }
        return whole
    }

    private fun noAnswer(code: Int) = "The assistant answered $code"

    private fun JSONObject.words(key: String) = if (isNull(key)) "" else optString(key)

    /** The spoken reply, or null when there is none that can be played. */
    private fun JSONObject.sound(): ByteArray? = words("audio").takeIf { it.isNotEmpty() }
        ?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
        ?.takeIf { it.size > 44 && String(it, 0, 4, Charsets.US_ASCII) == "RIFF" && String(it, 8, 4, Charsets.US_ASCII) == "WAVE" }

    /** One turn: the assistant's HTTP status, or 0 when it was not reached, and its answer. */
    private fun turn(type: String, body: ByteArray, voice: Boolean, opened: (HttpURLConnection) -> Unit, part: ((Answer) -> Unit)? = null): Pair<Int, Answer> = runCatching {
        val c = URL("$url/tv/turn").openConnection() as HttpURLConnection
        try {
            opened(c)
            c.requestMethod = "POST"
            c.connectTimeout = 5_000
            c.readTimeout = 180_000 // a turn that looks things up takes a while
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", type)
            if (voice && type == "audio/wav") c.setRequestProperty("X-Voice", "1")
            if (part != null) c.setRequestProperty("Accept", "$PARTS, application/json")
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            if (part != null && code in 200..299 && c.contentType.orEmpty().startsWith(PARTS)) {
                return@runCatching code to c.inputStream.use { readParts(it, part) }
            }
            val reply = (if (code in 200..299) c.inputStream else c.errorStream)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_REPLY) return@runCatching code to Answer(error = "The assistant's answer was too large")
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }.orEmpty()
            val o = runCatching { JSONObject(reply) }.getOrNull() ?: return@runCatching code to Answer(error = noAnswer(code))
            val answer = Answer(o.words("heard"), o.words("say"), o.words("error").ifBlank { null }, if (voice) o.sound() else null)
            part?.invoke(answer)
            code to answer
        } finally {
            c.disconnect()
        }
    }.getOrElse { 0 to Answer(error = "Could not reach the assistant (${it.javaClass.simpleName})") }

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

/**
 * Questions asked from paired phones, one at a time for each. The answer waits
 * here until the phone comes for it, so a phone that locks or loses the network
 * in the meantime misses nothing. Kept in memory only.
 */
object PhoneQuestions {
    private class Question(val id: Long) {
        @Volatile var answer: Answer? = null
        @Volatile var line: HttpURLConnection? = null
        @Volatile var stopped = false
    }

    private val asked = HashMap<String, Question>()
    private var ids = System.currentTimeMillis()

    /** Asks in the background. The question's number, or null while this phone's last one is still being answered. */
    @Synchronized
    fun ask(phone: String, work: (opened: (HttpURLConnection) -> Unit) -> Answer): Long? {
        if (asked[phone]?.let { it.answer == null } == true) return null
        val q = Question(++ids)
        asked[phone] = q
        thread(isDaemon = true, name = "tvf-ask") {
            q.answer = work { line ->
                q.line = line
                check(!q.stopped)
            }
            if (q.answer?.audio != null) {
                Thread.sleep(120_000)
                drop(q)
            }
        }
        return q.id
    }

    /** Stops waiting. What the assistant already started doing, it may still finish. */
    @Synchronized
    fun stop(phone: String) {
        val q = asked.remove(phone) ?: return
        q.stopped = true
        q.line?.let { line -> thread(isDaemon = true) { runCatching { line.disconnect() } } }
    }

    @Synchronized
    fun state(phone: String): JSONObject {
        val q = asked[phone] ?: return JSONObject()
        val o = JSONObject().put("id", q.id)
        val a = q.answer ?: return o.put("waiting", true)
        return o.put("heard", a.heard).put("say", a.say).put("error", a.error ?: "").put("audio", a.audio != null)
    }

    /** The spoken reply. Handed out once, then forgotten; forgotten after two minutes too when nobody comes for it. */
    @Synchronized
    fun audio(phone: String): ByteArray? {
        val q = asked[phone] ?: return null
        return q.answer?.audio.also { drop(q) }
    }

    @Synchronized
    private fun drop(q: Question) {
        q.answer = q.answer?.let { Answer(it.heard, it.say, it.error) }
    }
}
