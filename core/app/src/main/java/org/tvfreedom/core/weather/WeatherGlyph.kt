package org.tvfreedom.core.weather

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import kotlin.math.cos
import kotlin.math.sin

/** What the sky is doing, as few pictures as tell the days apart. */
enum class Sky { Clear, Partly, Cloudy, Fog, Rain, Snow, Storm }

/** Maps a WMO weather code, which is what the forecast speaks, to a picture. */
fun skyOf(code: Int): Sky = when (code) {
    0, 1 -> Sky.Clear
    2 -> Sky.Partly
    3 -> Sky.Cloudy
    45, 48 -> Sky.Fog
    in 51..67, in 80..82 -> Sky.Rain
    in 71..77, 85, 86 -> Sky.Snow
    in 95..99 -> Sky.Storm
    else -> Sky.Cloudy
}

/** The same code in words. */
fun describe(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Cloudy"
    45, 48 -> "Fog"
    in 51..55 -> "Drizzle"
    56, 57 -> "Freezing drizzle"
    in 61..65 -> "Rain"
    66, 67 -> "Freezing rain"
    in 71..77 -> "Snow"
    in 80..82 -> "Showers"
    85, 86 -> "Snow showers"
    in 95..99 -> "Thunderstorm"
    else -> "Cloudy"
}

private val SunColor = Color(0xFFFFD60A)
private val MoonColor = Color(0xFFDCE1EC)
private val CloudColor = Color(0xFFF5F5F7)
private val CloudShade = Color(0xFFAEB4C0)
private val DropColor = Color(0xFF64D2FF)

/** The weather as a small drawing. Drawn here, so it is sharp at any size and ships no images. */
@Composable
fun WeatherGlyph(code: Int, isDay: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val sky = skyOf(code)
    Canvas(modifier.size(size)) {
        when (sky) {
            Sky.Clear -> if (isDay) sun(0.5f, 0.5f, 0.21f) else moon(0.5f, 0.5f, 0.32f)
            Sky.Partly -> {
                if (isDay) sun(0.66f, 0.34f, 0.16f) else moon(0.66f, 0.34f, 0.23f)
                cloud(CloudColor, 0.06f, 0.40f, 0.74f)
            }
            Sky.Cloudy -> {
                cloud(CloudShade, 0.34f, 0.18f, 0.60f)
                cloud(CloudColor, 0.06f, 0.34f, 0.76f)
            }
            Sky.Fog -> {
                val w = this.size.minDimension
                listOf(0.30f to 0.22f, 0.45f to 0.10f, 0.60f to 0.22f, 0.75f to 0.32f).forEach { (y, inset) ->
                    drawLine(CloudShade, Offset(inset * w, y * w), Offset((1f - inset) * w, y * w), 0.07f * w, StrokeCap.Round)
                }
            }
            Sky.Rain -> {
                cloud(CloudColor, 0.10f, 0.10f, 0.80f)
                val w = this.size.minDimension
                listOf(0.32f, 0.52f, 0.72f).forEach { x ->
                    drawLine(DropColor, Offset(x * w, 0.72f * w), Offset((x - 0.06f) * w, 0.88f * w), 0.06f * w, StrokeCap.Round)
                }
            }
            Sky.Snow -> {
                cloud(CloudColor, 0.10f, 0.10f, 0.80f)
                val w = this.size.minDimension
                listOf(0.30f to 0.74f, 0.50f to 0.86f, 0.70f to 0.74f).forEach { (x, y) ->
                    drawCircle(CloudColor, 0.045f * w, Offset(x * w, y * w))
                }
            }
            Sky.Storm -> {
                cloud(CloudShade, 0.10f, 0.08f, 0.80f)
                val w = this.size.minDimension
                drawPath(
                    Path().apply {
                        moveTo(0.56f * w, 0.54f * w)
                        lineTo(0.38f * w, 0.78f * w)
                        lineTo(0.50f * w, 0.78f * w)
                        lineTo(0.44f * w, 0.98f * w)
                        lineTo(0.66f * w, 0.69f * w)
                        lineTo(0.54f * w, 0.69f * w)
                        lineTo(0.62f * w, 0.54f * w)
                        close()
                    },
                    SunColor,
                )
            }
        }
    }
}

// Everything below works in fractions of the glyph's width.

private fun DrawScope.sun(cx: Float, cy: Float, r: Float) {
    val w = size.minDimension
    val c = Offset(cx * w, cy * w)
    drawCircle(SunColor, r * w, c)
    repeat(8) { i ->
        val a = Math.toRadians(i * 45.0)
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        drawLine(
            SunColor,
            Offset(c.x + dx * r * 1.5f * w, c.y + dy * r * 1.5f * w),
            Offset(c.x + dx * r * 1.95f * w, c.y + dy * r * 1.95f * w),
            r * 0.34f * w,
            StrokeCap.Round,
        )
    }
}

private fun DrawScope.moon(cx: Float, cy: Float, r: Float) {
    val w = size.minDimension
    val full = Path().apply { addOval(Rect(Offset(cx * w, cy * w), r * w)) }
    val bite = Path().apply { addOval(Rect(Offset((cx + r * 0.48f) * w, (cy - r * 0.36f) * w), r * 0.86f * w)) }
    drawPath(Path.combine(PathOperation.Difference, full, bite), MoonColor)
}

/** A cloud whose box starts at ([x], [y]) and is [width] wide and 0.62 of that tall. */
private fun DrawScope.cloud(color: Color, x: Float, y: Float, width: Float) {
    val w = size.minDimension
    val u = width * w
    val ox = x * w
    val oy = y * w
    drawRoundRect(color, Offset(ox, oy + 0.30f * u), Size(u, 0.32f * u), CornerRadius(0.16f * u))
    drawCircle(color, 0.20f * u, Offset(ox + 0.30f * u, oy + 0.32f * u))
    drawCircle(color, 0.27f * u, Offset(ox + 0.60f * u, oy + 0.27f * u))
}
