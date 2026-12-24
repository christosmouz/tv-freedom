package org.tvfreedom.core.tv

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CleanupViewTest {
    private val catalog = JSONArray(File("../../installer/internal/known/packages.json").readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun words(a: JSONArray?) = a?.let { (0 until a.length()).map(a::getString) }.orEmpty()
    private fun app(name: String, category: String = "ads", vararg affects: String, breaks: String = "") = Bloat("x.$name", name, category, "", affects = affects.toList(), breaks = breaks)

    @Test fun `the first list never holds an app with a known side effect`() {
        assertTrue(Cleanup.picked(null, emptyList()))
        assertTrue(Cleanup.picked("", emptyList()))
        assertFalse(Cleanup.picked("", listOf("cast")))
        assertFalse(Cleanup.picked("home", emptyList()))
        assertFalse(Cleanup.picked("something new", emptyList()))
        for (e in catalog.filter { it.optString("level") == "standard" }) {
            val affects = words(e.optJSONArray("affects"))
            assertEquals(e.getString("package"), affects.isEmpty() && e.optString("requires").isEmpty(), Cleanup.picked(e.optString("requires"), affects))
            // Whoever stops working gets a sentence about it.
            if (affects.isNotEmpty()) assertTrue(e.getString("package"), e.optString("breaks").isNotBlank())
        }
    }

    @Test fun `the app knows every word the catalog uses`() {
        val known = Area.entries.map { it.id }.toSet()
        for (e in catalog) assertTrue(e.getString("package"), known.containsAll(words(e.optJSONArray("affects"))))
        assertEquals(Area.Other, Area.of("a word from later"))
    }

    @Test fun `every area is asked about when something no longer works`() =
        assertEquals(Area.entries.toSet(), Symptom.entries.flatMap { it.areas.toList() }.toSet())

    @Test fun `every app is on one shelf, once`() {
        val plan = CleanupPlan(
            listOf(app("a"), app("b", "acr"), app("c", "bloat")), emptyList(), emptyList(),
            listOf(app("d"), app("e", "ads", "cast"), app("f", "ads", "voice", "cast")), later = listOf(app("home", "launcher", "home")),
        )
        val shelves = shelves(plan)
        assertEquals(listOf("b", "a", "c", "d"), shelves.filter { !it.mayStop }.flatMap { s -> s.apps.map { it.label } })
        assertEquals(listOf("cast" to listOf("e"), "voice" to listOf("f"), "home" to listOf("home")), shelves.filter { it.mayStop }.map { s -> s.id to s.apps.map { it.label } })
        assertEquals(3, mayStop(plan))
    }

    @Test fun `the review names what may stop and counts the rest`() {
        val plan = CleanupPlan(listOf(app("a"), app("b", "acr")), emptyList(), emptyList(), listOf(app("e", "ads", "cast", breaks = "Casting stops"), app("g", "ads", "cast", breaks = "Casting stops")))
        val r = review(plan, setOf("x.a", "x.b", "x.e", "x.g", "not.there"), listOf("Netflix", "Prime Video"))
        assertEquals(4, r.count)
        assertEquals(1, r.stops.size)
        assertEquals(listOf("e", "g"), r.stops[0].because)
        assertEquals("Nothing is known for the other 2. The ten minutes are there to make sure.", r.rest)
        assertEquals("Netflix, the keyboard, the TV\u2019s settings and this home screen", r.stays)
        assertEquals(listOf("Recognition", "Ads", "Other"), r.goes.map { it.first })
        assertEquals("Nothing that is known. The ten minutes are there to make sure.", review(plan, setOf("x.a")).rest)
    }

    @Test fun `apps that are off come by the day they went off`() {
        val off = listOf(app("a"), app("b"), app("c"), app("d"))
        val days = offDays(off, mapOf("x.a" to 100L, "x.b" to 200L), setOf("x.a", "x.b", "x.c")) { "day $it" }
        assertEquals(listOf("day 200", "day 100", "Date not known", "Off before tv-freedom"), days.map { it.title })
        assertEquals("a list that could not be read accuses nobody", listOf("Date not known"), offDays(off, emptyMap(), null).map { it.title })
        assertEquals(listOf("a", "b", "c"), ourOff(off, setOf("x.a", "x.b", "x.c")).map { it.label })
        assertEquals(4, ourOff(off, null).size)
    }

    @Test fun `the word before an uninstall is only said when nothing would bring the apps back`() {
        val S = TvShell.State.entries
        for (link in S) assertFalse("nothing is off", needsCare(0, false, link))
        for (link in S) assertTrue("the engine says there is no guard", needsCare(1, false, link))
        assertFalse(needsCare(1, null, TvShell.State.Ready))
        assertFalse(needsCare(1, true, TvShell.State.Ready))
        assertFalse("not tried yet says nothing", needsCare(1, null, TvShell.State.Idle))
        assertTrue("debugging is closed", needsCare(1, null, TvShell.State.Off))
        assertTrue("asked after a restart, not answered", needsCare(1, null, TvShell.State.Asking) && needsCare(1, null, TvShell.State.Refused))
    }

    @Test fun `the likeliest cause comes first`() {
        val off = listOf(app("vague", "ads", "voice", "cast"), app("clear", "ads", "cast"), app("else", "ads", "usb"))
        assertEquals(listOf("clear", "vague"), suspects(off, Symptom.Casting).map { it.label })
        assertEquals(emptyList<Bloat>(), suspects(off, Symptom.Internet))
    }

    @Test fun `when it was checked is said plainly`() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 24, 21, 50, 0) }.timeInMillis
        val min = 60_000L
        assertEquals("Not checked yet", checked(null, now, true))
        assertEquals("Checked just now", checked(now - 5_000, now, true))
        assertEquals("Checked 5 min ago", checked(now - 5 * min, now, true))
        assertEquals("Checked today at 19:50", checked(now - 120 * min, now, true))
        assertEquals("Checked today at 7:50 PM", checked(now - 120 * min, now, false))
        assertEquals("Checked on 23 December at 21:50", checked(now - 24 * 60 * min, now, true))
        assertTrue("a clock that was set back", checked(now + 5 * min, now, true).startsWith("Checked on"))
    }

    @Test fun `a result is said only for what was read back`() {
        val name = { p: String -> p.substringAfter('.') }
        assertEquals("a is on again", said(Outcome(back = listOf("x.a")), name))
        assertEquals("Both apps are on again", said(Outcome(back = listOf("x.a", "x.b")), name))
        assertTrue(said(Outcome(back = listOf("x.a"), stillOff = listOf("x.b")), name).startsWith("1 app is still off. b did not turn on"))
        assertEquals("The time was already up, so the apps are on again", kept(Outcome(back = listOf("x.a"))))
        assertNull(trouble(Outcome(turnedOff = listOf("x.a")), null, true, name))
        assertEquals("stuck", trouble(Outcome(stillOff = listOf("x.a")), null, true, name)!!.id)
        assertEquals("notimer", trouble(Outcome(why = Why.NoTimer), null, true, name)!!.id)
    }

    @Test fun `a part without a name shows under what the catalog calls it`() {
        assertEquals("Ad screen" to "Shows ads", Cleanup.titled("Ad screen: shows ads"))
        assertEquals("Shows ads" to "Nobody asked", Cleanup.titled("Shows ads. Nobody asked"))
        assertEquals("Part of this TV" to "", Cleanup.titled(""))
    }
}
