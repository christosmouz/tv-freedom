package org.tvfreedom.core.dream.scenes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.Tone
import org.tvfreedom.core.dream.alpha
import org.tvfreedom.core.dream.hex
import org.tvfreedom.core.dream.mix
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Open water to the horizon, with the sun or the moon above it at the height it has, and its light on the waves. */
internal class SeaArt : Art() {
    // night, dawn, day, dusk, cloudy, rain, closed over at night
    private val top = Tone(0x141F4A, 0x5B7FB4, 0x3F86C4, 0x4D6FA5, 0x7F95A8, 0x5D7388, 0x26345A)
    private val upper = Tone(0x2A3E80, 0xC9A3AE, 0x7DB4DC, 0xC08F9B, 0x9CADBA, 0x7D91A1, 0x384873)
    private val lower = Tone(0x4A5C9E, 0xF6BC97, 0xA9D3E6, 0xF5A96C, 0xB9C5CE, 0x98A8B4, 0x50608A)
    private val rim = Tone(0x7080BC, 0xFFDFB0, 0xDFF0EE, 0xFFD28F, 0xCFD8DD, 0xAAB7C0, 0x66769C)
    private val water0 = Tone(0x6070AE, 0xDDB09A, 0x8CC4D6, 0xD99A78, 0xA3B4BF, 0x8496A3, 0x55658F)
    private val water1 = Tone(0x46589A, 0x8E8CA6, 0x4C9BC0, 0x93728A, 0x7C92A3, 0x647A8C, 0x44547E)
    private val water2 = Tone(0x283A74, 0x44648E, 0x2A76A8, 0x3F4F78, 0x54708A, 0x445C74, 0x2D3D66)
    private val water3 = Tone(0x182654, 0x21406A, 0x1C5688, 0x1C2D50, 0x34506A, 0x2A4058, 0x1C2A50)
    private val veil = Tone(0x5A6AA8, 0xFFD0BE, 0xFFFFFF, 0xFFD2AA, 0xE2E8EC, 0xB9C5CE, 0x5C6C96)
    private val crest = Tone(0x8898D0, 0xF6CDB8, 0xD8F0F6, 0xEBAA96, 0xD6E0E6, 0xBAC6CE, 0x7484AE)
    private val trough = Tone(0x101C46, 0x1A3258, 0x124A7C, 0x101C3C, 0x2C465E, 0x22364C, 0x14224A)

    private inner class Look(val light: Light) {
        val open = 1 - light.grey
        val sky = fill().apply { shader = down(0f, hz, intArrayOf(top.at(light), upper.at(light), lower.at(light), rim.at(light)), floatArrayOf(0f, 0.45f, 0.8f, 1f)) }
        val water = fill().apply {
            shader = down(hz, h, intArrayOf(water0.at(light), water1.at(light), water2.at(light), water3.at(light)), floatArrayOf(0f, 0.12f, 0.45f, 1f))
        }
        val veil = fill().apply { color = this@SeaArt.veil.at(light).alpha(min(1f, 0.35f + 0.65f * light.cloud + light.grey) * (1 - 0.3f * light.night)) }
        val crest = fill().apply { color = this@SeaArt.crest.at(light) }
        val trough = fill().apply { color = this@SeaArt.trough.at(light) }

        val sunUp = open * (1 - light.night)
        val sun = if (sunUp > 0.01f) SunDisc(42 * u, 340 * u, hex(0xFFF7DE), hex(0xFFEEBE), mix(hex(0xFFBE6E), hex(0xFFF3D0), light.day), sunUp) else null
        val moonUp = open * light.dark * ((light.moon + 1) / 3).coerceIn(0f, 1f)
        val moon = if (moonUp > 0.01f) MoonDisc(40 * u, light.phase, moonUp) else null

        /** The path of light under whichever of the two is up. */
        val byMoon = light.night > 0.5f
        val path = fill().apply { color = if (byMoon) hex(0xDCE4FF) else mix(hex(0xFFDDA2), hex(0xFFFBEA), light.day) }
        val strength = if (byMoon) 0.10f + 0.75f * moonUp * (0.35f + 0.65f * (1 - kotlin.math.abs(light.phase - 0.5f) * 2)) else 0.10f + 0.9f * sunUp
    }

    private val u get() = w / 1300f
    private val hz get() = 372f / 732f * h
    private lateinit var veils: Array<Bitmap>
    private lateinit var glints: Array<Bitmap>
    private lateinit var crests: Bitmap
    private lateinit var troughs: Bitmap
    private lateinit var stars: Stars
    private lateinit var falling: Falling
    @Volatile private var look: Look? = null
    private val box = RectF()

