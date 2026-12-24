package org.tvfreedom.core.dream

import android.content.Context
import org.tvfreedom.core.dream.scenes.Art
import org.tvfreedom.core.dream.scenes.GlassArt
import org.tvfreedom.core.dream.scenes.MountainsArt
import org.tvfreedom.core.dream.scenes.NumeralsArt
import org.tvfreedom.core.dream.scenes.SeaArt
import org.tvfreedom.core.dream.scenes.SilkArt
import org.tvfreedom.core.dream.scenes.SkyArt

/** The screensavers to choose from, in the order the picker shows them. [id] is what is stored. */
enum class Scene(val id: String, val title: String, val about: String) {
    Sky("sky", "Sky", "What is outside your window now. When it rains there, it rains here"),
    Mountains("mountains", "Mountains", "Mist moves between the ridges, and the light follows the hour outside"),
    Sea("sea", "Sea", "The sun or the moon on the water, at the height it really has"),
    Glass("glass", "Rain on the window", "City lights behind the glass. It gets wet when it rains in your town"),
    Silk("silk", "Silk", "Slow folds of color"),
    Numerals("numerals", "Numerals", "The time in huge numbers that drift slowly in color"),
    Photos("photos", "Your photos", "Photos from your phone or your Immich server, with the place and the date"),
    Ambient("ambient", "Ambient", "The time over the backgrounds of Home, changing every few minutes");

    companion object {
        fun byId(id: String) = entries.firstOrNull { it.id == id } ?: Sky
    }
}

/** The picture of a scene. Photos and Ambient draw themselves another way. */
internal fun Scene.art(context: Context): Art = when (this) {
    Scene.Mountains -> MountainsArt()
    Scene.Sea -> SeaArt()
    Scene.Glass -> GlassArt()
    Scene.Silk -> SilkArt()
    Scene.Numerals -> NumeralsArt(context)
    Scene.Sky, Scene.Photos, Scene.Ambient -> SkyArt()
}
