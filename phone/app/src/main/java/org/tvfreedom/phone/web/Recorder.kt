package org.tvfreedom.phone.web

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Listens while a finger holds the button. Nothing is kept: what was heard goes to [done] and nowhere else. */
class Recorder(private val done: (ByteArray?) -> Unit) {
    @Volatile private var on = true
    @Volatile private var wanted = true

    @SuppressLint("MissingPermission") // asked for before this is made
    fun start() = thread(name = "microphone") {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(least, RATE)) }
            .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: return@thread done(null)
        val sound = ByteArrayOutputStream()
        try {
            mic.startRecording()
            val buffer = ByteArray(3200)
            while (on && sound.size() < LONGEST) {
                val n = mic.read(buffer, 0, buffer.size)
                if (n <= 0) break
                sound.write(buffer, 0, n)
            }
        } catch (e: IllegalStateException) {
            // Another app has the microphone.
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
        if (wanted) done(sound.toByteArray().takeIf { it.isNotEmpty() }?.let(::wav))
    }

    /** The finger has lifted. */
    fun stop() { on = false }

    /** Never mind what was said. */
    fun drop() { wanted = false; on = false }

    companion object {
        const val RATE = 16_000
        private const val LONGEST = 30 * RATE * 2

        /** 16 kHz, one channel, 16 bits, a quiet voice made louder: the same as the page makes where it has a microphone. */
        fun wav(sound: ByteArray): ByteArray {
            val from = ByteBuffer.wrap(sound).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            var peak = 1
            for (i in 0 until from.limit()) peak = max(peak, abs(from[i].toInt()))
            val louder = min(10f, .6f * 32767 / peak)
            val size = from.limit() * 2
            val out = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            out.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
            for (i in 0 until from.limit()) out.putShort((from[i] * louder).toInt().coerceIn(-32768, 32767).toShort())
            return out.array()
        }
    }
}
