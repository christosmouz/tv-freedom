package org.tvfreedom.core.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream

/**
 * Takes pictures of the TV's screen for the phone remote.
 *
 * Like [Injector], this is not run inside the app. Android lets no ordinary
 * app look at another app's screen without a prompt each time; the debugging
 * shell may. The app starts this from its debugging link and asks for one
 * picture at a time.
 *
 * In: `s <width> <quality>` per picture, `q` to quit. Out: "ready" once, then
 * for each request four bytes of length and that many bytes of JPEG. A length
 * of zero means the picture could not be taken.
 *
 * Films an app marks as protected come out black. That is the app's doing
 * and nothing here works around it.
 */
class ScreenGrab {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val slow = args.firstOrNull() == "slow"
            val out = BufferedOutputStream(FileOutputStream(FileDescriptor.out), 1 shl 16)
            out.write("ready\n".toByteArray())
            out.flush()
            val input = System.`in`.bufferedReader()
            while (true) {
                val line = input.readLine() ?: break
                if (line == "q") break
                if (!line.startsWith("s ")) continue
                val parts = line.split(' ')
                val width = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(160, 1920) ?: 640
                val quality = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(20, 95) ?: 55
                val jpeg = try {
                    picture(width, quality, slow)
                } catch (e: Throwable) {
                    System.err.println("grab failed: $e")
                    ByteArray(0)
                }
                val n = jpeg.size
                out.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
                out.write(jpeg)
                out.flush()
            }
        }

        private fun picture(width: Int, quality: Int, slow: Boolean): ByteArray {
            val shot = (if (slow) null else runCatching { direct(width) }.getOrNull()) ?: command() ?: return ByteArray(0)
            // A picture straight from the screen lives in graphics memory; it has to be copied out before it can be packed.
            val plain = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) ?: return ByteArray(0) else shot
            val height = (plain.height.toLong() * width / plain.width).toInt().coerceAtLeast(1)
            val sized = if (plain.width > width) Bitmap.createScaledBitmap(plain, width, height, true) else plain
            val bytes = ByteArrayOutputStream(64 * 1024)
            sized.compress(Bitmap.CompressFormat.JPEG, quality, bytes)
            if (sized !== plain) sized.recycle()
            if (plain !== shot) plain.recycle()
            shot.recycle()
            return bytes.toByteArray()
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
