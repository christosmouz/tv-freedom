package org.tvfreedom.core.weather

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

class OutlookTest {
    private val zone = TimeZone.getDefault()
    @Before fun athens() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Athens"))
    @After fun back() = TimeZone.setDefault(zone)

    /** An answer as Open-Meteo gives it, from midnight on 24 December in a town two hours ahead of universal time. */
    private fun body(code: Int, temp: Double, day: Boolean, hours: (Int) -> Triple<Double, Int, Boolean>, offset: Int = 7200): String {
        val h = (0 until 48).map(hours)
        val times = (0 until 48).joinToString(",") { "\"2026-12-${24 + it / 24}T%02d:00\"".format(it % 24) }
        return """{"utc_offset_seconds":$offset,"current":{"temperature_2m":$temp,"weather_code":$code,"is_day":${if (day) 1 else 0}},
            "hourly":{"time":[$times],"temperature_2m":[${h.joinToString(",") { "${it.first}" }}],"weather_code":[${h.joinToString(",") { "${it.second}" }}],"is_day":[${h.joinToString(",") { if (it.third) "1" else "0" }}]},
            "daily":{"time":["2026-12-24"],"weather_code":[$code],"temperature_2m_max":[14.0],"temperature_2m_min":[6.0]}}"""
    }

    private fun light(h: Int) = h % 24 in 8..16
    private fun local(hour: Int, minute: Int = 0) = java.time.LocalDateTime.of(2026, 12, 24, hour, minute).toInstant(java.time.ZoneOffset.ofHours(2)).toEpochMilli()
    private fun says(body: String, now: Long, clock24: Boolean = true) = outlook(Weather.parse(body, now), now, clock24, Locale.US)

    @Test
    fun readsTheHours() {
        val r = Weather.parse(body(61, 12.0, true, { Triple(it.toDouble(), 61, light(it)) }), 5)
        assertEquals(48, r.hours.size)
        assertEquals(local(0), r.hours[0].at)
        assertEquals(13.0, r.hours[13].temp, 0.0)
        assertTrue(r.hours[13].isDay && !r.hours[20].isDay)
        assertEquals(1, r.days.size)
    }

    @Test
    fun readsAForecastKeptByAnOlderVersion() {
        val old = """{"current":{"temperature_2m":9.5,"weather_code":2,"is_day":1},"daily":{"time":["2026-12-24"],"weather_code":[2],"temperature_2m_max":[14.0],"temperature_2m_min":[6.0]}}"""
        val r = Weather.parse(old, 5)
        assertTrue(r.hours.isEmpty())
        assertEquals("Partly cloudy", outlook(r, local(12), true, Locale.US))
    }

    @Test
    fun leavesOutHoursWithNothingInThem() {
        val some = """{"utc_offset_seconds":0,"current":{"temperature_2m":9.5,"weather_code":2,"is_day":1},"hourly":{"time":["2026-12-24T00:00","2026-12-24T01:00"],"temperature_2m":[1.0,null],"weather_code":[0,null],"is_day":[0,0]},
            "daily":{"time":[],"weather_code":[],"temperature_2m_max":[],"temperature_2m_min":[]}}"""
        assertEquals(1, Weather.parse(some, 5).hours.size)
    }

    @Test
    fun rainEndsAndStarts() {
        val until14 = body(61, 12.0, true, { Triple(12.0, if (it < 14) 61 else 3, light(it)) })
        assertEquals("Rain until 14:00", says(until14, local(11, 42)))
        assertEquals("Rain until 2 PM", says(until14, local(11, 42), clock24 = false))
        assertEquals("Fog until 9:00", says(body(45, 6.0, true, { Triple(6.0, if (it < 9) 45 else 1, light(it)) }), local(7, 24)))
        // A storm in the middle does not end the rain.
        assertEquals("Rain until 18:00", says(body(63, 12.0, true, { Triple(12.0, if (it == 13) 95 else if (it < 18) 63 else 3, light(it)) }), local(11)))
        assertEquals("Rain", says(body(63, 12.0, true, { Triple(12.0, 63, light(it)) }), local(11)))
        assertEquals("Rain from 15:00", says(body(3, 12.0, true, { Triple(12.0, if (it >= 15) 61 else 3, light(it)) }), local(11)))
        // Too far off to mention.
        assertEquals("Cloudy", says(body(3, 12.0, true, { Triple(12.0, if (it >= 20) 61 else 3, light(it)) }), local(11)))
    }

    @Test
    fun theNightAhead() {
        val clear = body(0, 16.0, true, { Triple(9.0, 0, light(it)) })
        assertEquals("Clear tonight", says(clear, local(16, 30)))
        assertEquals("Clear", says(clear, local(11)))
        val frost = body(0, 7.0, false, { Triple(if (it in 28..30) -1.0 else 5.0, 0, light(it)) })
        assertEquals("Frost by morning", says(frost, local(23, 18)))
        assertEquals("Partly cloudy", says(body(2, 14.0, true, { Triple(14.0, 2, light(it)) }), local(11, 42)))
    }

    @Test
    fun aTownInAnotherTimeZone() {
        // 14:00 in a town on universal time is 16:00 on this TV's clock.
        val far = body(61, 12.0, true, { Triple(12.0, if (it < 14) 61 else 3, light(it)) }, offset = 0)
        assertEquals("Rain until 16:00", says(far, local(13)))
    }
}
