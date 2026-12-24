package org.tvfreedom.core.tv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one place that starts, keeps and ends a clean-up, with the real engine and a TV made for tests. "Phone" and "TV" are both just callers. */
class DeskTest {
    private val ads = DeskOps.ADS
    private val reports = DeskOps.REPORTS
    private val cast = DeskOps.CAST
    private val updater = DeskOps.UPDATER
    private val vital = DeskOps.VITAL
    private val minute = 60_000L
    private val tv = DeskOps.tv()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun end() = scope.cancel()

    private var ops = DeskOps(tv)
    private var desk = Desk(ops, scope)
    private fun appStartsAgain() { ops = DeskOps(tv); ops.diary.woke(); desk = Desk(ops, scope) }
    private fun test(block: suspend () -> Unit) = runBlocking { desk.look(); block() }
    private suspend fun ok(asked: String?) = assertNull(desk.finished(asked))
    private suspend fun timeUp() { tv.pass(11 * minute); var n = 0; while (n++ < 50) tv.pass(ops.engine.tend() ?: break); desk.look() }

    @Test fun `started by a phone, kept on the TV`() = test {
        ok(desk.turnOff(setOf(ads, cast)))
        assertEquals(setOf(ads, cast), tv.off())
        ok(desk.keep())
        assertNull(ops.trial)
        assertEquals("2 apps stay off", desk.said)
        timeUp()
        assertEquals("kept", setOf(ads, cast), tv.off())
        assertEquals(setOf(ads, cast), desk.since.keys)
        ok(desk.back(setOf(cast)))
        assertEquals("cast is on again", desk.said)
        assertEquals(setOf(ads), tv.off())
        ok(desk.back())
        assertEquals(emptySet<String>(), tv.off())
        assertEquals(emptySet<String>(), desk.since.keys)
    }

    @Test fun `started on the TV, ended by a phone with its number`() = test {
        ok(desk.turnOff())
        assertEquals("only what has no known side effect", setOf(ads, reports), tv.off())
        ok(desk.endTrial(ops.trial!!.id))
        assertEquals(emptySet<String>(), tv.off())
        assertNull(ops.trial)
    }

    @Test fun `an answer to an older trial keeps nothing and ends nothing`() = test {
        ok(desk.turnOff(setOf(ads)))
        val old = ops.trial!!.id
        ok(desk.endTrial())
        ok(desk.turnOff(setOf(reports)))
        assertEquals(Desk.OVER, desk.keep(old))
        assertEquals(Desk.OVER, desk.endTrial(old))
        assertNotNull(ops.trial)
        assertEquals(setOf(reports), tv.off())
        timeUp()
        assertEquals("not kept, so it is on again", emptySet<String>(), tv.off())
        assertEquals(Desk.OVER, desk.keep())
        assertEquals(Desk.OVER, desk.endTrial())
    }

    @Test fun `two phones at once do one thing`() = test {
        val answers = listOf(desk.turnOff(setOf(ads)), desk.turnOff(setOf(reports)), desk.back(), desk.keep())
        assertEquals(null, answers[0])
        assertEquals(Desk.BUSY, answers[1])
        assertTrue(answers.drop(1).all { it != null })
        ok(null)
        assertEquals(setOf(ads), tv.off())
        val id = ops.trial!!.id
        val both = listOf(desk.keep(id), desk.endTrial(id))
        assertEquals(listOf(null, Desk.BUSY), both)
        ok(null)
        assertEquals("the first one counts", setOf(ads), tv.off())
        assertNotNull("a second trial can start after the first was kept", desk.plan)
        ok(desk.turnOff(setOf(reports)))
        assertTrue(desk.turnOff(setOf(cast))!!.startsWith("An earlier change"))
    }

    @Test fun `a name that is not offered stops the whole request`() = test {
        for (bad in listOf(vital, updater, "com.netflix.ninja", "org.tvfreedom.core", "a; reboot", "")) {
            assertEquals(bad, Desk.CHANGED, desk.turnOff(setOf(ads, bad)))
        }
        assertEquals("Choose at least one app first", desk.turnOff(emptySet()))
        assertEquals("nothing is off, so nothing can go on again", Desk.CHANGED, desk.back(setOf(ads)))
        assertEquals(Desk.CHANGED, desk.back(emptySet()))
        assertEquals(Desk.CHANGED, desk.turnOffUpdater(ads))
        assertEquals(emptySet<String>(), tv.off())
        assertTrue(tv.log.none { "disable-user" in it })
    }

