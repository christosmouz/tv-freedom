package org.tvfreedom.core.dream.scenes

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.alpha
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * A moving picture. Shapes are worked out once as small masks (one byte per
 * pixel) and only coloured and moved while it runs, so a frame allocates
 * nothing and a TV's graphics chip has little more to do than copy pictures.
 *
 * [prepare] and [relight] may take a while and run off the main thread.
 * [relight] puts what it made in place with one write, so [draw] can go on
 * meanwhile with what it had.
 */
internal abstract class Art {
    protected var w = 0f
    protected var h = 0f

    open fun prepare(width: Int, height: Int) {
        w = width.toFloat()
        h = height.toFloat()
    }

    abstract fun relight(light: Light)

    /** [t] is in seconds since the scene started. */
    abstract fun draw(c: Canvas, t: Double)
}

/** Back and forth between -1 and 1, once every [period] seconds. */
internal fun sway(t: Double, period: Double, from: Double = 0.0): Float = sin(2 * PI * (t / period + from)).toFloat()

/** The part of [x] after the point: 0 up to 1, over and over. */
internal fun turn(x: Double): Float = (x - floor(x)).toFloat()

/** Numbers that look random and come out the same every time, so a scene keeps its shapes. */
internal class Dice(private var seed: Long = 7) {
    fun next(): Float {
        seed = seed * 16807 % 2147483647
        return (seed / 2147483647.0).toFloat()
    }

    fun next(from: Float, to: Float) = from + next() * (to - from)
}

/** Smooth noise for ridges. */
internal object Noise {
    private val points = Dice().let { d -> FloatArray(512) { d.next() } }

    private fun one(x: Float): Float {
        val i = floor(x).toInt()
        val f = x - i
        val u = f * f * (3 - 2 * f)
        return points[i and 511] * (1 - u) + points[(i + 1) and 511] * u
    }

    fun at(from: Float, octaves: Int): Float {
        var x = from
        var sum = 0f
        var size = 0.5f
        var total = 0f
        for (k in 0 until octaves) {
            sum += size * one(x + k * 37.1f)
            total += size
            x *= 2.03f
            size *= 0.5f
        }
        return sum / total
    }
}

internal fun fill() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

internal fun down(y0: Float, y1: Float, colors: IntArray, at: FloatArray) = LinearGradient(0f, y0, 0f, y1, colors, at, Shader.TileMode.CLAMP)

internal fun mask(width: Int, height: Int): Bitmap = Bitmap.createBitmap(max(1, width), max(1, height), Bitmap.Config.ALPHA_8)

/** Puts one byte per pixel into a mask, whatever its rows are padded to. */
internal fun Bitmap.load(bytes: ByteArray) {
    val row = rowBytes
    if (row == width) {
        copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return
    }
    val padded = ByteArray(row * height)
    for (y in 0 until height) bytes.copyInto(padded, y * row, y * width, (y + 1) * width)
    copyPixelsFromBuffer(ByteBuffer.wrap(padded))
}

/** The top edge of a hill, a ridge or the like, from [x0] to [x1] in pixels, with everything under it solid. */
internal class Crest(private val x0: Float, x1: Float, edge: (Float) -> Float) {
    private val picture: Bitmap
    private val top: Int
    private val right: Float
    private val under: Float

    init {
        val n = (x1 - x0).toInt()
        val ys = FloatArray(n + 1) { edge(x0 + it) }
        top = floor(ys.min()).toInt() - 1
        val height = (ys.max() - top).toInt() + 3
        val bytes = ByteArray(n * height)
        for (x in 0 until n) {
            val y = (ys[x] + ys[x + 1]) / 2 - top
            val steep = max(1f, abs(ys[x + 1] - ys[x]))
            for (r in max(0, (y - steep - 1).toInt()) until height) {
                bytes[r * n + x] = ((((r + 0.5f - y) / steep + 0.5f).coerceIn(0f, 1f)) * 255).toInt().toByte()
            }
        }
        picture = mask(n, height).apply { load(bytes) }
        right = x0 + n
        under = (top + height).toFloat()
    }

