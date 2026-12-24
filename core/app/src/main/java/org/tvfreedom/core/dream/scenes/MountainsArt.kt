package org.tvfreedom.core.dream.scenes

import android.graphics.Canvas
import android.graphics.RectF
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.Tone
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.hex
import org.tvfreedom.core.dream.mix
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Eight ridges, one behind the other, with mist moving between them. */
internal class MountainsArt : Art() {
    // night, dawn, day, dusk, cloudy, rain, closed over at night
    private val top = Tone(0x1A2858, 0x6D8FB5, 0x4A8ACB, 0x5F7FB4, 0x8296AA, 0x64788C, 0x28365E)
    private val upper = Tone(0x3A4E92, 0xD9B7A6, 0x9CC8E8, 0xDDA392, 0xAFBDC8, 0x8C9DAB, 0x43547F)
    private val low = Tone(0x6F7FBA, 0xF6D6AE, 0xD6E9F2, 0xFBC58C, 0xCED7DD, 0xAAB6BF, 0x6474A0)
    private val far = Tone(0x5E70AE, 0xE2BEAC, 0xA9C6DA, 0xE0AC98, 0xAAB8C4, 0x8697A6, 0x54648F)
    private val near = Tone(0x1C2A5A, 0x203448, 0x1F4A66, 0x2B2F50, 0x34495C, 0x26394C, 0x1C2A4C)
    private val mist = Tone(0x8090CA, 0xF8DCC0, 0xE4F0F6, 0xF8CFA8, 0xD8E0E6, 0xB4C0CA, 0x7484AE)

    private inner class Look(val light: Light) {
        val open = 1 - light.grey
        val sky = fill().apply {
            shader = down(0f, h, intArrayOf(top.at(light), upper.at(light), low.at(light), low.at(light)), floatArrayOf(0f, 0.35f, 0.55f, 1f))
        }
        val ridges = Array(RIDGES) { l ->
            val t = l / 7f
            val b = 285f + l * 56
            val color = mix(far.at(light), near.at(light), t.pow(0.85f))
            val haze = mist.at(light)
            val thick = 0.35f * light.fog
            fill().apply {
                shader = down(
                    (b - 60) * u, (b + 130) * u,
                    intArrayOf(
                        color,
                        mix(color, haze, (0.62f * (1 - t * 0.75f) + thick).coerceAtMost(0.92f)),
                        mix(color, haze, (0.7f * (1 - t * 0.8f) + thick).coerceAtMost(0.94f)),
                    ),
                    floatArrayOf(0f, 0.75f, 1f),
                )
            }
        }
        val haze = fill().apply { color = mist.at(light) }
        val shade = fill().apply { shader = down(480 * u, h, intArrayOf(hex(0x142232).alpha(0f), hex(0x142232).alpha(0.45f)), floatArrayOf(0f, 1f)) }
        val sun = if (open > 0.01f && light.sun > -7) {
            SunDisc(27 * u, 470 * u, hex(0xFFFAF0), hex(0xFFF0CD), mix(hex(0xFFE1B4), hex(0xFFF6DC), light.day), open)
        } else null
        val wide = fill().apply { color = mix(hex(0xFFE9C4), hex(0xFFF6DC), light.day).alpha(0.95f * open * (1 - light.night) * (1 - 0.4f * light.day)) }
        val moon = if (open > 0.01f && light.dark > 0.01f && light.moon > 0) MoonDisc(46 * u, light.phase, open * light.dark) else null
    }

    private val u get() = w / 1300f
    private lateinit var crests: Array<Crest>
    private lateinit var stars: Stars
    private lateinit var falling: Falling
    @Volatile private var look: Look? = null
    private val box = RectF()

    override fun prepare(width: Int, height: Int) {
        super.prepare(width, height)
        crests = Array(RIDGES) { l ->
            val b = 285f + l * 56
            val tall = 130 + 30 * sin(l * 2f) + l * 4
            Crest(-SPARE * u, w + SPARE * u) { px ->
                val x = px / u
                val r = abs(Noise.at(x / (330 - l * 18) + l * 19.3f, 7) - 0.5f) * 2
                (b + tall * 0.35f - tall * (1 - r) * 0.85f + Noise.at(x / 14 + l * 9, 3) * (if (l > 4) 13 else 5)) * u
            }
        }
        stars = Stars(w, h, 0.42f, 90)
        falling = Falling(w, h)
    }

    override fun relight(light: Light) {
        look = Look(light)
    }

    private fun height(degrees: Float) = if (degrees < 0) (0.43f - degrees * 0.02f) * h else (0.43f - 0.33f * (degrees / 70f).pow(0.8f)) * h

    override fun draw(c: Canvas, t: Double) {
        val l = look ?: return
        c.drawRect(0f, 0f, w, 0.75f * h, l.sky)
        stars.draw(c, t, l.light.dark * l.open)
        l.moon?.draw(c, (0.36f + 0.44f * l.light.moonAcross.coerceIn(0f, 1f)) * w, height(l.light.moon) - 40 * u)
        l.sun?.let { sun ->
            val x = (0.48f + 0.22f * l.light.sunAcross.coerceIn(0f, 1f)) * w + sway(t, 240.0) * 10 * u
            val y = height(l.light.sun)
            box.set(x - 620 * u, y - 620 * u, x + 620 * u, y + 620 * u)
            c.drawBitmap(Glow.picture, null, box, l.wide)
            sun.draw(c, x, y)
        }
        for (i in 0 until RIDGES) {
            // Only as far down as the next ridge can leave open. What is behind it is never painted.
            val floor = if (i == RIDGES - 1) h else minOf(h, (285 + i * 56 + 250) * u)
            crests[i].draw(c, l.ridges[i], sway(t, 400.0 + i * 23, i * 0.13) * (4 + 2 * i) * u, floor)
            if (i < RIDGES - 1) mist(c, l, i, t)
        }
        c.drawRect(0f, 480 * u, w, h, l.shade)
        falling.draw(c, t, l.light)
    }

    private fun mist(c: Canvas, l: Look, i: Int, t: Double) {
        val y = (285 + i * 56 + 62) * u
        val tall = (52 + 40 * l.light.fog) * u
        val x = (0.5f + 0.42f * sway(t, 150.0 + 31 * i, i * 0.37)) * w
        l.haze.alpha = ((0.30f - i * 0.025f + 0.35f * l.light.fog) * 255).toInt()
        box.set(x - 560 * u, y - tall, x + 560 * u, y + tall)
        c.drawBitmap(Glow.picture, null, box, l.haze)
    }

    private companion object {
        const val RIDGES = 8
        /** How far past each side a ridge reaches, so it can sway. */
        const val SPARE = 24
    }
}
