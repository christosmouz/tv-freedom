package org.tvfreedom.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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

/** The colors of the page something is on, see [Pages]. Home, setup and the screensaver have none of their own. */
val LocalPalette = staticCompositionLocalOf { Tokens.Palettes.Home }

@Composable
@ReadOnlyComposable
fun TypeToken.style(): TextStyle = style(Tokens.Colors.Label)

fun TypeToken.style(color: Color): TextStyle = TextStyle(
    fontFamily = Inter,
    fontSize = size,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.sp,
    color = color,
)

private val TvfColors = darkColorScheme(
    primary = Tokens.Palettes.Home.Label,
    onPrimary = Tokens.Palettes.Home.Bg,
    secondary = Tokens.Palettes.Home.Accent,
    background = Tokens.Palettes.Home.Bg,
    onBackground = Tokens.Palettes.Home.Label,
    surface = Tokens.Palettes.Home.Surface,
    onSurface = Tokens.Palettes.Home.Label,
    surfaceVariant = Tokens.Palettes.Home.SurfaceRaised,
    onSurfaceVariant = Tokens.Palettes.Home.LabelSecondary,
    border = Tokens.Palettes.Home.GlassStroke,
    error = Tokens.Palettes.Home.Accent,
)

private val TvfTypography = Typography(
    displaySmall = Tokens.Type.LargeTitle.style(Tokens.Palettes.Home.Label),
    headlineLarge = Tokens.Type.Title1.style(Tokens.Palettes.Home.Label),
    headlineMedium = Tokens.Type.Title2.style(Tokens.Palettes.Home.Label),
    headlineSmall = Tokens.Type.Title3.style(Tokens.Palettes.Home.Label),
    titleMedium = Tokens.Type.Headline.style(Tokens.Palettes.Home.Label),
    bodyLarge = Tokens.Type.Body.style(Tokens.Palettes.Home.Label),
    bodyMedium = Tokens.Type.Callout.style(Tokens.Palettes.Home.Label),
    bodySmall = Tokens.Type.Footnote.style(Tokens.Palettes.Home.Label),
    labelMedium = Tokens.Type.Subhead.style(Tokens.Palettes.Home.Label),
    labelSmall = Tokens.Type.Caption.style(Tokens.Palettes.Home.Label),
)

private val LocalTextSize = staticCompositionLocalOf { 1f }

/** A height that is made for lines of text: it grows with them. */
val Dp.forText: Dp
    @Composable @ReadOnlyComposable
    get() = this * LocalTextSize.current

/** How many lines something may take that has one line at the normal size. */
@Composable
@ReadOnlyComposable
fun oneLine(): Int = if (LocalTextSize.current > 1f) 2 else 1

/** [textSize] is the one factor for every word on the TV, see [TextSize]. It is applied here and nowhere else. */
@Composable
fun TvfTheme(textSize: Float = 1f, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val sized = remember(density, textSize) { if (textSize == 1f) density else Density(density.density, density.fontScale * textSize) }
    CompositionLocalProvider(LocalDensity provides sized, LocalTextSize provides textSize) {
        MaterialTheme(colorScheme = TvfColors, typography = TvfTypography, content = content)
    }
}
