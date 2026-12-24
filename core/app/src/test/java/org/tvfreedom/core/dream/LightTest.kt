package org.tvfreedom.core.dream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.weather.Place
import org.tvfreedom.core.weather.Report
import java.time.Instant
import kotlin.math.abs

class LightTest {
    private fun at(time: String) = Instant.parse(time).toEpochMilli()
    private val athens = Place("Athens", "", 37.98, 23.73)
    private fun report(code: Int) = Report(0, 10.0, code, true, emptyList())

    @Test
    fun sunStandsWhereItDoes() {
        // Noon at midsummer: 90 - 37.98 + 23.44.
        assertEquals(75.5, Heavens.sun(at("2026-06-21T10:27:00Z"), 37.98, 23.73).height, 0.3)
        assertEquals(28.6, Heavens.sun(at("2026-12-21T10:23:00Z"), 37.98, 23.73).height, 0.3)
        // At the equator on the equinox it is overhead.
        assertEquals(90.0, Heavens.sun(at("2026-03-20T12:07:00Z"), 0.0, 0.0).height, 0.5)
        // Sydney at its own noon in winter.
        assertEquals(32.7, Heavens.sun(at("2026-06-21T01:57:00Z"), -33.87, 151.21).height, 0.3)
    }

    @Test
    fun sunRisesAndSetsOnTime() {
        // Athens on 24 December 2026: up at 07:38, down at 17:10, local time. The almanac's sun is then 0.83 below.
        val up = Heavens.sun(at("2026-12-24T05:38:00Z"), 37.98, 23.73)
        val down = Heavens.sun(at("2026-12-24T15:10:00Z"), 37.98, 23.73)
        assertEquals(-0.8, up.height, 0.6)
        assertEquals(-0.8, down.height, 0.6)
        assertEquals(0.0, up.across, 0.03)
        assertEquals(1.0, down.across, 0.03)
    }

    @Test
    fun moonHasItsRealPhase() {
        fun off(time: String, phase: Double) = abs((Heavens.phase(at(time)) - phase + 1.5) % 1.0 - 0.5)
        // From the almanac. An hour is 0.0014 of a turn; this stays within a third of a day.
        for (full in listOf("2024-01-25T17:54:00Z", "2025-11-05T13:19:00Z", "2026-12-24T01:28:00Z")) assertTrue(full, off(full, 0.5) < 0.012)
        for (new in listOf("2024-04-08T18:21:00Z", "2026-02-17T12:01:00Z", "2026-08-12T17:37:00Z")) assertTrue(new, off(new, 0.0) < 0.012)
        assertTrue(off("2024-01-18T03:53:00Z", 0.25) < 0.02) // first quarter
        assertTrue(off("2024-02-02T23:18:00Z", 0.75) < 0.02) // last quarter
    }

    @Test
    fun lightFollowsTheHour() {
        fun light(time: String) = Light.of(at(time), athens, null)
        assertEquals(1f, light("2026-12-24T22:00:00Z").night, 0f)
        assertEquals(1f, light("2026-12-24T10:20:00Z").day, 0f)
        val dusk = light("2026-12-24T14:55:00Z")
        assertTrue(dusk.day < 0.2f && dusk.night < 0.2f && dusk.dawn == 0f)
        assertEquals(1f, light("2026-12-24T06:00:00Z").dawn, 0f)
    }

    @Test
    fun rainIsNeverMadeUp() {
        val now = at("2026-12-24T10:20:00Z")
        assertEquals(0f, Light.of(now, null, null).rain, 0f)
        assertEquals(0f, Light.of(now, athens, null).rain, 0f)
        // A report left over from a town that has been switched off.
        assertEquals(0f, Light.of(now, null, report(63)).rain, 0f)
        assertEquals(0f, Light.of(now, athens, report(3)).rain, 0f)
        assertEquals(0f, Light.of(now, athens, report(73)).rain, 0f)
        assertTrue(Light.of(now, athens, report(51)).rain > 0)
        assertEquals(1f, Light.of(now, athens, report(65)).rain, 0f)
        assertEquals(1f, Light.of(now, athens, report(95)).rain, 0f)
        assertEquals(1f, Light.of(now, athens, report(75)).snow, 0f)
        assertEquals(1f, Light.of(now, athens, report(45)).fog, 0f)
    }

    @Test
    fun changesAreGradual() {
        val dry = Light.of(at("2026-12-24T10:20:00Z"), athens, report(0))
        val wet = Light.of(at("2026-12-24T10:20:00Z"), athens, report(65))
        assertTrue(dry.farFrom(wet))
        assertEquals(0.5f, dry.towards(wet, 0.5f).rain, 0.001f)
        assertFalse(dry.farFrom(Light.of(at("2026-12-24T10:20:30Z"), athens, report(0))))
    }

    @Test
    fun colours() {
        assertEquals(0xFF7F7F7F.toInt(), mix(0xFF000000.toInt(), 0xFFFEFEFE.toInt(), 0.5f))
        assertEquals(0x80123456.toInt(), 0xFF123456.toInt().alpha(0.5f))
    }
}
