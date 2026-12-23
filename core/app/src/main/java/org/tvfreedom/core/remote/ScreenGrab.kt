package org.tvfreedom.core.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Takes pictures of the TV's screen for the phone remote.
 *
 * Like [Injector], this is not run inside the app. Android lets no ordinary
 * app look at another app's screen without a prompt each time; the debugging
 * shell may. The app starts this from its debugging link and tells it what to
 * send, one line at a time:
 *
 * `v <width> <kbps>` films the screen as H.264 (see [ScreenFilm]), `v 0` stops.
 * `k` asks for a full picture in the film, for a phone that just joined.
 * `j <width> <quality>` sends a JPEG each time the screen changed, `j 0` stops.
 * `s <width> <quality>` takes a single JPEG.
 * `p` says somebody is still watching, `q` quits.
 *
 * What comes back is packets, laid out as [ScreenPacket] describes. It stops
 * by itself when it has heard nothing for a while, so it never outlives the
 * phone that was looking.
 *
 * Films an app marks as protected come out black. That is the app's doing
 * and nothing here works around it.
 */
class ScreenGrab {
    companion object {
        private const val QUIET = 15_000L // stop after this long without a word from the app
        private const val PACE = 66L // at least this long between two JPEGs

        private val out = FileOutputStream(FileDescriptor.out)
        private var slow = false
        @Volatile private var heard = SystemClock.uptimeMillis()
        @Volatile private var film: ScreenFilm? = null
        @Volatile private var pictures = 0 to 0 // width and quality of the JPEGs being sent, or zeros

        @JvmStatic
        fun main(args: Array<String>) {
            slow = args.firstOrNull() == "slow"
            @Suppress("DEPRECATION") Looper.prepareMainLooper()
            send(ScreenPacket.READY, 0, ByteArray(0))
            thread(isDaemon = true) {
                while (SystemClock.uptimeMillis() - heard < QUIET) Thread.sleep(1_000)
                quit()
            }
            thread(isDaemon = true) { sendPictures() }
            val input = System.`in`.bufferedReader()
            while (true) {
                val parts = (input.readLine() ?: break).split(' ')
                heard = SystemClock.uptimeMillis()
                val width = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val how = parts.getOrNull(2)?.toIntOrNull() ?: 0
                when (parts[0]) {
                    "q" -> break
                    "k" -> film?.refresh()
                    "v" -> film(width, how)
                    "j" -> pictures = if (width == 0) 0 to 0 else width.coerceIn(160, 1920) to how.coerceIn(20, 95)
                    "s" -> send(ScreenPacket.SINGLE, ScreenPacket.WHOLE, jpeg(width.coerceIn(160, 1920), how.coerceIn(20, 95)) ?: ByteArray(0))
                }
            }
            quit()
        }

        private fun quit(): Nothing {
            runCatching { film?.stop() }
            exitProcess(0)
        }

        private fun film(width: Int, kbps: Int) {
            val now = film
            if (now != null && now.width == width && now.running) return now.rate(kbps)
            now?.stop()
            film = if (width == 0) null else ScreenFilm(width.coerceIn(160, 1920) and 1.inv(), kbps, size(), ::send).also { it.start() }
        }

        /** Writes one packet. When the app reads slowly this waits, and the pictures in between are never made. */
        @Synchronized
        private fun send(type: Char, flags: Int, body: ByteArray) {
            try {
                out.write(ScreenPacket.pack(type, flags, 0, SystemClock.uptimeMillis(), body))
            } catch (e: IOException) {
                exitProcess(0) // nobody is reading any more
            }
        }

        private fun sendPictures() {
            var before = 0
            var sent = 0 to 0
            while (true) {
                val want = pictures
                if (want.first == 0) {
                    sent = want
                    Thread.sleep(50)
                    continue
                }
                val started = SystemClock.uptimeMillis()
                try {
                    val shot = picture(want.first)
                    if (shot != null) {
                        val sum = sum(shot)
                        if (sum != before || want != sent) {
                            send(ScreenPacket.PICTURE, ScreenPacket.WHOLE, pack(shot, want.second))
                            before = sum
                            sent = want
                        }
                        shot.recycle()
                    }
                } catch (e: Exception) {
                    System.err.println("grab failed: $e")
                    Thread.sleep(500)
                }
                Thread.sleep((PACE - (SystemClock.uptimeMillis() - started)).coerceAtLeast(5))
            }
        }

        /** A number that changes when the picture does, so a still screen costs the network nothing. */
        private fun sum(image: Bitmap): Int {
            val pixels = ByteBuffer.allocate(image.byteCount)
            image.copyPixelsToBuffer(pixels)
            return pixels.array().contentHashCode()
        }

        private fun jpeg(width: Int, quality: Int): ByteArray? = try {
            picture(width)?.let { shot -> pack(shot, quality).also { shot.recycle() } }
        } catch (e: Throwable) {
            System.err.println("grab failed: $e")
            null
        }

        private fun pack(image: Bitmap, quality: Int): ByteArray {
            val bytes = ByteArrayOutputStream(64 * 1024)
            image.compress(Bitmap.CompressFormat.JPEG, quality, bytes)
            return bytes.toByteArray()
        }

        private fun picture(width: Int): Bitmap? {
            val shot = (if (slow) null else runCatching { direct(width) }.getOrNull()) ?: command() ?: return null
            // A picture straight from the screen lives in graphics memory; it has to be copied out before it can be packed.
            val plain = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false).also { shot.recycle() } ?: return null else shot
            if (plain.width <= width) return plain
            val height = (plain.height.toLong() * width / plain.width).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(plain, width, height, true).also { if (it !== plain) plain.recycle() }
        }

        /** Android 12 and 13: asks the display for a picture already scaled down, which is quick. */
        private fun direct(width: Int): Bitmap? {
            if (Build.VERSION.SDK_INT !in 31..33) return null
            val control = Class.forName("android.view.SurfaceControl")
            val token = control.getMethod("getInternalDisplayToken").invoke(null) as IBinder? ?: return null
            val (w, h) = size()
            val builder = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs\$Builder")
            val b = builder.getConstructor(IBinder::class.java).newInstance(token)
            builder.getMethod("setSize", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(b, width, (h.toLong() * width / w).toInt())
            val args = builder.getMethod("build").invoke(b)
            val buffer = control.getMethod("captureDisplay", Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs")).invoke(null, args) ?: return null
            return buffer.javaClass.getMethod("asBitmap").invoke(buffer) as Bitmap?
        }

        private fun size(): Pair<Int, Int> = runCatching {
            val global = Class.forName("android.hardware.display.DisplayManagerGlobal")
            val info = global.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(global.getMethod("getInstance").invoke(null), 0)
            val w = info.javaClass.getField("logicalWidth").getInt(info)
            val h = info.javaClass.getField("logicalHeight").getInt(info)
            if (w > 0 && h > 0) w to h else 1920 to 1080
        }.getOrDefault(1920 to 1080)

        /** Every other Android: the system's own screenshot command. Slower, and always there. */
        private fun command(): Bitmap? {
            val p = Runtime.getRuntime().exec(arrayOf("screencap", "-p"))
            val image = p.inputStream.use { BitmapFactory.decodeStream(it) }
            p.waitFor()
            return image
        }
    }
}
