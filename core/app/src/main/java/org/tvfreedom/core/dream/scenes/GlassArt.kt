package org.tvfreedom.core.dream.scenes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.hex
import org.tvfreedom.core.dream.mix
import kotlin.math.min

/** City lights out of focus behind a window. The glass is wet only while it rains in the owner's town. */
internal class GlassArt : Art() {
    /** The street behind the glass and the drops on it, for one brightness of the day. */
    private inner class Street(val step: Int) {
        val day = step / STEPS.toFloat()
        val behind: Bitmap = Bitmap.createBitmap(BACK_W, BACK_H, Bitmap.Config.ARGB_8888)
        val drops: Bitmap = Bitmap.createBitmap(min(w.toInt(), 1280), min(h.toInt(), 720), Bitmap.Config.ARGB_8888)
        val large = arrayOfNulls<Bitmap>(RUNS)
        private val pixels = IntArray(BACK_W * BACK_H)
        private val clip = Path()
        private val oval = RectF()
        private val brush = fill()

        init {
            val s = BACK_W / 1300f
            val c = Canvas(behind)
            c.drawRect(
                0f, 0f, BACK_W.toFloat(), BACK_H.toFloat(),
                fill().apply {
                    shader = down(
                        0f, BACK_H.toFloat(),
                        intArrayOf(mix(hex(0x3A5474), hex(0x7F9AB4), day), mix(hex(0x4C648A), hex(0x9DB2C4), day), mix(hex(0x3E4F6C), hex(0x7F94A8), day)),
                        floatArrayOf(0f, 0.6f, 1f),
                    )
                },
            )
            val dice = Dice(21)
            val spot = fill().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
            repeat(68) {
                val y = 250 + (dice.next() + dice.next()) * 0.5f * 430
                val x = dice.next() * 1300
                val r = 16 + dice.next() * 44
                disc(c, x * s, y * s, r * s, LAMPS[(dice.next() * 6).toInt().coerceAtMost(5)], (0.16f + dice.next() * 0.42f) * (1 - 0.45f * day), spot)
            }
            behind.getPixels(pixels, 0, BACK_W, 0, 0, BACK_W, BACK_H)
            val k = drops.width / 1300f
            val on = Canvas(drops)
            val scatter = Dice(5)
            repeat(1500) { small(on, k, scatter.next() * 1300, scatter.next() * 732, 0.9f + scatter.next() * 2.4f) }
            repeat(130) { drop(on, k, scatter.next() * 1300, scatter.next() * 732, 3 + scatter.next() * 6.5f) }
            for (i in 0 until RUNS) {
                val r = size[i]
                val u = w / 1300f
                val side = ((r + 1) * 2.4f * u).toInt()
                val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                val cc = Canvas(b)
                cc.translate(side / 2f - left[i] * u, side / 2f - 420 * u)
                drop(cc, u, left[i], 420f, r)
                large[i] = b
            }
        }

        private fun seen(x: Float, y: Float): Int {
            val s = BACK_W / 1300f
            return pixels[(y * s).toInt().coerceIn(0, BACK_H - 1) * BACK_W + (x * s).toInt().coerceIn(0, BACK_W - 1)]
        }

        /** Too small to see anything in: a speck of the light behind it, dark at the rim. */
        private fun small(c: Canvas, k: Float, x: Float, y: Float, r: Float) {
            brush.shader = null
            brush.color = mix(seen(x, y), hex(0x081224), 0.42f - 0.2f * day)
            oval.set((x - r) * k, (y - r * 1.14f) * k, (x + r) * k, (y + r * 1.14f) * k)
            c.drawOval(oval, brush)
            brush.color = 0x99FFFFFF.toInt()
            c.drawCircle((x - r * 0.3f) * k, (y - r * 0.45f) * k, r * 0.2f * k, brush)
        }

        /** A drop turns what is behind it upside down. */
        private fun drop(c: Canvas, k: Float, x: Float, y: Float, r: Float) {
            val tall = r * 1.14f
            oval.set((x - r) * k, (y - tall) * k, (x + r) * k, (y + tall) * k)
            brush.shader = null
            brush.color = seen(x, y)
            c.drawOval(oval, brush)
            clip.reset()
            clip.addOval(oval, Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            c.translate(x * k, y * k)
            c.scale(-1f, -1f)
            // The street from nine times as far around, so a lamp shows as a bead of light.
            val scale = r * k / (r * 9 * BACK_W / 1300f)
            c.scale(scale, scale * 1.25f)
            c.drawBitmap(behind, -x * BACK_W / 1300f, -y * BACK_W / 1300f, brush)
            c.restore()
            brush.shader = RadialGradient(x * k, y * k, tall * k, hex(0x081224).alpha(0f), hex(0x081224).alpha(0.6f - 0.25f * day), Shader.TileMode.CLAMP)
            c.drawOval(oval, brush)
            brush.shader = null
            brush.color = 0xBFFFFFFF.toInt()
            c.save()
            c.rotate(-28f, (x - r * 0.34f) * k, (y - tall * 0.42f) * k)
            c.drawOval((x - r * 0.54f) * k, (y - tall * 0.42f - r * 0.13f) * k, (x - r * 0.14f) * k, (y - tall * 0.42f + r * 0.13f) * k, brush)
            c.restore()
        }
    }

    private class Look(val light: Light, val street: Street)

    private val placing = Dice(9)
    private val left = FloatArray(RUNS) { placing.next(30f, 1270f) }
    private val size = FloatArray(RUNS) { placing.next(6f, 13f) }
    private val trail = FloatArray(RUNS) { placing.next(120f, 390f) }
    private val time = FloatArray(RUNS) { placing.next(26f, 60f) }
    private val start = FloatArray(RUNS) { placing.next() }
    private val lampX = FloatArray(LIVE) { placing.next() }
    private val lampY = FloatArray(LIVE) { 0.36f + (placing.next() + placing.next()) * 0.27f }
    private val lampR = FloatArray(LIVE) { placing.next(26f, 60f) }
    private val lampC = IntArray(LIVE) { (placing.next() * 6).toInt().coerceAtMost(5) }

    @Volatile private var look: Look? = null
    private val paint = fill()
    private val lamp = fill()
    private val wipe = mask(1, 64).apply { load(ByteArray(64) { (it * 4).toByte() }) }
    private lateinit var disc: Bitmap
    private lateinit var falling: Falling
    private val box = RectF()

    override fun prepare(width: Int, height: Int) {
        super.prepare(width, height)
        disc = mask(96, 96)
        disc(Canvas(disc), 48f, 48f, 44f, 0xFFFFFF, 1f, fill())
        falling = Falling(w, h)
    }

    /** A lamp out of focus: an even disc with a soft rim, a little fainter towards it. */
    private fun disc(c: Canvas, x: Float, y: Float, r: Float, rgb: Int, strength: Float, p: android.graphics.Paint) {
        val full = hex(rgb)
        p.shader = RadialGradient(
            x, y, r * 1.12f,
            intArrayOf(full.alpha(strength), full.alpha(strength * 0.78f), full.alpha(strength * 0.72f), full.alpha(0f)),
            floatArrayOf(0f, 0.6f, 0.8f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawCircle(x, y, r * 1.12f, p)
        p.shader = null
    }

    override fun relight(light: Light) {
        // The street is painted anew only when the day got visibly brighter or darker.
        val step = ((1 - light.night) * STEPS + 0.5f).toInt()
        val now = look?.street?.takeIf { it.step == step } ?: Street(step)
        look = Look(light, now)
    }

    override fun draw(c: Canvas, t: Double) {
        val l = look ?: return
        val s = l.street
        val u = w / 1300f
        // The street sways a little behind the glass, as it does when you move your head.
        val dx = sway(t, 90.0) * 12 * u
        paint.color = 0xFFFFFFFF.toInt()
        box.set(-16 * u + dx, -9 * u, w + 16 * u + dx, h + 9 * u)
        c.drawBitmap(s.behind, null, box, paint)
        for (i in 0 until LIVE) {
            val r = lampR[i] * u
            val x = lampX[i] * w + dx * 1.6f + sway(t, 70.0 + 5 * i, i * 0.21) * 16 * u
            val y = lampY[i] * h
            lamp.color = hex(LAMPS[lampC[i]]).alpha((0.17f + 0.10f * sway(t, 11.0 + i, i * 0.37)) * (1 - 0.4f * s.day))
            box.set(x - r, y - r, x + r, y + r)
            c.drawBitmap(disc, null, box, lamp)
        }
        // A film of light on the glass itself.
        c.drawColor(HAZE)
        if (l.light.snow > 0) falling.draw(c, t, l.light)
        val wet = min(1f, l.light.rain * 2)
        if (wet <= 0.01f) return
        paint.alpha = (wet * 255).toInt()
        box.set(0f, 0f, w, h)
        c.drawBitmap(s.drops, null, box, paint)
        for (i in 0 until RUNS) {
            val round = t / time[i] + start[i]
            val f = turn(round)
            // Drops hold on, let go and hold on again.
            val go = f + 0.035f * sway(round * 5, 1.0)
            val y = (go * 1.25f - 0.12f) * h
            val x = left[i] * u + sway(round * 3, 1.0, i * 0.3) * 1.5f * u
            val r = size[i] * u
            val tail = min(trail[i] * u, (y + 0.12f * h).coerceAtLeast(0f))
            lamp.color = TRAIL
            lamp.alpha = (wet * 0.20f * 255).toInt()
            box.set(x - r * 0.62f, y - tail, x + r * 0.62f, y)
            c.drawBitmap(wipe, null, box, lamp)
            val b = s.large[i] ?: continue
            c.drawBitmap(b, x - b.width / 2f, y - b.height / 2f, paint)
        }
    }

    private companion object {
        const val BACK_W = 480
        const val BACK_H = 270
        const val STEPS = 8
        const val RUNS = 17
        const val LIVE = 22
        const val HAZE = 0x1ABED2EB
        const val TRAIL = 0xFFD2E4FA.toInt()
        val LAMPS = intArrayOf(0xFFB05C, 0xFF7856, 0x78BEFF, 0xFFD696, 0x7EE0C4, 0xFF96AA)
    }
}
