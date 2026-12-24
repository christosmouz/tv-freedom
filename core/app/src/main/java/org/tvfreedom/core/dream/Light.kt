package org.tvfreedom.core.dream

import org.tvfreedom.core.weather.Place
import org.tvfreedom.core.weather.Report
import org.tvfreedom.core.weather.Sky
import org.tvfreedom.core.weather.skyOf
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/** Where the sun and the moon stand, worked out from the time and the place alone. Good to about a degree. */
internal object Heavens {
    /** [height] is in degrees above the horizon. [across] runs from 0 at rising to 1 at setting. */
    class Spot(val height: Double, val across: Double)

    private const val RAD = PI / 180
    private const val TILT = RAD * 23.4397
    private const val DAY_MS = 86_400_000.0

    /** Days since noon on 1 January 2000, universal time. */
    private fun days(at: Long) = at / DAY_MS - 10_957.5

    private fun sunLongitude(d: Double): Double {
        val m = RAD * (357.5291 + 0.98560028 * d)
        return m + RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m) + 102.9372) + PI
    }

    private fun moonLongitude(d: Double) = RAD * (218.316 + 13.176396 * d + 6.289 * sin(RAD * (134.963 + 13.064993 * d)))

    fun sun(at: Long, lat: Double, lon: Double): Spot {
        val d = days(at)
        return spot(d, sunLongitude(d), 0.0, lat, lon)
    }

    fun moon(at: Long, lat: Double, lon: Double): Spot {
        val d = days(at)
        return spot(d, moonLongitude(d), RAD * 5.128 * sin(RAD * (93.272 + 13.229350 * d)), lat, lon)
    }

    /** 0 is a new moon, 0.5 a full one. Below a half it grows, above it shrinks. */
    fun phase(at: Long): Double {
        val d = days(at)
        val turn = (moonLongitude(d) - sunLongitude(d)) / (2 * PI)
        return turn - floor(turn)
    }

    private fun spot(d: Double, l: Double, b: Double, lat: Double, lon: Double): Spot {
        val dec = asin(sin(b) * cos(TILT) + cos(b) * sin(TILT) * sin(l))
        val ra = atan2(sin(l) * cos(TILT) - tan(b) * sin(TILT), cos(l))
        val turned = RAD * (280.16 + 360.9856235 * d + lon) - ra
        val hour = atan2(sin(turned), cos(turned))
        val phi = RAD * lat.coerceIn(-89.0, 89.0)
        val height = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(hour))
        val half = acos((-tan(phi) * tan(dec)).coerceIn(-1.0, 1.0)).coerceAtLeast(0.1)
        return Spot(height / RAD, 0.5 + hour / (2 * half))
    }
}

/**
 * Everything a scene needs to know about outside, as plain numbers, so that
 * one light can turn slowly into the next.
 */
internal class Light(
    /** Degrees above the horizon. */
    val sun: Float,
    /** 0 at sunrise, 1 at sunset. */
    val sunAcross: Float,
    val moon: Float,
    val moonAcross: Float,
    val phase: Float,
    /** Clouds here and there. */
    val cloud: Float,
    /** How far the sky is closed over. */
    val grey: Float,
    val rain: Float,
    val snow: Float,
    val fog: Float,
) {
    val night = smooth((-1f - sun) / 7f)
    val day = smooth((sun - 5f) / 11f)
    /** The stars and the moon wait until it is dark enough for them. */
    val dark = smooth((-4f - sun) / 5f)
    val dawn = if (sunAcross < 0.5f) 1f else 0f

    fun towards(o: Light, f: Float): Light {
        fun mix(a: Float, b: Float) = a + (b - a) * f
        return Light(
            mix(sun, o.sun), o.sunAcross, mix(moon, o.moon), o.moonAcross, o.phase,
            mix(cloud, o.cloud), mix(grey, o.grey), mix(rain, o.rain), mix(snow, o.snow), mix(fog, o.fog),
        )
    }

    /** True when going straight to [o] would be seen as a jump. */
    fun farFrom(o: Light) = abs(sun - o.sun) > 1f ||
        abs(cloud - o.cloud) + abs(grey - o.grey) + abs(rain - o.rain) + abs(snow - o.snow) + abs(fog - o.fog) > 0.05f

    companion object {
        /**
         * The light outside. With no town it is the sun of the TV's own time zone and a fair day:
         * the scene then follows the hour, and claims nothing about the weather.
         */
        fun of(now: Long, place: Place?, report: Report?): Light {
            val lat = place?.lat ?: 40.0
            val lon = place?.lon ?: (TimeZone.getDefault().rawOffset / 240_000.0)
            val sun = Heavens.sun(now, lat, lon)
            val moon = Heavens.moon(now, lat, lon)
            val code = if (place == null) 2 else report?.code ?: 2
            val sky = skyOf(code)
            return Light(
                sun = sun.height.toFloat(), sunAcross = sun.across.toFloat(),
                moon = moon.height.toFloat(), moonAcross = moon.across.toFloat(), phase = Heavens.phase(now).toFloat(),
                cloud = when (code) { 0 -> 0f; 1 -> 0.4f; else -> 1f },
                grey = when (sky) { Sky.Clear, Sky.Partly -> 0f; Sky.Cloudy -> 0.85f; Sky.Fog -> 0.3f; else -> 1f },
                rain = when {
                    sky != Sky.Rain && sky != Sky.Storm -> 0f
                    code in 51..57 -> 0.5f
                    code == 61 || code == 66 || code == 80 -> 0.85f
                    else -> 1f
                },
                snow = when { sky != Sky.Snow -> 0f; code == 71 || code == 77 || code == 85 -> 0.6f; else -> 1f },
                fog = if (sky == Sky.Fog) 1f else 0f,
            )
        }
    }
}

internal fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** Mixes two colours, see-through part included. */
internal fun mix(a: Int, b: Int, f: Float): Int {
    fun part(shift: Int): Int {
        val x = a ushr shift and 0xff
        return (x + ((b ushr shift and 0xff) - x) * f + 0.5f).toInt().coerceIn(0, 255) shl shift
    }
    return part(24) or part(16) or part(8) or part(0)
}

/** The same colour, [a] of the way solid. */
internal fun Int.alpha(a: Float): Int = (this and 0xffffff) or ((a.coerceIn(0f, 1f) * 255 + 0.5f).toInt() shl 24)

internal fun hex(rgb: Int): Int = rgb or (0xff shl 24)

/** One part of a scene in every light it can stand in. Written as plain RGB. */
internal class Tone(night: Int, dawn: Int, day: Int, dusk: Int, cloudy: Int, rain: Int, greyNight: Int) {
    private val night = hex(night)
    private val dawn = hex(dawn)
    private val day = hex(day)
    private val dusk = hex(dusk)
    private val cloudy = hex(cloudy)
    private val rain = hex(rain)
    private val greyNight = hex(greyNight)

    fun at(l: Light): Int {
        val low = mix(dusk, dawn, l.dawn)
        val open = if (l.sun < 2f) mix(low, night, l.night) else mix(low, day, l.day)
        if (l.grey <= 0f) return open
        return mix(open, mix(mix(cloudy, rain, (l.rain * 1.6f).coerceAtMost(1f)), greyNight, l.night), l.grey)
    }
}
