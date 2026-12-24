package org.tvfreedom.core.dream.scenes

import android.graphics.Canvas
import android.graphics.RectF
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.Tone
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.hex
import org.tvfreedom.core.dream.mix
import kotlin.math.pow

/** What is outside the window: the sun or the moon where it stands now, and the weather of the owner's town. */
internal class SkyArt : Art() {
    // night, dawn, day, dusk, cloudy, rain, closed over at night
    private val top = Tone(0x141F4A, 0x5B83B8, 0x3A7CC2, 0x4F7FB8, 0x7F95A8, 0x5D7388, 0x26345A)
    private val middle = Tone(0x33498C, 0xF0B4A0, 0x8CC0E6, 0xF2A878, 0xAEBCC6, 0x8B9FAE, 0x44557F)
    private val low = Tone(0x6474B0, 0xFFE0B8, 0xCFE7F2, 0xFFDCA3, 0xCBD4DA, 0xA9B7C0, 0x66769C)
    private val cloud = Tone(0x4A5A98, 0xFFD6CC, 0xFFFFFF, 0xFFD9C2, 0xDCE4EA, 0x55687A, 0x33426C)
    private val farHill = Tone(0x1D2B57, 0x6FA283, 0x6AA77D, 0x6AA77D, 0x5F8878, 0x33475C, 0x25355A)
    private val nearHill = Tone(0x111C3D, 0x427F67, 0x3D7D63, 0x3D7D63, 0x3F6A60, 0x1F2F40, 0x182544)

    private inner class Look(val light: Light) {
        val open = 1 - light.grey
        val sky = fill().apply {
            shader = down(0f, h, intArrayOf(top.at(light), middle.at(light), low.at(light)), floatArrayOf(0f, 0.6f, mix(1f, 0.78f, open * (1 - light.night))))
        }
        val clouds = fill().apply { color = cloud.at(light) }
        // Snow lies on the hills while it falls.
        val far = fill().apply { color = mix(farHill.at(light), mix(hex(0x9DB2C8), hex(0x40527F), light.night), light.snow) }
        val near = fill().apply { color = mix(nearHill.at(light), mix(hex(0x7E97B2), hex(0x2B3B66), light.night), light.snow) }
        val sun = if (open > 0.01f && light.sun > -9) {
            SunDisc(46 * u, 300 * u, hex(0xFFF6DA), hex(0xFFECB4), mix(hex(0xFFBE78), hex(0xFFF3D0), light.day), open)
        } else null
        val moon = if (open > 0.01f && light.dark > 0.01f && light.moon > -6) MoonDisc(39 * u, light.phase, open * light.dark) else null

        private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
    }

    private val u get() = w / 672f
    private lateinit var far: Crest
    private lateinit var near: Crest
    private lateinit var stars: Stars
    private lateinit var falling: Falling
    @Volatile private var look: Look? = null
    private val box = RectF()

    override fun prepare(width: Int, height: Int) {
        super.prepare(width, height)
        val s = 0.34f * h / 200
        val start = h - 0.34f * h
        far = Crest(0f, w, curve(floatArrayOf(0f, 90f, 140f, 30f, 250f, 60f, 380f, 96f, 510f, 132f, 640f, 40f, 960f, 84f), start, s))
        near = Crest(0f, w, curve(floatArrayOf(0f, 140f, 200f, 90f, 330f, 150f, 520f, 132f, 710f, 114f, 800f, 100f, 960f, 134f), start, s))
        stars = Stars(w, h, 0.62f)
        falling = Falling(w, h)
    }

    /** Two joined curves, each with two handles, as heights from left to right. */
    private fun curve(p: FloatArray, start: Float, s: Float): (Float) -> Float = { px ->
        val x = (px / w * 960).coerceIn(0f, 960f)
        val i = if (x < p[6]) 0 else 6
        var lo = 0f
        var hi = 1f
        fun at(t: Float, k: Int): Float {
            val m = 1 - t
            return m * m * m * p[i + k] + 3 * m * m * t * p[i + 2 + k] + 3 * m * t * t * p[i + 4 + k] + t * t * t * p[i + 6 + k]
        }
        repeat(18) { val mid = (lo + hi) / 2; if (at(mid, 0) < x) lo = mid else hi = mid }
        start + at((lo + hi) / 2, 1) * s
    }

    override fun relight(light: Light) {
        look = Look(light)
    }

    /** Low in the sky near the hills, high near the top edge. */
    private fun height(degrees: Float) = if (degrees < 0) (0.66f - degrees * 0.022f) * h else (0.66f - 0.5f * (degrees / 70f).pow(0.8f)) * h

    override fun draw(c: Canvas, t: Double) {
        val l = look ?: return
        c.drawRect(0f, 0f, w, h, l.sky)
        stars.draw(c, t, l.light.dark * l.open)
        // Kept to the part of the sky with no words in front of it.
        l.moon?.draw(c, (0.42f + 0.4f * l.light.moonAcross.coerceIn(0f, 1f)) * w + sway(t, 240.0) * 8 * u, height(l.light.moon) + sway(t, 310.0) * 5 * u)
        l.sun?.draw(c, (0.38f + 0.32f * l.light.sunAcross.coerceIn(0f, 1f)) * w + sway(t, 240.0) * 8 * u, height(l.light.sun) + sway(t, 310.0) * 5 * u)
        val few = 0.62f * l.light.cloud * l.open
        if (few > 0.01f) {
            cloud(c, l, 0.08f, 0.14f, 1.1f, sway(t, 180.0, -0.25), few)
            cloud(c, l, 0.58f, 0.30f, 0.8f, sway(t, 220.0, -0.25), few)
        }
        val many = 0.75f * l.light.grey
        if (many > 0.01f) {
            cloud(c, l, -0.06f, -0.14f, 2.1f, sway(t, 120.0, -0.25), many)
            cloud(c, l, 0.38f, -0.18f, 2.6f, sway(t, 160.0, -0.25), many)
            cloud(c, l, 0.68f, -0.08f, 1.9f, sway(t, 140.0, -0.25), many)
        }
        l.far.let { far.draw(c, it, 0f, h) }
        near.draw(c, l.near, 0f, h)
        falling.draw(c, t, l.light)
    }

    private fun cloud(c: Canvas, l: Look, x: Float, y: Float, size: Float, move: Float, strength: Float) {
        val cx = x * w + (105 + 65 + 65 * move) * u
        val cy = y * h + 32 * u
        val rx = CloudShape.BOX_W / 2 * size * u
        val up = 112 * size * u
        box.set(cx - rx, cy - up, cx + rx, cy - up + CloudShape.BOX_H * size * u)
        l.clouds.alpha = (strength * 255).toInt()
        c.drawBitmap(CloudShape.picture, null, box, l.clouds)
    }
}
