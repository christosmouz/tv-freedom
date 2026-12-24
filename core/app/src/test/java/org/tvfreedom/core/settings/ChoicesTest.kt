package org.tvfreedom.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.data.MemoryPrefs
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.ui.Pages
import org.tvfreedom.core.weather.Place

class ChoicesTest {
    private class Told : Effects {
        override var wake = true
        val calls = ArrayList<String>()
        override fun screensaverPicked() { calls += "screensaver" }
        override fun placeChanged() { calls += "place" }
    }

    private val sp = MemoryPrefs()
    private val told = Told()
    private fun prefs() = Prefs(sp, { true }, { false })
    private fun choices(p: Prefs = prefs()) = Choices(p, told)

    @Test fun `every value of every setting can be set, is read back, and is still there after a restart`() {
        val c = choices()
        assertEquals("no id twice", c.all.size, c.all.map { it.id }.toSet().size)
        for (choice in c.all) {
            assertTrue(choice.id, choice.options.size > 1)
            assertTrue("${choice.id} starts on one of its values", choice.options.any { it.id == choice.now })
            for (o in choice.options.reversed()) {
                assertTrue("${choice.id} ${o.id}", choice.set(o.id))
                assertEquals(o.id, choice.now)
                assertEquals(o.label, choice.label)
                assertEquals("${choice.id} after a restart", o.id, choices().of(choice.id)!!.now)
            }
        }
    }

    @Test fun `a value that is not offered changes nothing`() {
        val c = choices()
        val before = c.all.map { it.now }
        val kept = HashMap(sp.map)
        for (choice in c.all) for (bad in listOf("", "On", "7", "../x", "<b>", "null", choice.now + " ")) assertFalse("${choice.id} $bad", choice.set(bad))
        assertEquals(before, c.all.map { it.now })
        assertEquals(kept, sp.map)
        assertNull(c.of("onboarded"))
        assertNull(c.of("cut_off"))
    }

    @Test fun `a press on the TV goes round through all of them`() {
        for (choice in choices().all) {
            val start = choice.now
            val seen = choice.options.map { choice.now.also { choice.next() } }
            assertEquals(choice.id, choice.options.map { it.id }.toSet(), seen.toSet())
            assertEquals(choice.id, start, choice.now)
        }
    }

    @Test fun `an update keeps every setting, under the key it always had`() {
        val old = mapOf(
            "greeting" to false, "wash" to false, "columns" to 6, "name" to "Sam", "look" to "forest", "clock24" to false,
            "weather_place" to Place("Bern", "Bern, Switzerland", 46.9, 7.4).encode(), "fahrenheit" to true, "screensaver" to "silk",
            "screensaver_time" to false, "screensaver_weather" to false, "onboarded" to true, "favorites" to "a\nb", "order" to "b\na",
            "hidden" to setOf("x"), "cut_off" to setOf("y"),
        )
        sp.map += old
        val p = prefs()
        val c = choices(p)
        assertEquals("forest", c.look.now)
        assertEquals("6", c.columns.now)
        assertEquals("12", c.clock.now)
        assertEquals("f", c.units.now)
        for (off in listOf(c.greeting, c.glow, c.screensaverTime, c.screensaverWeather)) assertEquals(off.id, "off", off.now)
        assertEquals("silk", sp.getString("screensaver", null))
        assertEquals("Sam", c.name)
        assertEquals("Bern", c.town!!.name)
        assertEquals(listOf("a", "b"), p.favorites)
        assertEquals(listOf("b", "a"), p.order)
        assertEquals(setOf("x"), p.hidden)
        assertEquals(setOf("y"), p.cutOff)
        // What is new starts with how it was.
        assertEquals("color", c.pages.now)
        assertEquals("normal", c.text.now)
        assertEquals("nothing was rewritten", old, sp.map.filterKeys { it in old })
    }

    @Test fun `without a choice the clock is as the TV has it, and a TV set up before keeps its screensaver`() {
        assertEquals("24", choices().clock.now)
        assertEquals("12", Choices(Prefs(MemoryPrefs(), { false }, { false }), told).clock.now)
        assertEquals("sky", Prefs(MemoryPrefs(), { true }, { false }).screensaver)
        assertEquals("ambient", Prefs(MemoryPrefs(), { true }, { true }).screensaver)
        assertEquals("ambient", Prefs(MemoryPrefs("name" to "x"), { true }, { false }).screensaver)
    }

    @Test fun `the name stays one short line`() {
        val c = choices()
        assertEquals("Sam and Kim", c.rename("  Sam and\n\u0007 Kim ").replace("  ", " "))
        assertEquals(Prefs.MAX_NAME, c.rename("x".repeat(500)).length)
        assertEquals("<b>", c.rename("<b>"))
        assertEquals("", c.rename("   "))
        assertEquals("", choices().name)
    }

    @Test fun `the screensaver and the town do what belongs to them, once`() {
        val c = choices()
        c.screensaver.set(c.screensaver.now)
        assertEquals(emptyList<String>(), told.calls)
        c.screensaver.next()
        c.moveTo(Place("Bern", "Bern, Switzerland", 46.9, 7.4))
        assertEquals("Bern", c.town!!.name)
        c.moveTo(null)
        assertNull(c.town)
        assertEquals(listOf("screensaver", "place", "place"), told.calls)
    }

    @Test fun `by time, pages are light by day and dark by night, and the sun of the town decides`() {
        fun at(hour: Int) = java.util.Calendar.getInstance().apply { set(2026, 11, 24, hour, 0, 0) }.timeInMillis
        assertEquals(Pages.Dark, Pages.Time.at(at(6), null))
        assertEquals(Pages.Light, Pages.Time.at(at(7), null))
        assertEquals(Pages.Light, Pages.Time.at(at(18), null))
        assertEquals(Pages.Dark, Pages.Time.at(at(19), null))
        val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        fun utc(month: Int, hour: Int) = utc.apply { clear(); set(2026, month, 21, hour, 0, 0) }.timeInMillis
        val north = Place("Tromso", "Norway", 69.6, 18.9)
        assertEquals("noon in the polar night", Pages.Dark, Pages.Time.at(utc(11, 11), north))
        assertEquals("midnight in the polar day", Pages.Light, Pages.Time.at(utc(5, 23), north))
        for (fixed in listOf(Pages.Color, Pages.Light, Pages.Dark)) assertEquals(fixed, fixed.at(at(3), north))
    }
}
