package org.tvfreedom.core.dream.scenes

import android.graphics.Bitmap
import android.graphics.Canvas
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.hex
import org.tvfreedom.core.dream.mix
import kotlin.math.min
import kotlin.math.sin

/**
 * Slow folds of colour. Each fold is one narrow picture of its edge, its
 * shadow and its sheen, bent along the wave when it is drawn. A moving outline
 * would have to be filled anew on every frame; a bent picture costs nothing.
 */
internal class SilkArt : Art() {
    private val u get() = w / 1300f
    private val folds = arrayOfNulls<Bitmap>(FOLDS)
    private val points = FloatArray((COLS + 1) * 2 * 2)
    private val back = fill()
    private val paint = fill()
    private var shade = 0
    private var above = 0f
    private var tall = 0f

    override fun prepare(width: Int, height: Int) {
        super.prepare(width, height)
        back.shader = down(0f, h, intArrayOf(hex(0xF3B27A), hex(0xE2725F), hex(0x3D63A8)), floatArrayOf(0f, 0.5f, 1f))
        above = SHADOW * u
        tall = above + DEEP * u
        val th = tall.toInt()
        val row = IntArray(TEX_W * th)
        for (l in 0 until FOLDS) {
            val t = l / (FOLDS - 1f)
            val at = (t * 5.99f).toInt()
            val a = hex(COLORS[min(5, at)])
            val b = hex(COLORS[min(5, at + 1)])
            val sheen = hex(0xFFF0E1)
            val stops = intArrayOf(mix(a, sheen, 0.30f), a, mix(a, b, 0.6f), mix(a, sheen, 0.26f), b)
            for (x in 0 until TEX_W) {
                val across = x / (TEX_W - 1f)
                for (y in 0 until th) {
                    val d = y + 0.5f - above // below the edge when positive
                    // The colours run mostly along the fold and lean a little down it.
                    val body = along(stops, (across + d / u * 260 / (1300f * 1300 + 260 * 260)).coerceIn(0f, 1f))
                    val shadow = hex(0x320E3C).alpha(0.42f * edge(-d / u - 16, 28f) * ((above + d) / above * 2).coerceIn(0f, 1f))
                    val line = (1 - kotlin.math.abs(d / u - 1) / 1.3f).coerceIn(0f, 1f) * 0.36f
                    val solid = (d + 0.5f).coerceIn(0f, 1f)
                    val lit = mix(body, hex(0xFFF4E6), line)
                    row[y * TEX_W + x] = if (solid >= 1f) lit else over(lit, solid, shadow)
                }
            }
            folds[l] = Bitmap.createBitmap(TEX_W, th, Bitmap.Config.ARGB_8888).apply { setPixels(row, 0, TEX_W, 0, 0, TEX_W, th) }
        }
    }

    private fun along(stops: IntArray, f: Float): Int {
        var i = 1
        while (i < 4 && f > AT[i]) i++
        return mix(stops[i - 1], stops[i], ((f - AT[i - 1]) / (AT[i] - AT[i - 1])).coerceIn(0f, 1f))
    }

    /** [top], [cover] of the way solid, over a see-through colour. */
    private fun over(top: Int, cover: Float, under: Int): Int {
        if (cover <= 0f) return under
        val a = cover + (under ushr 24) / 255f * (1 - cover)
        return mix(under or (0xff shl 24), top, cover / a).alpha(a)
    }

    override fun relight(light: Light) {
        // Evening takes the brightness down, and a grey day a little of it.
        shade = hex(0x141E50).alpha(0.40f * light.night + 0.10f * light.grey * (1 - light.night))
    }

    override fun draw(c: Canvas, t: Double) {
        c.drawRect(0f, 0f, w, 0.62f * h, back)
        val slow = t / 26
        for (l in 0 until FOLDS) {
            val a = (l * 0.52 + slow).toFloat()
            val b = (1 - l * 0.33 - slow * 0.62).toFloat()
            var i = 0
            for (edge in 0..1) for (k in 0..COLS) {
                val x = k * 1300f / COLS
                val y = -60 + l * 76 + sin(x / 290 + a) * 92 + sin(x / 610 + b) * 120 - x * 0.16f + 110
                points[i++] = x * u
                points[i++] = y * u - above + edge * tall
            }
            c.drawBitmapMesh(folds[l]!!, COLS, 1, points, 0, null, 0, paint)
        }
        if (shade ushr 24 != 0) c.drawColor(shade)
    }

    private companion object {
        const val FOLDS = 11
        const val COLS = 44
        const val TEX_W = 96
        const val SHADOW = 92f
        /** How far below its edge a fold can be seen: at most what the next one leaves open, and the last one to the bottom. */
        const val DEEP = 330f
        val AT = floatArrayOf(0f, 0.35f, 0.62f, 0.8f, 1f)
        val COLORS = intArrayOf(0xFFC478, 0xFA8C5C, 0xE05860, 0x964E96, 0x4660BA, 0x2C8CBE)
    }
}
