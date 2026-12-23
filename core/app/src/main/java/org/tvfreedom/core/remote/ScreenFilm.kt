package org.tvfreedom.core.remote

import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import kotlin.concurrent.thread

/**
 * Films the TV's screen with the TV's own video encoder. Runs in the shell,
 * inside [ScreenGrab].
 *
 * The system draws a second, smaller copy of the screen straight into the
 * encoder, so no picture passes through this program until it is H.264. A
 * screen where nothing moves makes no frames at all.
 *
 * An encoder that is given more than it can manage does not drop frames, it
 * lines them up, and the picture gets older and older. So the age of what
 * comes out is watched, and an encoder that lags is started again with less to
 * do: fewer frames a second, then a smaller picture.
 */
internal class ScreenFilm(
    val width: Int,
    @Volatile private var kbps: Int,
    private val screen: Pair<Int, Int>,
    private val send: (Char, Int, ByteArray) -> Unit,
) {
    private val steps = if (width > 640) listOf(width to 30, width to 22, width * 3 / 4 to 30, width * 3 / 4 to 22, width / 2 to 30, width / 2 to 20, width / 2 to 12) else listOf(width to 30, width to 22, width to 15, width to 10)
    private var step = reached[width] ?: 0
    private var wide = 0
    private var high = 0
    private var fps = 0
    @Volatile var running = true
        private set
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var wantedAt = 0L // when somebody asked for a full picture, or 0
    private var worker: Thread? = null

    fun start() {
        worker = thread(name = "tvf-film") {
            var failures = 0
            while (running) {
                val began = SystemClock.uptimeMillis()
                try {
                    film()
                    failures = 0
                } catch (e: Throwable) {
                    System.err.println("filming failed: $e")
                    if (SystemClock.uptimeMillis() - began > 10_000) failures = 0
                    if (running && ++failures >= 3) {
                        running = false
                        send(ScreenPacket.NO_FILM, 0, ByteArray(0))
                    }
                    if (running) Thread.sleep(200)
                }
            }
        }
    }

    fun stop() {
        running = false
        worker?.join(1_000)
    }

    fun rate(kbps: Int) {
        if (kbps == this.kbps) return
        this.kbps = kbps
        tell(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, kbps * 1000)
    }

    /** The next frame will be one that needs none before it. */
    fun refresh() {
        if (wantedAt == 0L) wantedAt = SystemClock.uptimeMillis()
        tell(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    }

    private fun tell(key: String, value: Int) {
        runCatching { codec?.setParameters(Bundle().apply { putInt(key, value) }) }
    }

    /** Films until stopped, or until a full picture is wanted while the screen stands still: a new start always gives one. */
    private fun film() {
        fps = steps[step].second
        wide = steps[step].first and 1.inv()
        high = (screen.second.toLong() * wide / screen.first).toInt() and 1.inv()
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var surface: Surface? = null
        var mirror: AutoCloseable? = null
        try {
            encoder.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = encoder.createInputSurface()
            encoder.start()
            codec = encoder
            wantedAt = 0L
            mirror = mirror(surface)
            val began = SystemClock.uptimeMillis()
            var setup = ByteArray(0)
            var any = false
            var late = 0
            var quickest = Long.MAX_VALUE
            val info = MediaCodec.BufferInfo()
            while (running) {
                val i = encoder.dequeueOutputBuffer(info, 50_000)
                val now = SystemClock.uptimeMillis()
                if (i < 0) {
                    if (!any && now - began > 3_000) throw IllegalStateException("the encoder gave nothing")
                    // The encoder can only answer with its next frame, and a still screen has none.
                    if (any && wantedAt != 0L && now - wantedAt > 200) return
                    continue
                }
                val body = ByteArray(info.size)
                encoder.getOutputBuffer(i)?.apply { position(info.offset) }?.get(body)
                encoder.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    setup = body
                    continue
                }
                if (body.isEmpty()) continue
                // Frames carry the time they were drawn. Only the growth counts: an encoder may take its time and still keep up.
                val age = now - info.presentationTimeUs / 1000
                quickest = minOf(quickest, age)
                late = if (age - quickest > 150) late + 1 else 0
                if (late >= 12 && now - began > 1_500 && step < steps.lastIndex) {
                    reached[width] = ++step
                    System.err.println("the encoder is behind at $wide wide and $fps frames a second")
                    return
                }
                val whole = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (whole) wantedAt = 0L
                any = true
                // A phone can start at any full picture, so each one carries the encoder's settings.
                if (whole) send(ScreenPacket.FILM, ScreenPacket.WHOLE, setup + body) else send(ScreenPacket.FILM, 0, body)
            }
        } finally {
            codec = null
            runCatching { mirror?.close() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { surface?.release() }
        }
    }

    private fun format() = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, wide, high).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setFloat("max-fps-to-encoder", fps.toFloat())
        // Full pictures are large. They are made when a phone needs one, and otherwise rarely.
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 60)
        // Baseline has no frames that wait for later ones, so a player can show each as it arrives.
        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
        setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        // When the screen comes to rest the last frame is sent a few times more, which sharpens it.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
        setInteger(MediaFormat.KEY_LATENCY, 1)
    }

    private fun mirror(surface: Surface): AutoCloseable =
        runCatching { layer(surface) }.getOrElse { first ->
            runCatching { display(surface) }.getOrElse { throw IllegalStateException("no copy of the screen: $first, $it") }
        }

    /** Up to Android 13: a display of our own that shows what the main one shows. */
    private fun layer(surface: Surface): AutoCloseable {
        val control = Class.forName("android.view.SurfaceControl")
        val int = Int::class.javaPrimitiveType
        val token = control.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType).invoke(null, "tvf-remote", false) as IBinder
        val close = AutoCloseable { control.getMethod("destroyDisplay", IBinder::class.java).invoke(null, token) }
        try {
            control.getMethod("openTransaction").invoke(null)
            try {
                control.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(null, token, surface)
                control.getMethod("setDisplayProjection", IBinder::class.java, int, Rect::class.java, Rect::class.java)
                    .invoke(null, token, 0, Rect(0, 0, screen.first, screen.second), Rect(0, 0, wide, high))
                control.getMethod("setDisplayLayerStack", IBinder::class.java, int).invoke(null, token, 0)
            } finally {
                control.getMethod("closeTransaction").invoke(null)
            }
        } catch (e: Throwable) {
            runCatching { close.close() }
            throw e
        }
        return close
    }

    /** Android 14 and later: the same, through the display service. */
    private fun display(surface: Surface): AutoCloseable {
        val int = Int::class.javaPrimitiveType
        val made = Class.forName("android.hardware.display.DisplayManager")
            .getMethod("createVirtualDisplay", String::class.java, int, int, int, Surface::class.java)
            .invoke(null, "tvf-remote", wide, high, 0, surface) as android.hardware.display.VirtualDisplay
        return AutoCloseable { made.release() }
    }

    private companion object {
        /** How far down the steps each width had to go, so it is found out once. */
        val reached = HashMap<Int, Int>()
    }
}
