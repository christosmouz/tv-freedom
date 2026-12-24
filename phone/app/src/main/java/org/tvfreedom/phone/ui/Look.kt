package org.tvfreedom.phone.ui

import android.graphics.Paint
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.tvfreedom.phone.R

/** The colours of the web remote, by the same names. Quiet white by day, graphite by night, as the phone is set. */
class Look(
    val dark: Boolean,
    val body: Color,
    val label: Color,
    val dim: Color,
    /** Text on [cream]. */
    val ink: Color,
    val cream: Color,
    val glass: Color,
    val glassHi: Color,
    val card: Color,
    val line: Color,
    val field: Color,
    val rail: Color,
    val sheet: Color,
    val down: Color,
    val rimNear: Color,
    val rimFar: Color,
)

private val Day = Look(
    dark = false,
    body = Color(0xFFF0F0F3), label = Color(0xFF1C1C1E), dim = Color(28, 28, 32, 158), ink = Color.White, cream = Color(0xFF1C1C1E),
    glass = Color(24, 24, 34, 18), glassHi = Color(24, 24, 34, 41), card = Color.White, line = Color(24, 24, 34, 26),
    field = Color(24, 24, 34, 20), rail = Color(24, 24, 34, 36), sheet = Color(0xFFF0F0F3), down = Color(0xFFDCDCE2),
    rimNear = Color(20, 20, 40, 18), rimFar = Color(20, 20, 40, 13),
)

private val Night = Look(
    dark = true,
    body = Color(0xFF3C3E45), label = Color.White, dim = Color(255, 255, 255, 194), ink = Color(0xFF1C1C1E), cream = Color.White,
    glass = Color(255, 255, 255, 31), glassHi = Color(255, 255, 255, 66), card = Color(0xFF575A63), line = Color(255, 255, 255, 33),
    field = Color(255, 255, 255, 33), rail = Color(255, 255, 255, 66), sheet = Color(0xFF44464E), down = Color(0xFF757985),
    rimNear = Color(0, 0, 0, 41), rimFar = Color(0, 0, 0, 26),
)

val LocalLook = staticCompositionLocalOf { Day }

@Composable
fun Looks(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLook provides if (dark) Night else Day, content = content)

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_bold, FontWeight.Bold),
)

@Composable
fun Words(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 16.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalLook.current.label,
    align: TextAlign = TextAlign.Start,
    lines: Int = Int.MAX_VALUE,
    tracking: TextUnit = 0.em,
) = BasicText(
    text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis,
    style = TextStyle(color = color, fontFamily = Inter, fontSize = size, fontWeight = weight, textAlign = align, letterSpacing = tracking, lineHeight = 1.32.em),
)

/** The soft edge under every white shape: a near shadow and a far one. */
fun Modifier.rim(look: Look, radius: Dp) = drawBehind {
    drawIntoCanvas { canvas ->
        val r = radius.toPx().coerceAtMost(size.minDimension / 2)
        for ((blur, dy, color) in listOf(Triple(2.dp, 1.dp, look.rimNear), Triple(10.dp, 3.dp, look.rimFar))) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = look.card.toArgb()
                setShadowLayer(blur.toPx(), 0f, dy.toPx(), color.toArgb())
            }
            canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, r, r, paint)
        }
    }
}
