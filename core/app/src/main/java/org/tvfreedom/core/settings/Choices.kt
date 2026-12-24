package org.tvfreedom.core.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.dream.Scene
import org.tvfreedom.core.dream.ScreensaverActivity
import org.tvfreedom.core.remote.Standby
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.Pages
import org.tvfreedom.core.ui.TextSize
import org.tvfreedom.core.weather.Place
import org.tvfreedom.core.weather.Weather

/** One value to pick. [id] is what is stored and what a phone sends. */
class Option(val id: String, val label: String)

/** One setting: what it may be, what it is now, and how it changes. Nothing else changes it. */
class Choice internal constructor(
    val id: String,
    val title: String,
    val options: List<Option>,
    val detail: String = "",
    private val read: () -> String,
    private val write: (String) -> Unit,
) {
    val now: String get() = read()
    val label: String get() = now.let { n -> options.firstOrNull { it.id == n }?.label ?: n }

    /** False when that is not one of the options. The answer is what is set afterwards, not what was asked for. */
    fun set(value: String): Boolean {
        if (options.none { it.id == value }) return false
        if (now != value) write(value)
        return now == value
    }

    /** What a press on the TV does: on to the next one, round and round. */
    fun next() {
        set(options[(options.indexOfFirst { it.id == now } + 1) % options.size].id)
    }
}

/** What a setting does besides being remembered. */
internal interface Effects {
    var wake: Boolean
    fun screensaverPicked()
    fun placeChanged()
}

/**
 * Every setting that is a plain choice, once. The TV's pages and the phone's
 * both show this list and both change it here, so neither can allow something
 * the other does not.
 */
class Choices internal constructor(private val prefs: Prefs, private val effects: Effects) {
    /** So that a page follows a change that is not kept in [Prefs]. */
    private var turns by mutableIntStateOf(0)

    val look = Choice("look", "Background", Looks.all.map { Option(it.id, it.name) }, "", { Looks.byId(prefs.look).id }, prefs::updateLook)
    val pages = Choice(
        "pages", "Settings pages", Pages.entries.map { Option(it.id, it.title) }, "Home always keeps its background",
        { prefs.pages.id }, { prefs.updatePages(Pages.byId(it)) },
    )
    val text = Choice("text", "Text size", TextSize.entries.map { Option(it.id, it.title) }, "", { prefs.textSize.id }, { prefs.updateTextSize(TextSize.byId(it)) })
    val columns = Choice("columns", "Apps per row", (Prefs.MIN_COLUMNS..Prefs.MAX_COLUMNS).map { Option("$it", "$it") }, "", { "${prefs.columns}" }, { prefs.updateColumns(it.toInt()) })
    val clock = Choice("clock", "Clock", listOf(Option("12", "12-hour"), Option("24", "24-hour")), "", { if (prefs.clock24) "24" else "12" }, { prefs.updateClock24(it == "24") })
    val glow = switch("glow", "Color glow", "Home takes on the color of the highlighted app", { prefs.wash }, prefs::updateWash)
    val greeting = switch("greeting", "Greeting", "", { prefs.greeting }, prefs::updateGreeting)
    val units = Choice("units", "Temperature", listOf(Option("c", "\u00B0C"), Option("f", "\u00B0F")), "", { if (prefs.fahrenheit) "f" else "c" }, { prefs.updateFahrenheit(it == "f") })
    val screensaver = Choice("screensaver", "Screensaver", Scene.entries.map { Option(it.id, it.title) }, "", { Scene.byId(prefs.screensaver).id }, {
        prefs.updateScreensaver(it)
        effects.screensaverPicked()
    })
    val screensaverTime = switch("screensaver_time", "Show the time", "", { prefs.screensaverTime }, prefs::updateScreensaverTime)
    val screensaverWeather = switch("screensaver_weather", "Show the weather", "", { prefs.screensaverWeather }, prefs::updateScreensaverWeather)
    val wake = switch("wake", "Turn on from the phone", "", { turns.let { effects.wake } }, { effects.wake = it; turns++ })

    val all: List<Choice> = listOf(look, pages, text, columns, clock, glow, greeting, units, screensaver, screensaverTime, screensaverWeather, wake)

    fun of(id: String): Choice? = all.firstOrNull { it.id == id }

    /** The name in the greeting. Line breaks and the like have no place in it. */
    val name: String get() = prefs.name
    fun rename(value: String): String {
        prefs.updateName(value.filterNot { it.isISOControl() })
        return prefs.name
    }

    val town: Place? get() = prefs.weatherPlace

    /** The weather is for one town, or off when there is none. */
    fun moveTo(place: Place?) {
        prefs.updateWeatherPlace(place)
        effects.placeChanged()
    }

    private fun switch(id: String, title: String, detail: String, read: () -> Boolean, write: (Boolean) -> Unit) =
        Choice(id, title, listOf(Option(ON, "On"), Option(OFF, "Off")), detail, { if (read()) ON else OFF }, { write(it == ON) })

    companion object {
        const val ON = "on"
        const val OFF = "off"

        @Volatile private var made: Choices? = null

        fun of(context: Context): Choices = made ?: synchronized(this) {
            val app = context.applicationContext ?: context
            made ?: Choices(Prefs.of(app), object : Effects {
                override var wake: Boolean
                    get() = Standby.enabled(app)
                    set(value) = Standby.setEnabled(app, value)
                override fun screensaverPicked() = ScreensaverActivity.claim(app)
                override fun placeChanged() = Weather.refresh(Prefs.of(app), force = Prefs.of(app).weatherPlace != null)
            }).also { made = it }
        }
    }
}
