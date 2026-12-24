package org.tvfreedom.phone.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.geometry.Offset

/** The drawings on the keys, the same lines as in the web remote. All in a square of 24 by 24. */
enum class Icon(val solid: Boolean, private vararg val paths: String) {
    POWER(false, "M12 3v8", "M6.6 6.8a8 8 0 1 0 10.8 0"),
    GRID(false, box(4.0, 4.0, 6.6, 6.6, 2.0), box(13.4, 4.0, 6.6, 6.6, 2.0), box(4.0, 13.4, 6.6, 6.6, 2.0), box(13.4, 13.4, 6.6, 6.6, 2.0)),
    BACK(false, "m14.5 5.5-6.5 6.5 6.5 6.5"),
    TV(false, box(2.5, 4.5, 19.0, 12.5, 2.5), "M8 20.5h8"),
    PLAY(true, "M3 6.2v11.6a1 1 0 0 0 1.5.87l9.4-5.8a1 1 0 0 0 0-1.74L4.5 5.33A1 1 0 0 0 3 6.2z", box(15.6, 5.2, 2.3, 13.6, 1.0), box(19.6, 5.2, 2.3, 13.6, 1.0)),
    MINUS(false, "M5 12h14"),
    PLUS(false, "M12 5v14M5 12h14"),
    SOUND(false, "M4 9.5v5h3.2l4.3 3.6V5.9L7.2 9.5H4z", "M15 9.2a4 4 0 0 1 0 5.6M17.6 6.6a7.6 7.6 0 0 1 0 10.8"),
    MUTED(false, "M4 9.5v5h3.2l4.3 3.6V5.9L7.2 9.5H4z", "m15.5 9.5 5 5m0-5-5 5"),
    KEYBOARD(false, box(2.5, 6.0, 19.0, 12.0, 3.0), "M6.5 10h.01M10 10h.01M14 10h.01M17.5 10h.01M8 14h8"),
    UP(false, "m6 15 6-6 6 6"),
    DOWN(false, "m6 9 6 6 6-6"),
    LEFT(false, "m15 6-6 6 6 6"),
    RIGHT(false, "m9 6 6 6-6 6"),
    CROSS(false, "m6 6 12 12M18 6 6 18"),
    RETURN(false, "M9 5 4 10l5 5", "M4.5 10H15a5 5 0 0 1 0 10h-3"),
    CHECK(false, "m5 12.5 4.5 4.5L19 7.5");

    val path: Path by lazy { Path().apply { paths.forEach { addPath(PathParser().parsePathString(it).toPath()) } } }
}

private fun box(x: Double, y: Double, w: Double, h: Double, r: Double) =
    "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 -$r ${r}h-${w - 2 * r}a$r $r 0 0 1 -$r -${r}v-${h - 2 * r}a$r $r 0 0 1 $r -${r}z"

@Composable
fun Drawn(icon: Icon, size: Dp, color: Color = LocalLook.current.label, modifier: Modifier = Modifier, width: Float = 2f) {
    val style = remember(icon, width) { if (icon.solid) Fill else Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round) }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) { drawPath(icon.path, color, style = style) }
    }
}
