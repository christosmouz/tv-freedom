package org.tvfreedom.core.tv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.home.filterMayBlock
import org.tvfreedom.core.home.heldBack
import org.tvfreedom.core.setup.minutesLeft
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch

class CleanupRulesTest {
    private val catalog = JSONArray(File("../../installer/internal/known/packages.json").readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun `a trial starts at ten minutes and shows none only when none are left`() {
        assertEquals(10, minutesLeft(600_000, 0))
        assertEquals("a page that looks a moment late", 10, minutesLeft(601_500, 0))
        assertEquals(10, minutesLeft(540_001, 0))
        assertEquals(9, minutesLeft(540_000, 0))
        assertEquals(1, minutesLeft(1, 0))
        assertEquals(0, minutesLeft(0, 0))
        assertEquals(0, minutesLeft(0, 5_000))
    }

    @Test fun `a condition nobody knows keeps the package on`() {
        fun check(requires: String?, there: Boolean) = Cleanup.standsIn(requires, home = there, assistant = there, youtube = there, screensaver = there)
        for (none in listOf(null, "")) assertTrue(check(none, false))
        for (known in listOf("home", "assistant", "youtube", "screensaver")) {
            assertTrue(known, check(known, true))
            assertFalse(known, check(known, false))
        }
        assertFalse(check("something new", true))
        for (e in catalog) assertTrue(e.getString("package"), check(e.optString("requires"), true))
    }

    @Test fun `a make can be left out, and one that is not known counts as left out`() {
        assertFalse(Cleanup.fits(listOf("NVIDIA"), "nvidia"))
        assertFalse(Cleanup.fits(listOf("NVIDIA"), ""))
        assertFalse(Cleanup.fits(listOf("NVIDIA"), null))
        assertTrue(Cleanup.fits(listOf("NVIDIA"), "TCL"))
        assertTrue(Cleanup.fits(emptyList(), null))
        assertEquals("NVIDIA", catalog.first { it.getString("package") == "com.google.android.tvrecommendations" }.getJSONArray("not_on").getString(0))
    }

    @Test fun `the engine knows every home screen the catalog may turn off`() {
        assertEquals(catalog.filter { it.optString("requires") == "home" }.map { it.getString("package") }.toSet(), CleanupEngine.HOMES.toSet())
    }

    @Test fun `everything the catalog marks as needed is critical`() {
        val keep = catalog.filter { it.optString("category") == "keep" }.map { it.getString("package") }
        assertTrue(keep.size >= 40)
        val names = Cleanup.needed(catalog.map { it.getString("package") to it.optString("category") })
        for (p in keep) assertTrue(p, Cleanup.isCritical(p, names))
        assertFalse(Cleanup.isCritical("com.tcl.assistant", names))
    }

    @Test fun `parts for speaking stay out of the main button`() {
        fun holder(right: Right, pkg: String) = Holder(right, pkg, pkg, taken = false, cameBack = false, note = null, change = Change("x", Change.OP, pkg, "RECORD_AUDIO", "allow", "deny"), preinstalled = true)
        val voice = setOf("com.tcl.micmanager")
        assertFalse(Lockdown.forMainButton(holder(Right.Mic, "com.tcl.micmanager"), emptySet(), voice))
        assertTrue(Lockdown.forMainButton(holder(Right.Mic, "com.maker.ads"), emptySet(), voice))
        assertFalse(Lockdown.forMainButton(holder(Right.Accessibility, "com.maker.ads"), emptySet(), voice))
    }

    @Test fun `the fourth start in two minutes follows three that did not last`() {
        var kept = ""
        for ((i, at) in listOf(10_000L, 40_000L, 80_000L).withIndex()) {
            val (next, failing) = Starts.next(kept, at, 7)
            assertFalse("start ${i + 1}", failing)
            kept = next
        }
        assertTrue(Starts.next(kept, 125_000, 7).second)
        assertFalse("too long ago", Starts.next(kept, 131_000, 7).second)
        assertFalse("the TV restarted", Starts.next(kept, 90_000, 8).second)
        assertEquals("counts again after it has acted", "", Starts.next(kept, 125_000, 7).first)
        assertFalse("damaged", Starts.next("x\n7\n7 a", 1, 7).second)
    }

    @Test fun `Google's setup pages are not closed by the Home button service`() {
        assertTrue(HomeKeyService.staysOpen("com.google.android.tungsten.setupwraith"))
        assertTrue(HomeKeyService.staysOpen("com.android.tv.settings"))
        assertFalse(HomeKeyService.staysOpen("com.google.android.apps.tv.launcherx"))
    }

    @Test fun `Home offers to turn the filter off only when it may be the reason`() {
        assertTrue(filterMayBlock(ours = true, connected = true, internet = false))
        assertFalse(filterMayBlock(ours = false, connected = true, internet = false))
        assertFalse(filterMayBlock(ours = true, connected = false, internet = false))
        assertFalse(filterMayBlock(ours = true, connected = true, internet = true))
    }

    @Test fun `Home has a line for everything that holds an undo up`() {
        assertNull(heldBack(Hold.None))
        for (h in Hold.entries - Hold.None) assertNotNull(h.name, heldBack(h))
    }

    @Test fun `Android asks when the app has to send its key, and not before`() {
        fun question(vararg parts: ByteArray): Boolean {
            val to = ByteArrayOutputStream()
            val q = TvShell.Question()
            val out = q.watch(to)
            for (p in parts) out.write(p)
            assertEquals("all of it goes through", parts.sumOf { it.size }, to.size())
            return q.put
        }
        val hello = "CNXN".toByteArray() + ByteArray(20)
        val signature = "AUTH".toByteArray() + byteArrayOf(2, 0, 0, 0) + ByteArray(300) { it.toByte() }
        val key = "AUTH".toByteArray() + byteArrayOf(3, 0, 0, 0) + ByteArray(700)
        assertFalse(question(hello, signature))
        assertTrue(question(hello, signature, key))
        assertTrue("in pieces", question(hello, signature, key.copyOfRange(0, 6), key.copyOfRange(6, 700)))
        assertTrue("right after a letter of its own", question("A".toByteArray(), key))
    }

    @Test fun `what Google's home waits for is said in words`() {
        assertEquals("After the next restart", Cleanup.homeFirst(works = true, forgets = false).first)
        assertEquals(3, listOf(false to false, true to true, true to false).map { (w, f) -> Cleanup.homeFirst(w, f).second }.toSet().size)
        assertEquals(3, listOf(false to false, true to true, true to false).map { (w, f) -> Cleanup.homeLater(w, f) }.toSet().size)
    }

    @Test fun `a command that hangs is ended by closing the link`() = runBlocking {
        val closed = CountDownLatch(1)
        val out = runCatching {
            TvShell.orClose(50, { closed.countDown() }) {
                closed.await()
                error("socket closed")
            }
        }
        assertEquals("socket closed", out.exceptionOrNull()?.message)
        assertEquals("quick ones are left alone", 5, TvShell.orClose(50, { error("closed") }) { 5 })
        assertEquals(60_000L, TvShell.limit("pm disable-user --user 0 a.b"))
        assertTrue(TvShell.limit("cat 'x' | pm install -r -S 700000000") > 60_000L)
    }

    @Test fun `work goes on when the page that asked for it is gone`() = runBlocking {
        val app = CoroutineScope(Dispatchers.Default)
        val done = CountDownLatch(1)
        val page = launch {
            Cleanup.outlive(app) {
                delay(100)
                done.countDown()
            }
        }
        yield()
        page.cancel()
        assertTrue(app.async { done.await(5, java.util.concurrent.TimeUnit.SECONDS) }.await())
    }

    @Test fun `an app that comes back from a trial did not come back by itself`() {
        assertEquals(setOf("kept"), Cleanup.seen(emptySet(), setOf("kept", "tried"), listOf("tried")))
        assertEquals("what was kept once stays known", setOf("kept", "tried"), Cleanup.seen(setOf("tried"), setOf("kept"), listOf("tried")))
        assertEquals("without a trial everything that is off counts", setOf("a", "b"), Cleanup.seen(setOf("a"), setOf("b"), emptyList()))
    }
}
