package org.tvfreedom.core.weather

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One hour of the forecast. [at] is a moment, not a wall clock time, so a town in another time zone reads right. */
data class Hour(val at: Long, val temp: Double, val code: Int, val isDay: Boolean)

private const val HOUR_MS = 3_600_000L

/** What falls from the sky, or hides it, in one word. Null in dry weather. */
private fun wet(code: Int): String? = when (skyOf(code)) {
    Sky.Rain -> "Rain"
    Sky.Snow -> "Snow"
    Sky.Storm -> "Storms"
    Sky.Fog -> "Fog"
    else -> null
}

/**
 * The one thing about the coming hours worth a few words: when the rain ends
 * or starts, a frost, a clear night. Otherwise what it is like now.
 */
fun outlook(report: Report, now: Long, clock24: Boolean, locale: Locale = Locale.getDefault()): String {
    fun clock(at: Long) = SimpleDateFormat(if (clock24) "H:mm" else "h a", locale).format(Date(at))
    val ahead = report.hours.filter { it.at > now && it.at <= now + 12 * HOUR_MS }
    val falling = wet(report.code)
    if (falling != null) {
        // Rain that turns into a storm has not ended.
        val end = ahead.firstOrNull { wet(it.code) == null }
        return if (end != null) "$falling until ${clock(end.at)}" else describe(report.code)
    }
    ahead.firstOrNull { it.at <= now + 6 * HOUR_MS && wet(it.code) != null }?.let { return "${wet(it.code)} from ${clock(it.at)}" }
    // From two hours before dark until the sky gets light.
    val dark = ahead.dropWhile { it.isDay }.takeWhile { !it.isDay }
    val evening = !report.isDay || ahead.any { !it.isDay && it.at <= now + 2 * HOUR_MS }
    if (evening && dark.size >= 3) {
        if (report.temp > 0 && dark.any { it.temp <= 0 }) return "Frost by morning"
        if (skyOf(report.code) == Sky.Clear && dark.all { skyOf(it.code) == Sky.Clear }) return "Clear tonight"
    }
    return describe(report.code)
}
