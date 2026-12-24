package org.tvfreedom.core.weather

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.tvfreedom.core.data.Prefs
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** A town the owner picked. The coordinates are the town's, not the TV's. */
data class Place(val name: String, val region: String, val lat: Double, val lon: Double) {
    fun encode(): String = listOf(name, region, lat, lon).joinToString("\n")

    companion object {
        fun decode(s: String?): Place? {
            val p = s?.split('\n') ?: return null
            if (p.size != 4) return null
            return Place(p[0], p[1], p[2].toDoubleOrNull() ?: return null, p[3].toDoubleOrNull() ?: return null)
        }
    }
}

/** One day's outlook. Temperatures are Celsius; the screen converts. */
data class Day(val date: Date, val code: Int, val high: Double, val low: Double)

/** The weather right now and for the days after. [at] is when it was fetched. */
data class Report(val at: Long, val temp: Double, val code: Int, val isDay: Boolean, val days: List<Day>, val hours: List<Hour> = emptyList())

/**
 * Weather from Open-Meteo, which needs no account and no key.
 *
 * It is off until the owner picks a town. After that the only thing sent is
 * that town's coordinates, rounded, about three times an hour while the TV is
 * showing Home or the screensaver. The TV's own location is never read.
 */
object Weather {
    private const val TAG = "tvf-weather"
    private const val REFRESH_MS = 20 * 60_000L
    private const val STALE_MS = 3 * 60 * 60_000L

    var report by mutableStateOf<Report?>(null)
        private set

    /** True when the last try did not get through. */
    var failed by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var forPlace: Place? = null

    /** The report, unless it is too old to be worth showing. */
    fun shown(now: Long): Report? = report?.takeIf { now - it.at < STALE_MS }

    /** Fetches if the report is missing or older than twenty minutes. Call from the main thread. */
    fun refresh(prefs: Prefs, force: Boolean = false) {
        val place = prefs.weatherPlace
        if (place == null) {
            job?.cancel()
            forPlace = null
            report = null
            failed = false
            return
        }
        if (forPlace != place) {
            job?.cancel()
            forPlace = place
            report = runCatching { fromCache(prefs.weatherCache, place) }.getOrNull()
        }
        val age = report?.let { System.currentTimeMillis() - it.at }
        if (!force && age != null && age in 0 until REFRESH_MS) return
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                val body = withContext(Dispatchers.IO) { get(forecastUrl(place)) }
                val at = System.currentTimeMillis()
                val fresh = parse(body, at)
                if (forPlace == place) {
                    report = fresh
                    failed = false
                    prefs.saveWeatherCache("${key(place)}\n$at\n$body")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetch failed: ${e.message}")
                failed = true
            }
        }
    }

    /** Towns matching what was typed, best first. */
    suspend fun search(query: String): List<Place> = withContext(Dispatchers.IO) {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(query, "UTF-8")}" +
            "&count=4&language=${Locale.getDefault().language.ifBlank { "en" }}&format=json"
        val results = JSONObject(get(url)).optJSONArray("results") ?: return@withContext emptyList()
        (0 until results.length()).map { i ->
            val r = results.getJSONObject(i)
            val region = listOf(r.optString("admin1"), r.optString("country")).filter { it.isNotBlank() }.distinct()
            Place(r.getString("name"), region.joinToString(", "), r.getDouble("latitude"), r.getDouble("longitude"))
        }
    }

    /** The city the TV's time zone is named after, as a first guess to offer. Empty if it has none. */
    fun zoneCity(): String {
        val id = TimeZone.getDefault().id
        if ('/' !in id || id.startsWith("Etc/")) return ""
        return id.substringAfterLast('/').replace('_', ' ')
    }

    private fun key(p: Place) = String.format(Locale.US, "%.2f,%.2f", p.lat, p.lon)

    private fun forecastUrl(p: Place) = String.format(
        Locale.US,
        "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
            "&current=temperature_2m,weather_code,is_day" +
            "&hourly=temperature_2m,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=4",
        p.lat, p.lon,
    )

    private fun fromCache(cache: String?, place: Place): Report? {
        val parts = cache?.split('\n', limit = 3) ?: return null
        if (parts.size != 3 || parts[0] != key(place)) return null
        return parse(parts[2], parts[1].toLong())
    }

    internal fun parse(body: String, at: Long): Report {
        val root = JSONObject(body)
        val now = root.getJSONObject("current")
        val daily = root.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val codes = daily.getJSONArray("weather_code")
        val highs = daily.getJSONArray("temperature_2m_max")
        val lows = daily.getJSONArray("temperature_2m_min")
        val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val days = (0 until dates.length()).mapNotNull { i ->
            val date = iso.parse(dates.getString(i)) ?: return@mapNotNull null
            Day(date, codes.getInt(i), highs.getDouble(i), lows.getDouble(i))
        }
        return Report(at, now.getDouble("temperature_2m"), now.getInt("weather_code"), now.getInt("is_day") == 1, days, hours(root))
    }

    /** The hours come as the town's wall clock, with how far it is from universal time beside them. */
    private fun hours(root: JSONObject): List<Hour> {
        val hourly = root.optJSONObject("hourly") ?: return emptyList() // a forecast kept by an older version
        val times = hourly.getJSONArray("time")
        val temps = hourly.getJSONArray("temperature_2m")
        val codes = hourly.getJSONArray("weather_code")
        val light = hourly.getJSONArray("is_day")
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val offset = root.optLong("utc_offset_seconds") * 1000
        return (0 until times.length()).mapNotNull { i ->
            // The last hours can be empty.
            if (temps.isNull(i) || codes.isNull(i)) return@mapNotNull null
            val at = iso.parse(times.getString(i)) ?: return@mapNotNull null
            Hour(at.time - offset, temps.getDouble(i), codes.getInt(i), light.optInt(i) == 1)
        }
    }

    private fun get(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "tv-freedom")
        }
        try {
            if (c.responseCode != 200) throw IllegalStateException("answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** "3°", in the owner's unit. */
fun degrees(celsius: Double, fahrenheit: Boolean): String =
    "${(if (fahrenheit) celsius * 9 / 5 + 32 else celsius).roundToInt()}°"

/** The few countries that use Fahrenheit day to day. */
fun localeUsesFahrenheit(): Boolean = Locale.getDefault().country in setOf("US", "BS", "BZ", "KY", "PW", "FM", "MH", "LR")
