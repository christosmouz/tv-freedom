package org.tvfreedom.core.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Live state of one capture, rendered by the voice panel. */
data class CaptureState(
    val phase: Phase = Phase.Starting,
    val level: Float = 0f,
    val routedTo: String? = null,
    val inputs: List<String> = emptyList(),
    val frames: Long = 0,
    val nonZeroFrames: Long = 0,
    val peak: Int = 0,
    val elapsedMs: Long = 0,
    val error: String? = null,
    val blocked: Boolean = false,
) {
    enum class Phase { Starting, Listening, Done, Failed }

    /** Remote mics deliver exact zeros when the system has not routed them to us. */
    val verdict: String
        get() = when {
            blocked -> "The TV's own microphone was about to be used, so nothing was recorded. Voice only works through the remote."
            error != null -> error
            frames == 0L -> "No audio frames reached the app"
            nonZeroFrames == 0L -> "Digital silence: the mic is not routed to this app"
            else -> "Audio is reaching the app (peak $peak)"
        }
}

/**
 * Records 16 kHz mono PCM with the VOICE_RECOGNITION source, the source the
 * Android TV Remote Service injects the remote's mic into. Stops when the
 * speaker does, when [sendNow] says so, after [maxMs], or when the coroutine
 * is cancelled. With no speech it gives up sooner. Every chunk goes to [onPcm] for
 * the assistant backend; [onState] drives the UI.
 *
 * Logs one summary line per capture under the tag "tvf-mic" so a probe run on
 * a new TV can be read with `adb logcat -s tvf-mic`.
 */
object MicCapture {
    const val SAMPLE_RATE = 16_000
    private const val TAG = "tvf-mic"
    private const val NO_SPEECH_MS = 8_000L

    // AudioDeviceInfo.TYPE_ECHO_REFERENCE is a system API; TVs expose it as an input.
    private const val TYPE_ECHO_REFERENCE = 28

    // Bluetooth inputs a voice remote can show up as. REMOTE_SUBMIX is not one:
    // it is a copy of the TV's own audio output, and preferring it breaks capture.
    private val REMOTE_TYPES = setOf(
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    )

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO
    suspend fun run(
        context: Context,
        allowBuiltIn: Boolean = false,
        maxMs: Long = 8_000,
        endAfterQuietMs: Long = 0,
        sendNow: () -> Boolean = { false },
        onPcm: (ShortArray, Int) -> Unit = { _, _ -> },
        onState: (CaptureState) -> Unit,
    ): CaptureState {
        val am = context.getSystemService(AudioManager::class.java)
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS).map(::describe)
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, SAMPLE_RATE / 5 * 2),
            )
        } catch (e: Exception) {
            return fail(inputs, "Could not open the microphone: ${e.message}", onState)
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return fail(inputs, "Microphone unavailable (AudioRecord not initialized)", onState)
        }

        // Prefer a remote / Bluetooth input when the system lists one.
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type in REMOTE_TYPES }
            ?.let { rec.setPreferredDevice(it) }

        var state = CaptureState(phase = CaptureState.Phase.Listening, inputs = inputs)
        onState(state)
        var routeChecked = false
        var lastVoice = -1L // when speech was last heard; -1 until something was said
        // This set's mic is very quiet (a peak near 260 of 32767 in a room with the TV on), so speech is judged
        // against the room, not a fixed level: the quietest tenth of a second so far is the floor.
        var floor = Double.MAX_VALUE
        val buf = ShortArray(SAMPLE_RATE / 10) // 100 ms
        val start = SystemClock.elapsedRealtime()
        try {
            rec.startRecording()
            while (currentCoroutineContext().isActive) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed >= (if (lastVoice >= 0) maxMs else minOf(maxMs, NO_SPEECH_MS))) break
                if (state.frames > 0 && sendNow()) break
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) {
                    state = state.copy(error = readError(n))
                    break
                }
                if (n == 0) continue
                // Privacy gate: nothing leaves this loop until we know where the
                // audio comes from. The TV's own far-field mic is refused.
                if (!routeChecked) {
                    val routed = rec.routedDevice
                    if (routed?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && !allowBuiltIn) {
                        state = state.copy(blocked = true, routedTo = describe(routed))
                        break
                    }
                    routeChecked = true
                }
                onPcm(buf, n)
                var nonZero = 0
                var peak = 0
                var sumSq = 0.0
                for (i in 0 until n) {
                    val v = abs(buf[i].toInt())
                    if (v != 0) nonZero++
                    if (v > peak) peak = v
                    sumSq += v.toDouble() * v
                }
                val rms = sqrt(sumSq / n)
                if (rms > 1.0 && rms < floor) floor = rms
                val voiced = elapsed > 300 && rms > floor * 2.5 + 15.0
                if (voiced) lastVoice = elapsed
                if (endAfterQuietMs > 0 && lastVoice >= 0 && elapsed - lastVoice >= endAfterQuietMs) {
                    onState(state.copy(frames = state.frames + n, nonZeroFrames = state.nonZeroFrames + nonZero, peak = max(state.peak, peak), elapsedMs = elapsed).also { state = it })
                    break
                }
                state = state.copy(
                    level = (rms / (floor * 8.0 + 60.0)).toFloat().coerceIn(0f, 1f),
                    routedTo = rec.routedDevice?.let(::describe) ?: state.routedTo,
                    frames = state.frames + n,
                    nonZeroFrames = state.nonZeroFrames + nonZero,
                    peak = max(state.peak, peak),
                    elapsedMs = elapsed,
                )
                onState(state)
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }

        val failed = state.error != null || state.blocked
        state = state.copy(phase = if (failed) CaptureState.Phase.Failed else CaptureState.Phase.Done, level = 0f)
        onState(state)
        Log.i(
            TAG,
            "capture source=VOICE_RECOGNITION rate=$SAMPLE_RATE routed=${state.routedTo} blocked=${state.blocked} " +
                "frames=${state.frames} nonzero=${state.nonZeroFrames} peak=${state.peak} " +
                "ms=${state.elapsedMs} inputs=${state.inputs} verdict=\"${state.verdict}\"",
        )
        return state
    }

    private fun readError(code: Int): String = when (code) {
        AudioRecord.ERROR_DEAD_OBJECT -> "The microphone stopped responding (error $code)"
        AudioRecord.ERROR_INVALID_OPERATION -> "The microphone was not ready (error $code)"
        else -> "The microphone returned an error ($code)"
    }

    private fun fail(inputs: List<String>, msg: String, onState: (CaptureState) -> Unit): CaptureState {
        val s = CaptureState(phase = CaptureState.Phase.Failed, inputs = inputs, error = msg)
        onState(s)
        Log.w(TAG, "capture failed: $msg inputs=$inputs")
        return s
    }

    fun describe(d: AudioDeviceInfo): String {
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "built-in mic"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "remote submix"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
            TYPE_ECHO_REFERENCE -> "echo reference"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
            else -> "type ${d.type}"
        }
        val name = d.productName?.toString()?.takeIf { it.isNotBlank() }
        val addr = d.address?.takeIf { it.isNotBlank() }
        return listOfNotNull(type, name, addr?.let { "@$it" }).joinToString(" ")
    }
}
