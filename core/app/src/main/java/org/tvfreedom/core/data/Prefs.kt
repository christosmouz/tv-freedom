package org.tvfreedom.core.data

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.tvfreedom.core.setup.SetupStep
import org.tvfreedom.core.setup.Use
import org.tvfreedom.core.weather.Place
import org.tvfreedom.core.weather.localeUsesFahrenheit

/**
 * What the owner chose during setup. Stored on the TV only, in the app's
 * private preferences. Fields are Compose state, so screens update on change.
 */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("tvf", Context.MODE_PRIVATE)

    var onboarded by mutableStateOf(sp.getBoolean(K_ONBOARDED, false))
        private set
    var name by mutableStateOf(sp.getString(K_NAME, "").orEmpty())
        private set

    /** Id of the chosen background, see ui/Backdrop.kt. */
    var look by mutableStateOf(sp.getString(K_LOOK, "aurora").orEmpty())
        private set

    /** Falls back to the TV's own 12/24-hour setting until the owner picks. */
    var clock24 by mutableStateOf(
        if (sp.contains(K_CLOCK24)) sp.getBoolean(K_CLOCK24, false) else DateFormat.is24HourFormat(context),
    )
        private set

    /** The greeting line above the clock. */
    var greeting by mutableStateOf(sp.getBoolean(K_GREETING, true))
        private set

    /** The glow in the highlighted app's colour. */
    var wash by mutableStateOf(sp.getBoolean(K_WASH, true))
        private set

    /** How many apps sit side by side in the grid on Home. */
    var columns by mutableStateOf(sp.getInt(K_COLUMNS, 5).coerceIn(MIN_COLUMNS, MAX_COLUMNS))
        private set

    fun updateGreeting(value: Boolean) {
        greeting = value
        sp.edit().putBoolean(K_GREETING, value).apply()
    }

    fun updateWash(value: Boolean) {
        wash = value
        sp.edit().putBoolean(K_WASH, value).apply()
    }

    fun updateColumns(value: Int) {
        columns = value.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        sp.edit().putInt(K_COLUMNS, columns).apply()
    }

    /** Package names, in the order they appear in the Favorites row. */
    var favorites by mutableStateOf(sp.getString(K_FAVORITES, "").orEmpty().split('\n').filter { it.isNotBlank() })
        private set

    /** False until the owner has saved a favorites list, even an empty one. */
    var favoritesChosen by mutableStateOf(sp.contains(K_FAVORITES))
        private set

    /** Apps that stay installed but are not shown on Home. */
    var hidden by mutableStateOf(sp.getStringSet(K_HIDDEN, emptySet()).orEmpty().toSet())
        private set

    fun toggleHidden(pkg: String) {
        hidden = if (pkg in hidden) hidden - pkg else hidden + pkg
        sp.edit().putStringSet(K_HIDDEN, hidden).apply()
    }

    /** Apps cut off from the internet, see shield/CutOffService.kt. */
    var cutOff by mutableStateOf(sp.getStringSet(K_CUT_OFF, emptySet()).orEmpty().toSet())
        private set

    fun toggleCutOff(pkg: String) {
        cutOff = if (pkg in cutOff) cutOff - pkg else cutOff + pkg
        sp.edit().putStringSet(K_CUT_OFF, cutOff).commit() // the service reads it straight after
    }

    /** The town the weather is for. Null means weather is off. */
    var weatherPlace by mutableStateOf(Place.decode(sp.getString(K_WEATHER_PLACE, null)))
        private set

    /** Falls back to what the TV's region uses until the owner picks. */
    var fahrenheit by mutableStateOf(
        if (sp.contains(K_FAHRENHEIT)) sp.getBoolean(K_FAHRENHEIT, false) else localeUsesFahrenheit(),
    )
        private set

    /** The last forecast, kept so Home has something to show straight after a restart. */
    val weatherCache: String? get() = sp.getString(K_WEATHER_CACHE, null)

    fun saveWeatherCache(value: String) = sp.edit().putString(K_WEATHER_CACHE, value).apply()

    fun updateWeatherPlace(place: Place?) {
        weatherPlace = place
        sp.edit().apply {
            if (place == null) remove(K_WEATHER_PLACE).remove(K_WEATHER_CACHE) else putString(K_WEATHER_PLACE, place.encode())
        }.apply()
    }

    fun updateFahrenheit(value: Boolean) {
        fahrenheit = value
        sp.edit().putBoolean(K_FAHRENHEIT, value).apply()
    }

    fun updateName(value: String) {
        name = value.trim().take(MAX_NAME)
        sp.edit().putString(K_NAME, name).apply()
    }

    fun updateLook(id: String) {
        if (id == look) return
        look = id
        sp.edit().putString(K_LOOK, id).apply()
    }

    fun updateClock24(value: Boolean) {
        clock24 = value
        sp.edit().putBoolean(K_CLOCK24, value).apply()
    }

    fun updateFavorites(packages: List<String>) {
        favorites = packages.distinct()
        favoritesChosen = true
        sp.edit().putString(K_FAVORITES, favorites.joinToString("\n")).apply()
    }

    fun toggleFavorite(pkg: String) =
        updateFavorites(if (pkg in favorites) favorites - pkg else favorites + pkg)

    fun updateOnboarded(value: Boolean) {
        onboarded = value
        sp.edit().putBoolean(K_ONBOARDED, value).putBoolean(K_SET_UP_BEFORE, true).remove(K_SETUP_STEP).apply()
    }

    /** True when setup is being run again, so it can be left without going through it. */
    val setUpBefore: Boolean get() = sp.getBoolean(K_SET_UP_BEFORE, false)

    /** What the owner said they watch and use. Only setup reads it, to suggest apps. */
    var uses by mutableStateOf(
        sp.getStringSet(K_USES, null)?.mapNotNull { id -> Use.entries.firstOrNull { it.name == id } }?.toSet() ?: setOf(Use.Streaming, Use.YouTube),
    )
        private set

    fun updateUses(value: Set<Use>) {
        uses = value
        sp.edit().putStringSet(K_USES, value.map { it.name }.toSet()).apply()
    }

    /**
     * Where setup has got to. Kept on disk, because one of its steps sends the
     * owner to Android's settings and changes what this app may do, and either
     * can restart the app: setup then carries on where it was.
     */
    var setupStep: SetupStep
        get() = SetupStep.entries.firstOrNull { it.name == sp.getString(K_SETUP_STEP, null) } ?: SetupStep.Welcome
        set(value) { sp.edit().putString(K_SETUP_STEP, value.name).apply() }

    companion object {
        const val MAX_NAME = 24
        const val MIN_COLUMNS = 4
        const val MAX_COLUMNS = 6
        private const val K_GREETING = "greeting"
        private const val K_WASH = "wash"
        private const val K_COLUMNS = "columns"
        private const val K_ONBOARDED = "onboarded"
        private const val K_SETUP_STEP = "setup_page"
        private const val K_SET_UP_BEFORE = "set_up_before"
        private const val K_USES = "uses"
        private const val K_NAME = "name"
        private const val K_LOOK = "look"
        private const val K_CLOCK24 = "clock24"
        private const val K_FAVORITES = "favorites"
        private const val K_HIDDEN = "hidden"
        private const val K_CUT_OFF = "cut_off"
        private const val K_WEATHER_PLACE = "weather_place"
        private const val K_WEATHER_CACHE = "weather_cache"
        private const val K_FAHRENHEIT = "fahrenheit"
    }
}