    override fun prepare(width: Int, height: Int) {
        super.prepare(width, height)
        val dice = Dice()
        // The waves are thin, so they get most of the screen's own sharpness. The clouds are soft and do not need it.
        val mw = min(width, 1300)
        val k = mw / 1300f
        val mh = (360 * k).toInt()
        val paint = fill().apply { color = 0xFFFFFFFF.toInt() }
        veils = Array(2) {
            val cw = min(width, 480)
            val s = cw / 1300f
            mask(cw, (372 * s).toInt()).also { m ->
                val c = Canvas(m)
                repeat(23) {
                    val y = 60 + dice.next() * 250
                    val x = dice.next() * 1300
                    val r = 130 + dice.next() * 380
                    val flat = r * (0.045f + dice.next() * 0.05f)
                    paint.alpha = ((0.1f + 0.28f * dice.next()) * 1.25f * 255).toInt()
                    c.drawBitmap(Glow.picture, null, RectF((x - r) * s, (y - flat) * s, (x + r) * s, (y + flat) * s), paint)
                }
            }
        }
        crests = mask(mw, mh)
        troughs = mask(mw, mh)
        glints = Array(3) { mask(mw, mh) }
        val up = Canvas(crests)
        val dn = Canvas(troughs)
        val lights = Array(3) { Canvas(glints[it]) }
        val dash = RectF()
        var y = 0f
        while (y < 360) {
            val d = y / 360
            repeat((36 + d * 30).toInt()) {
                val x = dice.next() * 1300
                val long = (2 + d * 62) * (0.3f + dice.next())
                val thick = 0.5f + d * 2.1f
                val off = kotlin.math.abs(x - 650) / (32 + d * 135)
                val lit = exp(-off * off) * (0.95f - d * 0.25f)
                dash.set((x - long) * k, (y - thick) * k, (x + long) * k, (y + thick) * k)
                if (dice.next() < lit) {
                    paint.alpha = ((0.4f + dice.next() * 0.6f) * 255).toInt()
                    // Each glint shines in two of the three pictures, so the path never has holes while they take turns.
                    val which = (dice.next() * 3).toInt().coerceAtMost(2)
                    lights[which].drawOval(dash, paint)
                    lights[(which + 1) % 3].drawOval(dash, paint)
                } else if (dice.next() < 0.5f) {
                    paint.alpha = ((0.05f + d * 0.13f) * 1.5f * 255).toInt()
                    dn.drawOval(dash, paint)
                } else {
                    paint.alpha = (0.12f * (1 - d * 0.6f) * 255).toInt()
                    up.drawOval(dash, paint)
                }
            }
            y += 1.6f
        }
        stars = Stars(w, h, 0.46f, 90)
        falling = Falling(w, h)
    }

    override fun relight(light: Light) {
        look = Look(light)
    }

    private fun height(degrees: Float) = if (degrees < 0) hz - degrees * 14 * u else hz - 300 * u * (degrees / 70).pow(0.8f)

    override fun draw(c: Canvas, t: Double) {
        val l = look ?: return
        c.drawRect(0f, 0f, w, hz + 1, l.sky)
        stars.draw(c, t, l.light.dark * l.open)
        box.set(-0.12f * w, 0f, 1.12f * w, hz)
        box.offset(sway(t, 500.0) * 0.1f * w, 0f)
        c.drawBitmap(veils[0], null, box, l.veil)
        val sunX = (0.51f + 0.11f * l.light.sunAcross.coerceIn(0f, 1f)) * w + sway(t, 300.0) * 8 * u
        val moonX = (0.51f + 0.11f * l.light.moonAcross.coerceIn(0f, 1f)) * w + sway(t, 300.0) * 8 * u
        l.sun?.draw(c, sunX, height(l.light.sun))
        l.moon?.draw(c, moonX, height(l.light.moon))
        box.set(-0.12f * w, 0f, 1.12f * w, hz)
        box.offset(sway(t, 380.0, 0.4) * 0.1f * w, 0f)
        c.drawBitmap(veils[1], null, box, l.veil)

        c.drawRect(0f, hz, w, h, l.water)
        // Two sheets of waves sliding over each other look like water that moves.
        sheet(c, troughs, sway(t, 23.0) * 9 * u, sway(t, 9.0) * 1.5f * u, l.trough, 1f)
        sheet(c, crests, sway(t, 19.0, 0.3) * 9 * u, sway(t, 11.0, 0.5) * 1.5f * u, l.crest, 1f)
        val x = (if (l.byMoon) moonX else sunX) - w / 2
        for (i in 0..2) sheet(c, glints[i], x + sway(t, 13.0 + 2 * i, i / 3.0) * 5 * u, sway(t, 7.0 + i, i / 3.0) * 1.2f * u, l.path, l.strength * (0.5f + 0.42f * sway(t, 5.2, i / 3.0)))
        falling.draw(c, t, l.light)
    }

    /** One sheet of the water, a little larger than its place so its edges stay out of sight. */
    private fun sheet(c: Canvas, picture: Bitmap, dx: Float, dy: Float, paint: android.graphics.Paint, strength: Float) {
        paint.alpha = (strength.coerceIn(0f, 1f) * 255).toInt()
        c.save()
        c.clipRect(0f, hz, w, h)
        val more = max(0f, 0.012f * w)
        box.set(dx - more, hz + dy, dx + w + more, h + 4 * u + dy)
        c.drawBitmap(picture, null, box, paint)
        c.restore()
    }
}