    /** Filled with [paint] down to [bottom], moved [dx] to the side. */
    fun draw(c: Canvas, paint: Paint, dx: Float, bottom: Float) {
        c.drawBitmap(picture, x0 + dx, top.toFloat(), paint)
        if (bottom > under) c.drawRect(x0 + dx, under, right + dx, bottom, paint)
    }
}

/** A round, soft spot of light, drawn at any size and colour. */
internal object Glow {
    private const val SIZE = 128
    val picture: Bitmap by lazy {
        val bytes = ByteArray(SIZE * SIZE)
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            val dx = (x + 0.5f) / SIZE * 2 - 1
            val dy = (y + 0.5f) / SIZE * 2 - 1
            bytes[y * SIZE + x] = (smooth(1 - kotlin.math.sqrt(dx * dx + dy * dy)) * 255).toInt().toByte()
        }
        mask(SIZE, SIZE).apply { load(bytes) }
    }

    private fun smooth(v: Float) = org.tvfreedom.core.dream.smooth(v)
}

/** How much of a blurred edge shows at [d] past it, for a blur of [soft]. */
internal fun edge(d: Float, soft: Float): Float {
    val z = d / soft
    // A close match to the bell curve's running total.
    return 1f / (1f + exp(1.702f * z))
}

/** The sun: a disc in a wide halo. Sizes are in pixels. */
internal class SunDisc(private val radius: Float, private val reach: Float, disc: Int, near: Int, far: Int, strength: Float) {
    private val face = fill().apply { color = disc.alpha(strength) }
    private val halo = fill().apply {
        val steps = 14
        val at = FloatArray(steps) { it / (steps - 1f) }
        val colors = IntArray(steps) { i ->
            val d = at[i] * reach
            val a = 0.75f * edge(d - radius * 1.6f, radius * 0.6f)
            val b = 0.45f * edge(d - radius * 2.9f, radius * 1.4f)
            // Fades out fully before the picture of it ends.
            org.tvfreedom.core.dream.mix(far, near, a / (a + b + 0.001f)).alpha((a + b * (1 - a)) * (1 - at[i] * at[i]) * strength)
        }
        shader = RadialGradient(0f, 0f, reach, colors, at, Shader.TileMode.CLAMP)
    }

    fun draw(c: Canvas, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        c.drawRect(-reach, -reach, reach, reach, halo)
        c.drawCircle(0f, 0f, radius, face)
        c.restore()
    }
}

/** The moon with the part of it lit that is lit tonight. */
internal class MoonDisc(private val radius: Float, phase: Float, strength: Float) {
    private val lit = Path()
    private val face = fill().apply { color = 0xFFFFF8E4.toInt().alpha(strength) }
    private val shine = (0.5f - 0.5f * cos(2 * PI * phase).toFloat())
    private val halo = fill().apply { color = 0xFFFFF8E4.toInt().alpha(strength * (0.12f + 0.3f * shine)) }
    private val box = RectF(-radius * 2.6f, -radius * 2.6f, radius * 2.6f, radius * 2.6f)
    private val lean = if (phase < 0.5f) 24f else -24f

    init {
        // A new moon keeps a hair of light, so there is still a moon to see.
        val turn = cos(2 * PI * phase).toFloat().coerceIn(-1f, 0.94f)
        val rx = radius * abs(turn)
        lit.arcTo(RectF(-radius, -radius, radius, radius), -90f, 180f, true)
        lit.arcTo(RectF(-rx, -radius, rx, radius), 90f, if (turn > 0) -180f else 180f)
        lit.close()
        // Growing, the light is on the right. Shrinking, on the left.
        if (phase > 0.5f) lit.transform(android.graphics.Matrix().apply { setScale(-1f, 1f) })
    }

