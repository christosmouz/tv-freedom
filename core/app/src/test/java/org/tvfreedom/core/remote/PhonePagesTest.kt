package org.tvfreedom.core.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.data.MemoryPrefs
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.settings.Choices
import org.tvfreedom.core.settings.Effects
import org.tvfreedom.core.tv.Desk
import org.tvfreedom.core.tv.DeskOps
import org.tvfreedom.core.tv.Found
import org.tvfreedom.core.tv.Leads
import org.tvfreedom.core.tv.LockPage
import org.tvfreedom.core.tv.LockPart
import org.tvfreedom.core.tv.LockRow
import org.tvfreedom.core.weather.Place

/** What a phone may ask for in Settings and in the clean-up, and what it is refused. */
class PhonePagesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun end() = scope.cancel()

    private fun ask(what: String, vararg more: Pair<String, Any>) = JSONObject().put("do", what).apply { more.forEach { (k, v) -> put(k, if (v is Collection<*>) JSONArray(v) else v) } }
    private fun JSONObject.list(name: String) = getJSONArray(name).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun `every page of settings answers a paired phone and nobody else`() {
        assertEquals(setOf("/api/settings", "/api/apps", "/api/cutoff", "/api/cleanup", "/api/lock", "/api/tv"), PhonePages.PATHS)
        WebRig().use { rig ->
            val phone = rig.phone()
            val assistant = mapOf("X-Tvf-Key" to rig.ring.newAssistant())
            rig.told.clear()
            for (path in PhonePages.PATHS) for (method in listOf("GET", "POST")) {
                val body = if (method == "POST") "{}" else ""
                rig.line().use { assertEquals("$method $path without a key", 401, it.ask(method, path, body = body).status) }
                rig.line().use { assertEquals("$method $path with a made-up key", 401, it.ask(method, path, mapOf("X-Tvf-Key" to "0".repeat(64)), body).status) }
                rig.line().use { assertEquals("$method $path for the assistant", 403, it.ask(method, path, assistant, body).status) }
                assertEquals("nothing got through", emptyList<String>(), rig.told.toList())
                rig.line().use { assertEquals("$method $path for a phone", 200, it.ask(method, path, phone, body).status) }
                assertEquals(listOf("Phone $method $path $body"), rig.told.toList())
                rig.told.clear()
            }
            // A page of another site cannot set our header, even in a paired phone's browser.
            for (path in PhonePages.PATHS) rig.line().use { assertEquals(403, it.ask("POST", path, phone + ("X-Tvf" to "0"), "{}").status) }
            assertEquals(emptyList<String>(), rig.told.toList())
        }
    }

    // Settings

    private val places = ArrayList<String>()
    private fun choices() = Choices(Prefs(MemoryPrefs(), { true }, { false }), object : Effects {
        override var wake = true
        override fun screensaverPicked() = Unit
        override fun placeChanged() { places += "moved" }
    })

    @Test fun `a phone can set every value of every choice, and reads back what is set`() {
        val c = choices()
        for (choice in PhonePages.plain(c).list("choices")) for (o in choice.list("options")) {
            val id = choice.getString("id")
            assertNull("$id ${o.getString("id")}", PhonePages.set(c, ask("set", "id" to id, "value" to o.getString("id"))))
            val now = PhonePages.plain(c).list("choices").first { it.getString("id") == id }
            assertEquals(o.getString("id"), now.getString("now"))
            assertEquals(o.getString("label"), now.getString("label"))
            assertEquals("the TV shows the same", o.getString("id"), c.of(id)!!.now)
        }
        assertNull(PhonePages.set(c, ask("name", "value" to "Alex\n\u0007")))
        assertEquals("Alex", PhonePages.plain(c).getString("name"))
        assertNull(PhonePages.set(c, ask("name", "value" to "")))
        assertEquals("", PhonePages.plain(c).getString("name"))
    }

    @Test fun `what is not on the list is refused and changes nothing`() {
        val c = choices()
        val before = PhonePages.plain(c).toString()
        for (bad in listOf(
            ask("set", "id" to "look", "value" to "nowhere"), ask("set", "id" to "adb_enabled", "value" to "0"), ask("set", "id" to "columns", "value" to "99"), ask("set"),
            ask("onboarded"), ask(""), JSONObject(), ask("town", "n" to 0), ask("town", "n" to -1), ask("town", "name" to "Riverton", "lat" to 1.0),
        )) assertNotNull("$bad", PhonePages.set(c, bad))
        assertEquals(before, PhonePages.plain(c).toString())
        assertEquals(emptyList<String>(), places)
    }

    @Test fun `a town is one of those the TV just offered`() {
        val c = choices()
        PhonePages.offer(listOf(Place("Riverton", "Wyoming", 43.02, -108.38), Place("Riverton", "Utah", 40.52, -111.94)))
        assertNotNull(PhonePages.set(c, ask("town", "n" to 2)))
        assertNull(PhonePages.set(c, ask("town", "n" to 1)))
        assertEquals("Utah", c.town!!.region)
        val shown = PhonePages.plain(c)
        assertEquals("Riverton", shown.getJSONObject("town").getString("name"))
        assertFalse("the place on the map stays on the TV", "40.52" in shown.toString())
        assertNull(PhonePages.set(c, ask("noTown")))
        assertNull(c.town)
        PhonePages.offer(emptyList())
        assertNotNull(PhonePages.set(c, ask("town", "n" to 0)))
    }

    // The clean-up

    private val tv = DeskOps.tv()
    private val ops = DeskOps(tv)
    private val desk = Desk(ops, scope)
    private fun page() = PhoneCleanup.state(desk, ops.trial, true, tv.wall(), "Later", false)
    private fun phone(what: String, vararg more: Pair<String, Any>) = PhoneCleanup.act(desk, ask(what, *more))
    private fun test(block: suspend () -> Unit) = runBlocking { desk.look(); block() }

    @Test fun `a whole clean-up from the phone`() = test {
        assertEquals("found", page().getString("page"))
        assertEquals(2, page().getInt("can"))
        assertEquals(listOf("reporting", "ads"), page().list("groups").map { it.getString("id") })
        val all = page().list("shelves").flatMap { it.list("apps") }
        assertEquals("only the first ones are picked", setOf(DeskOps.ADS, DeskOps.REPORTS), all.filter { it.getBoolean("on") }.map { it.getString("id") }.toSet())

        val r = PhoneCleanup.review(desk, setOf(DeskOps.ADS, DeskOps.CAST), listOf("Netflix"))!!
        assertEquals(2, r.getInt("count"))
        assertEquals("Because of cast", r.list("stops").single().getString("because"))
        assertEquals("looking changes nothing", emptySet<String>(), tv.off())

        assertNull(phone("try", "ids" to listOf(DeskOps.ADS, DeskOps.CAST)))
        assertEquals("nothing is called off before it was read back", "busy", page().getString("page"))
        assertFalse(page().has("trial"))
        assertNull(desk.finished(null))
        assertEquals("trial", page().getString("page"))
        val trial = page().getJSONObject("trial")
        assertEquals(2, trial.getInt("count"))
        assertEquals("It stops", trial.getJSONArray("expected").getString(0))

        assertNull(phone("keep", "trial" to trial.getString("id")))
        assertNull(desk.finished(null))
        assertEquals("2 apps stay off", page().getString("said"))
        assertEquals(setOf(DeskOps.ADS, DeskOps.CAST), page().list("days").flatMap { it.list("apps") }.map { it.getString("id") }.toSet())
        assertEquals(listOf(DeskOps.CAST), page().list("symptoms").first { it.getString("id") == "cast" }.list("apps").map { it.getString("id") })
        assertNull(phone("back", "ids" to listOf(DeskOps.CAST)))
        assertNull(desk.finished(null))
        assertEquals(setOf(DeskOps.ADS), tv.off())
        assertNull(phone("backAll"))
        assertNull(desk.finished(null))
        assertEquals(emptySet<String>(), tv.off())
    }

    @Test fun `started by the phone, answered on the TV, and the other way round`() = test {
        assertNull(phone("try", "ids" to listOf(DeskOps.ADS)))
        assertNull(desk.finished(null))
        val old = page().getJSONObject("trial").getString("id")
        assertNull(desk.finished(desk.endTrial()))
        assertEquals("the phone that was slower is told", Desk.OVER, phone("keep", "trial" to old))
        assertEquals(emptySet<String>(), tv.off())
        assertNull(desk.finished(desk.turnOff(setOf(DeskOps.REPORTS))))
        assertEquals("an answer to the old trial does not count for the new one", Desk.OVER, phone("keep", "trial" to old))
        assertEquals(Desk.OVER, phone("end", "trial" to old))
        assertNull(phone("end", "trial" to page().getJSONObject("trial").getString("id")))
        assertNull(desk.finished(null))
        assertEquals(emptySet<String>(), tv.off())
    }

    @Test fun `a phone names nothing the plan does not hold, and cannot skip the trial`() = test {
        for (bad in listOf(DeskOps.VITAL, DeskOps.UPDATER, "com.netflix.ninja", "a; reboot", "")) {
            assertEquals(bad, Desk.CHANGED, phone("try", "ids" to listOf(DeskOps.ADS, bad)))
            assertNull(PhoneCleanup.review(desk, setOf(bad), emptyList()))
        }
        assertNotNull("nothing chosen is not everything", phone("try"))
        assertNotNull(phone("try", "ids" to emptyList<String>()))
        assertEquals("a trial has to be named", Desk.OVER, phone("keep"))
        for (what in listOf("off", "disable", "", "turnOff")) assertEquals(PhoneCleanup.UNKNOWN, phone(what, "ids" to listOf(DeskOps.ADS)))
        assertEquals(emptySet<String>(), tv.off())
        assertNull(phone("try", "ids" to listOf(DeskOps.ADS)))
        assertNull(desk.finished(null))
        assertEquals("a missing number keeps nothing", Desk.OVER, phone("keep"))
        assertEquals(Desk.OVER, phone("end"))
        assertNotNull("one trial at a time", phone("try", "ids" to listOf(DeskOps.REPORTS)))
        assertNotNull(ops.trial)
        assertTrue(phone("back", "ids" to listOf(DeskOps.REPORTS)) == Desk.CHANGED)
        assertEquals(setOf(DeskOps.ADS), tv.off())
    }

    // Lock down

    @Test fun `Lock down is written down row by row, with what a phone cannot do`() {
        val page = LockPage(
            listOf(LockRow("scan", "Scan again", status = "Checked just now", leads = Leads.Act)),
            listOf(LockPart("ways", "Ways in", "", listOf(LockRow("debugging", "Network debugging", "", "Open", Found.Open, Leads.Act, ask = "The phone remote stops", byPhone = false)))),
        )
        val o = PhoneCleanup.lock(page, null, null, listOf("Does") to listOf("Risks"))
        assertEquals("0 closed, 1 open", o.getString("summary"))
        assertEquals("Checked just now", o.list("top").single().getString("status"))
        val row = o.list("parts").single().list("rows").single()
        assertFalse(row.getBoolean("phone"))
        assertEquals("The phone remote stops", row.getString("ask"))
        assertTrue(PhoneCleanup.lock(null, "scan", null, null).getBoolean("looking"))
    }
}
