package org.tvfreedom.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import org.tvfreedom.core.R

/** One text style from design/tokens.json. Tracking is in points, like the CSS px value. */
data class TypeToken(val size: TextUnit, val weight: Int, val tracking: Float)

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

fun TypeToken.style(color: Color = Tokens.Colors.Label): TextStyle = TextStyle(
    fontFamily = Inter,
    fontSize = size,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.sp,
    color = color,
)

private val TvfColors = darkColorScheme(
    primary = Tokens.Colors.Label,
    onPrimary = Tokens.Colors.Bg,
    secondary = Tokens.Colors.Accent,
    background = Tokens.Colors.Bg,
    onBackground = Tokens.Colors.Label,
    surface = Tokens.Colors.Surface,
    onSurface = Tokens.Colors.Label,
    surfaceVariant = Tokens.Colors.SurfaceRaised,
    onSurfaceVariant = Tokens.Colors.LabelSecondary,
    border = Tokens.Colors.GlassStroke,
    error = Tokens.Colors.Accent,
)

private val TvfTypography = Typography(
    displaySmall = Tokens.Type.LargeTitle.style(),
    headlineLarge = Tokens.Type.Title1.style(),
    headlineMedium = Tokens.Type.Title2.style(),
    headlineSmall = Tokens.Type.Title3.style(),
    titleMedium = Tokens.Type.Headline.style(),
    bodyLarge = Tokens.Type.Body.style(),
    bodyMedium = Tokens.Type.Callout.style(),
    bodySmall = Tokens.Type.Footnote.style(),
    labelMedium = Tokens.Type.Subhead.style(),
    labelSmall = Tokens.Type.Caption.style(),
)

@Composable
fun TvfTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvfColors, typography = TvfTypography, content = content)
}
