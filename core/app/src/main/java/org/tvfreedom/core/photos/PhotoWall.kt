package org.tvfreedom.core.photos

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.delay

private const val FADE_S = 2.2
/** Longer than any photo stays, so the movement never comes to a stop. */
private const val MOVE_S = 34.0

/** Shows [photo], moving slowly, and fades over from the one before it. */
@Composable
internal fun PhotoWall(photo: Photo, seconds: State<Double>, onCovered: () -> Unit) {
    val wall = remember { Wall() }
    wall.show(photo, seconds)
    LaunchedEffect(photo) {
        delay((FADE_S * 1000).toLong() + 200)
        onCovered()
        wall.settle()
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = seconds.value
        drawIntoCanvas { wall.draw(it.nativeCanvas, size.width, size.height, t) }
    }
}

private class Wall {
    private class Hung(val photo: Photo, val at: Double, val forward: Boolean)

    private var now: Hung? = null
    private var before: Hung? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.DITHER_FLAG)
    private var shadeFor = 0f
    private val box = RectF()

    fun show(photo: Photo, seconds: State<Double>) {
        val last = now
        if (last?.photo === photo) return
        before = last
        now = Hung(photo, androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { seconds.value }, last?.forward != true)
    }

    /** The fade is over: let go of the photo before. */
    fun settle() {
        before = null
    }

    fun draw(c: android.graphics.Canvas, w: Float, h: Float, t: Double) {
        val top = now ?: return
        val f = ((t - top.at) / FADE_S).toFloat().coerceIn(0f, 1f)
        if (f < 1f) before?.let { hang(c, it, w, h, t, 1f) }
        hang(c, top, w, h, t, f * f * (3 - 2 * f))
        // The words stand at the bottom, so it is a little darker there.
        if (shadeFor != h) {
            shade.shader = LinearGradient(0f, h * 0.59f, 0f, h, 0x00282428, 0x8C282428.toInt(), Shader.TileMode.CLAMP)
            shadeFor = h
        }
        shade.alpha = if (before == null) (f * 255).toInt() else 255
        c.drawRect(0f, h * 0.59f, w, h, shade)
    }

    private fun hang(c: android.graphics.Canvas, p: Hung, w: Float, h: Float, t: Double, strength: Float) {
        paint.alpha = (strength * 255).toInt()
        val way = ((t - p.at) / MOVE_S).toFloat().coerceIn(0f, 1f).let { if (p.forward) it else 1 - it }
        val b = p.photo.picture
        val back = p.photo.backdrop
        if (back != null) {
            box.set(0f, 0f, w, h)
            c.drawBitmap(back, null, box, paint)
            // Whole at its largest, so nothing of it is ever cut off.
            val scale = minOf(w / b.width, h / b.height) * (0.95f + 0.05f * way)
            place(c, b, w / 2, h / 2, scale)
            return
        }
        val scale = maxOf(w / b.width, h / b.height) * (1.03f + 0.05f * way)
        // Whatever does not fit is passed over on the way.
        val spareX = b.width * scale - w
        val spareY = b.height * scale - h
        place(c, b, w / 2 + spareX * 0.45f * (way * 2 - 1), h / 2 + spareY * 0.40f * (way * 2 - 1), scale)
    }

    private fun place(c: android.graphics.Canvas, b: Bitmap, x: Float, y: Float, scale: Float) {
        box.set(x - b.width * scale / 2, y - b.height * scale / 2, x + b.width * scale / 2, y + b.height * scale / 2)
        c.drawBitmap(b, null, box, paint)
    }
}