    fun draw(c: Canvas, x: Float, y: Float) {
        c.save()
        c.translate(x, y)
        c.drawBitmap(Glow.picture, null, box, halo)
        c.rotate(lean)
        c.drawPath(lit, face)
        c.restore()
    }
}

/** Rain or snow in front of a scene, as much of it as the light says. */
internal class Falling(private val w: Float, private val h: Float) {
    private val u = w / 672f
    private val dice = Dice(4)
    private val n = 110
    private val left = FloatArray(n) { dice.next() * 1.04f }
    private val start = FloatArray(n) { dice.next() }
    private val time = FloatArray(n) { dice.next(0.55f, 1.05f) }
    private val tall = FloatArray(n) { dice.next(26f, 66f) }
    private val solid = FloatArray(n) { dice.next(0.15f, 0.65f) }
    private val streak = mask(1, 64).apply { load(ByteArray(64) { (it * 4).toByte() }) }
    private val paint = fill().apply { color = 0xFFFFFFFF.toInt() }
    private val box = RectF()

    fun draw(c: Canvas, t: Double, light: Light) {
        if (light.rain > 0.01f) {
            for (i in 0 until (n * light.rain).toInt()) {
                val y = -0.12f * h + turn(t / time[i] + start[i]) * 560 * u
                val x = left[i] * w
                paint.alpha = (solid[i] * 255).toInt()
                box.set(x, y, x + 1.5f * u, y + tall[i] * u)
                c.drawBitmap(streak, null, box, paint)
            }
        }
        if (light.snow > 0.01f) for (i in 0 until (n * light.snow).toInt()) {
            val r = (tall[i] - 16) * 0.075f * u
            // The large flakes are near, so they pass quicker.
            val y = -0.05f * h + turn(t / (30 - tall[i] * 0.28) + start[i]) * 1.1f * h
            val x = left[i] * w + sway(t, 7.0 + 6 * time[i], start[i].toDouble()) * 14 * u
            paint.alpha = (minOf(1f, solid[i] + 0.35f) * 255).toInt()
            box.set(x - r, y - r, x + r, y + r)
            c.drawBitmap(Glow.picture, null, box, paint)
        }
    }
}

/** A blurred cloud, coloured when it is drawn. Its box is [BOX_W] by [BOX_H] in the drawing's own units. */
internal object CloudShape {
    const val BOX_W = 290f
    const val BOX_H = 184f

    val picture: Bitmap by lazy {
        val out = mask(BOX_W.toInt(), BOX_H.toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            maskFilter = BlurMaskFilter(21.6f, BlurMaskFilter.Blur.NORMAL)
        }
        val shape = Path().apply {
            addRoundRect(RectF(40f, 80f, 250f, 144f), 32f, 32f, Path.Direction.CW)
            op(Path().apply { addCircle(134f, 90f, 50f, Path.Direction.CW) }, Path.Op.UNION)
        }
        Canvas(out).drawPath(shape, paint)
        out
    }
}

/** Points in the night sky that come and go a little. Sizes and places are parts of the picture. */
internal class Stars(private val w: Float, private val h: Float, private val low: Float, private val n: Int = 120) {
    private val u = w / 672f
    private val dice = Dice(11)
    private val x = FloatArray(n) { dice.next() * w }
    private val y = FloatArray(n) { dice.next() * low * h }
    private val r = FloatArray(n) { dice.next(0.5f, 1.7f) * u }
    private val start = FloatArray(n) { dice.next() }
    private val paint = fill().apply { color = 0xFFFFFFFF.toInt() }

    fun draw(c: Canvas, t: Double, strength: Float) {
        if (strength <= 0.01f) return
        for (i in 0 until n) {
            paint.alpha = ((0.62f + 0.38f * sway(t, 4.0 + 3 * start[i], start[i].toDouble())) * strength * 255).toInt()
            c.drawCircle(x[i], y[i], r[i], paint)
        }
    }
}