    @Test fun `what the owner left out stays out, and only a choice of the clean-up is remembered`() = test {
        ok(desk.turnOff(setOf(ads, cast)))
        ok(desk.endTrial())
        assertEquals(setOf(reports), desk.staysOn)
        assertEquals(listOf(ads), desk.picked.map { it.pkg })
        appStartsAgain()
        desk.look()
        assertEquals(listOf(ads), desk.picked.map { it.pkg })
        ok(desk.turnOff(setOf(reports), remember = false))
        ok(desk.endTrial())
        assertEquals("Lock down does not change what was chosen", setOf(reports), desk.staysOn)
    }

    @Test fun `time runs out, and that is said until it was read`() = test {
        ok(desk.turnOff())
        assertNull(desk.ended)
        timeUp()
        assertEquals(emptySet<String>(), tv.off())
        assertEquals(Ending.TimeUp, desk.ended!!.how)
        assertEquals(2, desk.ended!!.count)
        appStartsAgain()
        assertEquals("also after the app starts again", Ending.TimeUp, desk.ended!!.how)
        desk.seen()
        assertNull(desk.ended)
    }

    @Test fun `what is off counts what tv-freedom turned off, also while the TV does not answer`() = test {
        tv.mark("off", cast)
        desk.look()
        assertEquals("the TV came with it off", emptyList<String>(), desk.off.map { it.pkg })
        ok(desk.turnOff(setOf(ads)))
        ok(desk.keep(ops.trial!!.id))
        desk.look()
        assertEquals(listOf(ads), desk.off.map { it.pkg })
        tv.linked = false
        tv.quiet = false
        appStartsAgain()
        desk.look()
        assertEquals(listOf(ads), desk.off.map { it.pkg })
    }

    @Test fun `a restart in the middle ends the trial`() = test {
        ok(desk.turnOff())
        tv.pass(2 * minute)
        tv.restart()
        appStartsAgain()
        tv.pass(minute)
        assertTrue("nothing is said before the apps are on again", desk.ended == null || tv.off().isEmpty())
        var n = 0
        while (n++ < 50) tv.pass(ops.engine.tend() ?: break)
        desk.look()
        assertEquals(emptySet<String>(), tv.off())
        assertEquals(Ending.Restart, desk.ended!!.how)
        tv.pass(20 * minute)
        tv.restart()
        appStartsAgain()
        assertEquals("a later restart does not make it a time that ran out", Ending.Restart, desk.ended!!.how)
    }

    @Test fun `nothing is called off, kept or on again that the TV does not show`() = test {
        // The TV says yes and does nothing.
        tv.lies = { "disable-user" in it }
        desk.finished(desk.turnOff(setOf(ads)))
        assertEquals("The TV kept ads on, so nothing was changed", desk.said)
        assertNull(ops.trial)
        tv.lies = { false }
        ok(desk.turnOff(setOf(ads)))
        tv.up = false
        tv.linked = false
        val problem = desk.finished(desk.keep())
        assertNotNull(problem)
        assertEquals("notkept", desk.notice!!.id)
        assertNull(desk.said)
        tv.up = true
        ok(desk.again(desk.notice!!))
        assertEquals("1 app stays off", desk.said)
        tv.mark("refuseOn", ads)
        assertNotNull(desk.finished(desk.back()))
        assertEquals("stuck", desk.notice!!.id)
        assertNull(desk.said)
    }

    @Test fun `without the link nothing starts`() = test {
        tv.up = false
        tv.linked = false
        assertNotNull(desk.finished(desk.turnOff()))
        assertEquals("closed", desk.notice!!.id)
        assertNull(ops.trial)
        assertFalse(desk.busy)
    }

    @Test fun `the maker's updater goes on trial like everything else`() = test {
        ok(desk.turnOffUpdater(updater))
        assertEquals(setOf(updater), tv.off())
        assertNotNull(ops.trial)
        timeUp()
        assertEquals(emptySet<String>(), tv.off())
    }
}
