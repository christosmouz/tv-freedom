package org.tvfreedom.core.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** A photo ready to be shown, with a soft picture of its own colours to stand on when it does not fill the screen. */
internal class Photo(val picture: Bitmap, val backdrop: Bitmap?, val caption: String)

/**
 * Hands out one photo after another: from the owner's Immich, and those kept
 * from a phone. When the server does not answer it goes on with what was shown
 * before, and asks again every few minutes.
 */
internal class PhotoFeed(private val context: Context) {
    var photo by mutableStateOf<Photo?>(null)
        private set

    /** True once there was a time with nothing to show, so something else has to be there under the first photo. */
    var empty by mutableStateOf(false)
        private set

    private class Next(val shot: Shot?, val file: File?)

    private val cache = PhotoCache(context)
    private val queue = ArrayDeque<Next>()
    private var askAgainAt = 0L
    private var lastShown = ""

    suspend fun run() = coroutineScope {
        launch {
            delay(PATIENCE_MS)
            if (photo == null) empty = true
        }
        while (true) {
            val next = withContext(Dispatchers.IO) { next() }
            if (next != null) {
                photo = next
                delay(SHOW_MS)
            } else {
                photo = null
                empty = true
                delay(RETRY_MS)
            }
        }
    }

    private fun next(): Photo? {
        if (queue.isEmpty()) fill()
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val name = n.shot?.id ?: n.file!!.name
            // The same photo twice in a row looks like a picture that got stuck.
            if (name == lastShown && queue.isNotEmpty()) continue
            val file = n.file ?: load(n.shot!!) ?: continue
            val photo = runCatching { decode(file, n.shot?.caption ?: KeptPhotos.caption(file)) }.getOrNull() ?: continue
            lastShown = name
            return photo
        }
        return null
    }

    private fun fill() {
        val kept = KeptPhotos.all(context).map { Next(null, it) }
        val server = Immich.server(context)
        val shots = if (server == null) emptyList() else {
            val fresh = if (SystemClock.elapsedRealtime() < askAgainAt) null else try {
                server.random(server.version(), 50, Immich.pick(context), Immich.albums(context).toList())
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                rest(e)
                null
            }
            fresh ?: cache.all()
        }
        queue += (kept + shots.map { Next(it, null) }).shuffled()
    }

    private fun load(shot: Shot): File? {
        cache.file(shot.id)?.let { return it }
        if (SystemClock.elapsedRealtime() < askAgainAt) return null
        return try {
            Immich.server(context)?.let { cache.save(shot, it.picture(shot.id)) }
        } catch (e: IOException) {
            // Gone in the middle of a round: what is left of the round is what the TV already has.
            if (e is ImmichServer.Unreachable) {
                rest(e)
                queue += cache.all().shuffled().map { Next(it, null) }
            }
            null
        }
    }

    private fun rest(e: IOException) {
        Log.w("tvf-photos", "no photos from the server: ${e.javaClass.simpleName}")
        askAgainAt = SystemClock.elapsedRealtime() + ASK_AGAIN_MS
    }

    private companion object {
        const val SHOW_MS = 26_000L
        const val PATIENCE_MS = 3_000L
        const val RETRY_MS = 60_000L
        const val ASK_AGAIN_MS = 3 * 60_000L
    }
}

/** Decodes a photo for the screen. The graphics chip gets the only copy of it, so it takes its memory once. */
internal fun decode(file: File, caption: String): Photo? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val long = maxOf(bounds.outWidth, bounds.outHeight)
    if (long <= 0) return null
    var sample = 1
    while (long / sample > 2200) sample *= 2
    fun read(config: Bitmap.Config) = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = config })
    val picture = runCatching { read(Bitmap.Config.HARDWARE) }.getOrNull() ?: read(Bitmap.Config.ARGB_8888) ?: return null
    val backdrop = if (wide(picture)) null else {
        val small = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(1, long / 100))) })
        small?.let(::soften)
    }
    return Photo(picture, backdrop, caption)
}

/** Wide enough to fill a screen without losing what it is about. Anything else is shown whole. */
internal fun wide(b: Bitmap) = b.width >= b.height * 1.25f

/** The middle of a photo blurred until only its colours are left, and a little darker, for the photo to stand on. */
private fun soften(from: Bitmap): Bitmap {
    val w = 64
    val h = 36
    val slice = (from.width * 9 / 16).coerceIn(1, from.height)
    val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(from, 0, (from.height - slice) / 2, from.width, slice), w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    val line = IntArray(maxOf(w, h))
    fun pass(count: Int, start: Int, step: Int) {
        for (i in 0 until count) {
            var r = 0
            var g = 0
            var b = 0
            for (k in -REACH..REACH) {
                val p = px[start + (i + k).coerceIn(0, count - 1) * step]
                r += p shr 16 and 0xff
                g += p shr 8 and 0xff
                b += p and 0xff
            }
            val n = REACH * 2 + 1
            line[i] = (0xff shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
        }
        for (i in 0 until count) px[start + i * step] = line[i]
    }
    repeat(3) {
        for (y in 0 until h) pass(w, y * w, 1)
        for (x in 0 until w) pass(h, x, w)
    }
    for (i in px.indices) {
        val p = px[i]
        fun part(shift: Int) = ((p shr shift and 0xff) * 0.78f + 10).toInt() shl shift
        px[i] = (0xff shl 24) or part(16) or part(8) or part(0)
    }
    val soft = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    // Once more at a middle size, so the last stretch to the screen shows no grid.
    return Bitmap.createScaledBitmap(soft, w * 5, h * 5, true)
}

private const val REACH = 5
