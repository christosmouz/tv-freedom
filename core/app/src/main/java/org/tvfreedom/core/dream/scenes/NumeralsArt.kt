package org.tvfreedom.core.dream.scenes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.content.res.ResourcesCompat
import org.tvfreedom.core.R
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.Tone
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.smooth
import kotlin.math.min

/** The time in numbers as large as the screen, over colours that flow into each other. */
internal class NumeralsArt(private val context: Context) : Art() {
    // night, dawn, day, dusk. The colours follow the hour only: grey ones would take away what this scene is.
    private val ground = Tone(0x3A3F9A, 0xD8647A, 0xE4603C, 0xD4524E, 0xE4603C, 0xE4603C, 0x3A3F9A)
    private val one = Tone(0x5F8BE0, 0xFFB98A, 0xFFB35C, 0xFFA05A, 0xFFB35C, 0xFFB35C, 0x5F8BE0)
    private val two = Tone(0x7A3A9C, 0x8A4AA0, 0xB23A78, 0x8C3488, 0xB23A78, 0xB23A78, 0x7A3A9C)
    private val three = Tone(0x5C54C4, 0xFF8C78, 0xFF7A59, 0xF26A62, 0xFF7A59, 0xFF7A59, 0x5C54C4)
    private val ink = Tone(0xE6E4FF, 0xFFF3E4, 0xFFF3E4, 0xFFF0E0, 0xFFF3E4, 0xFFF3E4, 0xE6E4FF)

    private inner class Look(val light: Light) {
        val ground = this@NumeralsArt.ground.at(light)
        val one = fill().apply { color = this@NumeralsArt.one.at(light) }
        val two = fill().apply { color = this@NumeralsArt.two.at(light) }
        val three = fill().apply { color = this@NumeralsArt.three.at(light).alpha(0.7f) }
        val ink = this@NumeralsArt.ink.at(light)
    }

    /** The digits as a mask, with exactly the room they take on screen. */
    private class Digits(val text: String, val narrow: Boolean, val picture: Bitmap, val width: Float, val height: Float)

    private class Shown(val now: Digits, val before: Digits?, val at: Double)

    @Volatile private var look: Look? = null
    @Volatile private var shown: Shown? = null
    @Volatile private var clock = 0.0
    private val paint = fill()
    private val box = RectF()
    private val soft = blob()

    /** Call off the main thread. [time] is digits only, hours then minutes. [narrow] leaves room below for what is playing. */
    fun show(time: String, narrow: Boolean) {
        val last = shown
        if (last?.now?.text == time && last.now.narrow == narrow) return
        shown = Shown(render(time, narrow), last?.now, clock)
    }

    private fun render(time: String, narrow: Boolean): Digits {
        val type = ResourcesCompat.getFont(context, R.font.inter_bold)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = type
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.MITER
            letterSpacing = -0.055f
        }
        val hours = time.dropLast(2)
        val minutes = time.takeLast(2)
        val a = Rect()
        val b = Rect()
        fun measure(size: Float): Float {
            p.textSize = size
            p.strokeWidth = size * 0.014f // a touch heavier than the boldest cut of the font
            p.getTextBounds(hours, 0, hours.length, a)
            p.getTextBounds(minutes, 0, minutes.length, b)
            return a.width() + b.width() + size * GAP + p.strokeWidth * 2
        }
        // As large as fits between the margins the drift needs, and no larger than the drawing.
        val most = (if (narrow) 0.40f else 0.49f) * w
        val room = w * (1 - 2 * (SIDE + DRIFT_X))
        val size = min(most, room / measure(1000f) * 1000f)
        val width = measure(size)
        val top = min(a.top, b.top)
        val bottom = maxOf(a.bottom, b.bottom)
        val edge = p.strokeWidth
        // The numbers are soft-edged at this size anyway; past this they only take memory.
        val k = min(1f, 1600f / width)
        val picture = mask((width * k).toInt() + 2, ((bottom - top + edge * 2) * k).toInt() + 2)
        Canvas(picture).apply {
            scale(k, k)
            drawText(hours, edge - a.left, edge - top, p)
            drawText(minutes, edge + a.width() + size * GAP - b.left, edge - top, p)
        }
        return Digits(time, narrow, picture, picture.width / k, picture.height / k)
    }

    override fun relight(light: Light) {
        look = Look(light)
    }

    override fun draw(c: Canvas, t: Double) {
        clock = t
        val l = look ?: return
        c.drawColor(l.ground)
        blob(c, l.one, -0.18f, -0.40f, sway(t, 64.0, -0.25))
        blob(c, l.three, 0.30f, 0.20f, sway(t, 76.0, 0.1))
        blob(c, l.two, 0.48f, 0.42f, sway(t, 84.0, -0.25))
        val s = shown ?: return
        val f = smooth(((t - s.at) / FADE).toFloat())
        s.before?.let { if (f < 1f) digits(c, l, it, 1 - f, t) }
        digits(c, l, s.now, if (s.before == null) 1f else f, t)
    }

    private fun digits(c: Canvas, l: Look, d: Digits, strength: Float, t: Double) {
        val x = (w - d.width) / 2 + sway(t, PERIOD_X) * DRIFT_X * w
        val middle = if (d.narrow) 0.36f else 0.475f
        val y = middle * h - d.height / 2 + sway(t, PERIOD_Y) * DRIFT_Y * h
        paint.color = l.ink.alpha(strength)
        box.set(x, y, x + d.width, y + d.height)
        c.drawBitmap(d.picture, null, box, paint)
    }

    private fun blob(c: Canvas, p: Paint, x: Float, y: Float, move: Float) {
        val m = 0.5f + 0.5f * move
        val d = 0.72f * w * (1 + 0.15f * m)
        // The soft rim reaches past the disc by the width of the blur.
        val rim = 0.21f * w
        val cx = x * w + 0.36f * w + 0.18f * 0.72f * w * m
        val cy = y * h + 0.36f * w + 0.12f * 0.72f * w * m
        val r = d / 2 + rim
        box.set(cx - r, cy - r, cx + r, cy + r)
        c.drawBitmap(soft, null, box, p)
    }

    /** A disc with a wide blur, as the drawing has it. */
    private fun blob(): Bitmap {
        val n = 128
        val bytes = ByteArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val dx = (x + 0.5f) / n * 2 - 1
            val dy = (y + 0.5f) / n * 2 - 1
            val r = kotlin.math.sqrt(dx * dx + dy * dy) * (0.36f + 0.21f)
            bytes[y * n + x] = (edge(r - 0.36f, 0.095f) * smooth((0.57f - r) / 0.12f) * 255).toInt().toByte()
        }
        return mask(n, n).apply { load(bytes) }
    }

    companion object {
        /** Shares of the screen: the margin that is always left, and how far the digits drift. */
        const val SIDE = 0.012f
        const val DRIFT_X = 0.014f
        const val DRIFT_Y = 0.035f
        /** Seconds from one end of the drift to the other and back. */
        const val PERIOD_X = 340.0
        const val PERIOD_Y = 470.0
        private const val GAP = 0.10f
        private const val FADE = 1.2
    }
}
