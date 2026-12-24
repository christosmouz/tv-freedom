package org.tvfreedom.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.dream.Heavens
import org.tvfreedom.core.weather.Place
import java.util.Calendar

/** How every page except Home looks. [id] is what is stored. */
enum class Pages(val id: String, val title: String) {
    Color("color", "Color"), Light("light", "Light"), Dark("dark", "Dark"), Time("time", "By time");

    /** What it comes to at one moment. Only [Time] depends on it. */
    fun at(now: Long, place: Place?): Pages = if (this != Time) this else if (isDay(now, place)) Light else Dark

    /** The colors of what stands on the page. */
    val palette: Palette
        get() = when (this) {
            Color -> Tokens.Palettes.Colored
            Light -> Tokens.Palettes.Light
            Dark, Time -> Tokens.Palettes.Dark
        }

    /** What lies between the background of Home and the page. In Color it only calms the background, so that every word can be read. */
    val veil: androidx.compose.ui.graphics.Color
        get() = if (this == Color) androidx.compose.ui.graphics.Color.Black.copy(alpha = VEIL) else palette.Bg

    companion object {
        const val VEIL = 0.15f
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: Color

        /** From sunrise to sunset in the town of the weather, worked out here. Without a town, from 7 to 19 by the TV's clock. */
        fun isDay(now: Long, place: Place?): Boolean =
            if (place != null) Heavens.sun(now, place.lat, place.lon).height > SUNRISE
            else Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY) in 7..18

        /** The sun's edge shows, and the air lifts it: that is what sunrise means everywhere. */
        private const val SUNRISE = -0.833
    }
}

/** How large words are, everywhere. One factor, not a second layout. */
enum class TextSize(val id: String, val title: String, val factor: Float) {
    Normal("normal", "Normal", 1f), Large("large", "Large", 1.2f);

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: Normal
    }
}

/** The page look for as long as [page] is open. By time it is worked out once, so nothing turns while somebody reads. */
@Composable
fun pagesFor(prefs: Prefs, page: Any?): Pages {
    val opened = remember(page) { System.currentTimeMillis() }
    return prefs.pages.at(opened, prefs.weatherPlace)
}

/** The veil under a page, or none where [pages] is null: on Home. It fades from one to the other. */
@Composable
fun veilOf(pages: Pages?): () -> Color {
    // Fades by how solid it is, never through black: a light page must not flash dark on its way in.
    val color = pages?.veil ?: Color.Transparent
    val last = remember { arrayOf(color) }
    if (pages != null) last[0] = color
    val shown = animateColorAsState(if (pages == null) last[0].copy(alpha = 0f) else color, ease(Tokens.Motion.StandardMs), label = "veil")
    return { shown.value }
}

/** Gives what is inside the colors of [pages]. Null is Home, which has its own. */
@Composable
fun PageColors(pages: Pages?, content: @Composable () -> Unit) = CompositionLocalProvider(LocalPalette provides (pages?.palette ?: Tokens.Palettes.Home), content = content)
