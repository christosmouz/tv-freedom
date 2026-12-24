package org.tvfreedom.core.tv

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CleanupEngineTest {
    private val a = "com.maker.ads"
    private val b = "com.maker.reports"
    private val google = "com.google.android.apps.tv.launcherx"
    private val both = listOf(a, b)
    private val minute = 60_000L

    /** A TV that has shown before that the link comes back after a restart. */
    private fun tv() = FakeTv(a, b, google).apply { prefs += mapOf("link_proven" to "1", "link_boot" to "$boot") }
    private fun FakeTv.engine() = CleanupEngine(this) { it == "com.maker.tuner" }.also { engine = it }
    private fun FakeTv.guards() = acting().size

    /** Google's home and another app are off for good, and the guard runs. */
    private suspend fun cleaned(tv: FakeTv = tv()) = tv.also { it.engine().run { turnOff(listOf(google, a)); keep(); rounds(it, minute) } }
    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    /** The app does its rounds until nothing is left to do, or [limit] has gone by. */
    private suspend fun CleanupEngine.rounds(tv: FakeTv, limit: Long = 30 * minute) {
        val end = tv.elapsed + limit
        while (tv.elapsed < end) tv.pass(tend() ?: return)
    }

    /** Nothing is off and nothing remembers a trial or an undo. */
    private fun clean(tv: FakeTv, e: CleanupEngine, at: String = "", listed: Boolean = false) {
        assertEquals("$at: off", emptySet<String>(), tv.off())
        // The TV's own timer leaves the names on the list. They are on, so putting them back again changes nothing.
        if (!listed) assertEquals("$at: list", emptyList<String>(), tv.list())
        assertEquals("$at: trial files", emptyList<String>(), tv.trials())
        assertNull("$at: trial", e.trial)
        assertNull("$at: still to do", tv.prefs[CleanupEngine.WANT])
        assertEquals("$at: hold", Hold.None, e.hold)
    }

    @Test fun `on trial, kept, and put back`() = test {
        val tv = tv()
        val e = tv.engine()
        val out = e.turnOff(both)
        assertTrue(out.worked)
        assertEquals(both, out.turnedOff)
        assertEquals(both.toSet(), tv.off())
        assertEquals(both, e.trial!!.packages)
        assertEquals(10, Cleanup.minutes(e.trial!!.left))
        assertEquals(both, e.keep().turnedOff)
        assertNull(e.trial)
        tv.pass(20 * minute)
        assertEquals("kept", both.toSet(), tv.off())
        val back = e.putBack()
        assertTrue(back.worked)
        clean(tv, e)
    }

    @Test fun `without a yes the TV undoes it, and the page hears so only then`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.pass(9 * minute)
        e.rounds(tv, 1)
        assertEquals(0, e.ranOut)
        tv.pass(minute)
        assertEquals("the TV's own timer", emptySet<String>(), tv.off())
        e.rounds(tv)
        assertEquals(1, e.ranOut)
        assertNull(e.trial)
    }

    // H1

    @Test fun `an undo that does not reach the TV keeps the trial and does not claim anything`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.endProcesses()
        tv.up = false
        val out = e.putBack(e.trial!!.packages)
        assertFalse(out.worked)
        assertEquals(both, out.stillOff)
        assertNotNull(out.problem)
        assertNotNull(e.trial)
        tv.up = true
        e.rounds(tv)
        clean(tv, e)
    }

    @Test fun `a clean-up that loses the link does not say everything was put back`() = test {
        val tv = tv()
        val e = tv.engine()
        tv.lies = { if (it.endsWith("disable-user --user 0 $b")) { tv.up = false; tv.linked = false }; false }
        val out = e.turnOff(both)
        assertEquals(Why.Lost, out.why)
        assertTrue(a in out.stillOff)
        assertFalse(out.problem!!.contains("Everything was put back"))
        tv.up = true
        e.rounds(tv)
        clean(tv, e)
    }

    @Test fun `a package that does not come back is never called back`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.mark("refuseOn", b)
        val out = e.putBack(both)
        assertEquals(listOf(a), out.back)
        assertEquals(listOf(b), out.stillOff)
        assertEquals("the way back is kept", listOf(b), tv.list())
        assertNotNull(e.trial)
        e.rounds(tv, 5 * minute)
        assertEquals(Hold.Refused, e.hold)
        File(tv.dir("refuseOn"), b).delete()
        e.rounds(tv)
        clean(tv, e)
    }

    // H2

    @Test fun `debugging switched off during a trial takes the timer, and the app finishes`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.endProcesses()
        tv.up = false
        tv.debuggingOff = true
        tv.pass(11 * minute)
        assertEquals("the timer is gone", both.toSet(), tv.off())
        e.rounds(tv, 5 * minute)
        assertEquals(Hold.DebuggingOff, e.hold)
        assertEquals(0, e.ranOut)
        tv.up = true
        tv.debuggingOff = false
        e.rounds(tv)
        clean(tv, e)
        assertEquals(1, e.ranOut)
    }

    @Test fun `after a restart or an update of the app the trial goes on from disk`() = test {
        for (restart in listOf(true, false)) {
            val tv = tv()
            tv.engine().turnOff(both)
            if (restart) tv.restart() else tv.endProcesses()
            val e = tv.engine() // a new process knows only what is on disk
            if (!restart) {
                e.tend()
                assertEquals("time is not up yet", both.toSet(), tv.off())
            }
            e.rounds(tv)
            clean(tv, e, "restart $restart")
        }
    }

    // M1

    @Test fun `a trial from a computer is left alone`() = test {
        val tv = tv()
        tv.computerTrial("deadbeefdeadbeef", b)
        val e = tv.engine()
        assertEquals(Why.Elsewhere, e.turnOff(listOf(a)).why)
        assertEquals(setOf(b), tv.off())
        assertEquals(listOf("tvf-trial", "tvf-trial-deadbeefdeadbeef"), tv.trials().sorted())
        e.rounds(tv)
        assertEquals("its own timer runs, so the app does not end it", setOf(b), tv.off())
    }

    // M2

    @Test fun `a list that cannot be read is not an empty list`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        e.keep()
        tv.cutAt(1, late = false)
        assertNotNull(e.putBack().problem)
        tv.up = true
        tv.dropAt = 0
        assertEquals(both, tv.list())
        e.rounds(tv)
        clean(tv, e)
    }

    @Test fun `a list the TV did not write is not taken as written`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        e.keep()
        tv.lies = { it.startsWith("rm -f ${CleanupEngine.LIST}") }
        e.putBack()
        assertNotNull("still to be tidied", tv.prefs[CleanupEngine.WANT])
        tv.lies = { false }
        e.rounds(tv)
        clean(tv, e)
    }

    // M3

    @Test fun `a restart in a computer's trial is finished by the app`() = test {
        val tv = tv()
        tv.computerTrial("deadbeefdeadbeef", a, b)
        tv.restart()
        val e = tv.engine()
        e.rounds(tv)
        clean(tv, e)
    }

    // M6

    @Test fun `setting the clock changes nothing about the trial`() = test {
        for (jump in listOf(-3 * 24 * 60 * minute, 3 * 24 * 60 * minute)) {
            val tv = tv()
            val e = tv.engine()
            e.turnOff(both)
            tv.wall += jump
            e.tend()
            assertEquals(both.toSet(), tv.off())
            assertEquals(10, Cleanup.minutes(e.load()!!.left))
            tv.pass(10 * minute)
            e.rounds(tv)
            assertNull(e.trial)
            assertTrue("the next clean-up is not refused", e.turnOff(both).worked)
        }
    }

    @Test fun `a trial saved by an older version still ends`() = test {
        val tv = tv()
        tv.mark("off", a)
        File(tv.files, "tvf-disabled").writeText("$a\n")
        File(tv.files, "tvf-trial").writeText("deadbeefdeadbeef\n")
        tv.prefs += mapOf("trial_id" to "deadbeefdeadbeef", "trial_pid" to "12", "trial_pkgs" to a, "trial_deadline" to "${tv.wall + 4 * minute}")
        val e = tv.engine()
        assertEquals(4, Cleanup.minutes(e.load()!!.left))
        e.rounds(tv)
        clean(tv, e)
    }

    // Keep with the link down

    @Test fun `keep says so only when the TV let go of the trial`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.up = false
        assertEquals(Why.NotKept, e.keep().why)
        assertNotNull(e.trial)
        tv.up = true
        tv.linked = true
        tv.lies = { it.startsWith("rm -f") }
        assertEquals("the TV said yes and did nothing", Why.NotKept, e.keep().why)
        tv.lies = { false }
        assertTrue(e.keep().worked)
        tv.pass(20 * minute)
        e.rounds(tv)
        assertEquals(both.toSet(), tv.off())
    }

    @Test fun `keep in the moment the time runs out tells what is really off`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.pass(10 * minute)
        val out = e.keep()
        assertTrue(out.turnedOff.isEmpty())
        assertEquals("The time was already up, so the apps are on again", kept(Outcome(back = both)))
        assertEquals("1 app stays off. 1 are on again, because the time was up", kept(Outcome(turnedOff = listOf(a), back = listOf(b))))
    }

    @Test fun `keep after an undo that was cut short is the last word`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        tv.cutAt(1, late = false)
        e.putBack()
        tv.up = true
        tv.linked = true
        tv.dropAt = 0
        assertEquals(both, e.keep().turnedOff)
        e.rounds(tv)
        assertEquals(both.toSet(), tv.off())
    }

    // Setup's last page

    @Test fun `what a TV came with switched off is not tv-freedom's doing`() = test {
        val tv = tv()
        tv.mark("off", b)
        val e = tv.engine()
        assertEquals(emptyList<String>(), e.offByUs())
        e.turnOff(listOf(a))
        e.keep()
        assertEquals(listOf(a), e.offByUs())
        tv.up = false
        assertEquals("no link needed", listOf(a), tv.engine().offByUs())
        tv.up = true
        tv.linked = true
        e.putBack()
        tv.up = false
        assertEquals(emptyList<String>(), tv.engine().offByUs())
    }

    // L5, L7

    @Test fun `the number of a timer that is gone is not killed`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(both)
        val pid = tv.prefs.getValue("trial_pid").toInt()
        tv.restart()
        tv.process(pid, "somebody else")
        tv.linked = true
        tv.engine().putBack()
        assertEquals(1, tv.processes("somebody else"))
    }

    @Test fun `nothing is turned off before the trial is on disk`() = test {
        val tv = tv()
        tv.saves = false
        val e = tv.engine()
        assertEquals(Why.NoTimer, e.turnOff(both).why)
        assertTrue(tv.off().isEmpty() && tv.trials().isEmpty())
        tv.saves = true
        tv.keepsProcesses = false
        assertEquals("and not without a timer either", Why.NoTimer, e.turnOff(both).why)
        assertTrue(tv.off().isEmpty())
    }

    // What the TV refuses

    @Test fun `what the TV refuses is counted as refused and not kept`() = test {
        val tv = tv()
        tv.mark("refuseOff", b)
        val e = tv.engine()
        val out = e.turnOff(both)
        assertEquals(listOf(a), out.turnedOff)
        assertEquals(listOf(b), out.refused)
        assertEquals("The TV refused to turn off 1 app, so it stays on", out.refusal)
        assertEquals(listOf(a), e.trial!!.packages)
        assertEquals(listOf(a), tv.list())
        assertEquals(listOf(a), e.keep().turnedOff)
    }

    @Test fun `when the TV refuses everything there is no trial`() = test {
        val tv = tv()
        tv.mark("refuseOff", a, b)
        val e = tv.engine()
        assertEquals(both, e.turnOff(both).refused)
        clean(tv, e)
    }

    // Google's home, H3 and H4

    @Test fun `Google's home goes only when Home is known to open this app`() = test {
        val tv = tv()
        tv.homeWorks = false
        assertEquals(Why.HomeFirst, tv.engine().turnOff(listOf(google)).why)
        assertTrue(tv.off().isEmpty())
        tv.homeWorks = true
        tv.sdk = 34
        assertEquals(Why.Needed, tv.engine().turnOff(listOf(google)).why)
        tv.sdk = 33
        for (stand in listOf(null, "com.android.tv.settings", "com.google.android.tungsten.setupwraith")) {
            tv.home = stand
            val e = tv.engine()
            val out = e.turnOff(listOf(google, a))
            assertEquals(Why.NoHome, out.why)
            assertTrue(out.problem!!.contains("Everything was put back"))
            clean(tv, e)
        }
    }

    @Test fun `a TV updated to Android 14 gets Google's home back`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(listOf(google, a))
        e.keep()
        tv.restart()
        tv.sdk = 34
        val after = tv.engine()
        after.rounds(tv)
        assertEquals(setOf(a), tv.off())
        assertEquals(listOf(a), tv.list())
        // Turned off by the owner in another way: not ours to change.
        val other = tv()
        other.sdk = 34
        other.mark("off", google)
        other.engine().rounds(other)
        assertEquals(setOf(google), other.off())
    }

    @Test fun `an app that keeps stopping brings the home screen back and nothing else`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(listOf(google, a))
        e.keep()
        tv.restart()
        assertTrue(tv.engine().homesBack())
        assertEquals(setOf(a), tv.off())
        // The link is down: written down, and done as soon as it is back.
        val cut = tv()
        cut.engine().run { turnOff(listOf(google)); keep() }
        cut.up = false
        assertFalse(cut.engine().homesBack())
        assertEquals(setOf(google), cut.off())
    }

    @Test fun `one guard runs while a home screen is off, and is started again when it is gone`() = test {
        val tv = tv()
        val e = tv.engine()
        assertTrue(e.turnOff(listOf(google)).worked)
        assertEquals(true, e.guarded)
        e.keep()
        e.tend()
        tv.pass(2 * minute)
        e.tend()
        assertEquals("one, not three", 1, tv.processes("tvf-guard"))
        assertTrue("it looks often", "while sleep 20;" in tv.acting().single())
        tv.restart()
        tv.up = false
        val after = tv.engine()
        after.tend()
        assertEquals("no link, no promise", false, after.guarded)
        tv.up = true
        after.relinked()
        after.tend()
        assertEquals(true, after.guarded)
        assertEquals(1, tv.guards())
        after.putBack()
        assertNull(after.guarded)
        assertFalse("its file is gone, which ends it", File(tv.files, "tvf-guard").exists())
    }

    // Everything else that is off

    private suspend fun kept(vararg pkgs: String = arrayOf(a, b)) = tv().also { it.engine().run { turnOff(pkgs.toList()); keep(); rounds(it, minute) } }

    @Test fun `an uninstall brings back everything on the list, with Google's home on all along`() = test {
        val tv = kept()
        assertEquals(1, tv.guards())
        assertTrue("it looks less often", "while sleep 60;" in tv.acting().single())
        assertNull("no word about it on Home", tv.engine!!.guarded)
        tv.guardRuns(600)
        assertEquals("not while the app is there", setOf(a, b), tv.off())
        tv.uninstall()
        tv.guardRuns(75)
        assertEquals(emptySet<String>(), tv.off())
        assertEquals("nothing of ours is left", emptyList<String>(), tv.files.list().orEmpty().toList())
    }

    @Test fun `an uninstall during the trial brings all back too`() = test {
        for (pkgs in listOf(both, listOf(google, a))) {
            val tv = tv()
            assertTrue(tv.engine().turnOff(pkgs).worked)
            tv.uninstall()
            tv.guardRuns(75)
            assertEquals(emptySet<String>(), tv.off())
            assertEquals(emptyList<String>(), tv.files.list().orEmpty().toList())
        }
    }

    @Test fun `what somebody else turned off is never turned on`() = test {
        val c = "com.maker.shop"
        val tv = FakeTv(a, b, c, google).apply { prefs += mapOf("link_proven" to "1") }
        tv.mark("off", c)
        val e = tv.engine()
        // Asked for by a page that is older than the owner's own choice.
        assertEquals(listOf(a, b), e.turnOff(listOf(a, b, c)).turnedOff)
        e.keep()
        // The owner turns one on in the TV's settings, and later off again: theirs now.
        tv.dir("off").resolve(b).delete()
        e.relinked()
        e.tend()
        assertEquals(listOf(a), tv.list())
        tv.mark("off", b)
        tv.uninstall()
        tv.guardRuns(75)
        assertEquals(setOf(b, c), tv.off())
    }

    @Test fun `a trial from a computer keeps its names on the list`() = test {
        val tv = tv()
        tv.computerTrial("cafe0123cafe0123", a, b)
        tv.dir("off").resolve(b).delete() // written down, about to go off
        val e = tv.engine()
        e.tend()
        assertEquals(listOf(a, b), tv.list())
    }

    @Test fun `after a restart the guard for other apps comes with the link, and nobody is asked for it`() = test {
        val tv = kept()
        tv.restart()
        val e = tv.engine()
        e.rounds(tv, minute)
        assertEquals(1, tv.guards())
        val asks = kept()
        asks.forgetful = true
        asks.quiet = false
        asks.restart()
        val later = asks.engine()
        assertNull("nothing to wait for", later.tend())
        assertFalse(asks.linked)
        assertEquals(0, asks.guards())
        assertEquals("no fuss", Hold.None, later.hold)
        assertNull(later.guarded)
        // The owner says yes at some point.
        asks.reach(ask = true)
        later.tend()
        assertEquals(1, asks.guards())
        assertEquals(setOf(a, b), asks.off())
    }

    @Test fun `a TV that lets no guard run keeps the other apps off and says nothing`() = test {
        val tv = tv()
        tv.keepsProcesses = false
        tv.mark("off", a)
        File(tv.files, "tvf-disabled").writeText("$a\n")
        val e = tv.engine()
        e.rounds(tv, 30 * 60 * minute)
        assertEquals(setOf(a), tv.off())
        assertNull(tv.prefs[CleanupEngine.NOTE])
        assertNull(e.guarded)
    }

    @Test fun `the guard for other apps gives way to the one for Google's home, and back`() = test {
        val tv = kept()
        val e = tv.engine!!
        assertTrue(e.turnOff(listOf(google)).worked)
        assertEquals(1, tv.guards())
        assertTrue("while sleep 20;" in tv.acting().single() && google in tv.acting().single())
        e.keep()
        assertTrue(e.putBack(listOf(google)).worked)
        assertTrue("while sleep 60;" in tv.acting().single())
        assertTrue(e.putBack().worked)
        assertEquals("nothing off, no guard", 0, tv.guards())
    }

    @Test fun `what the computer tool turned off is guarded as well`() = test {
        val tv = tv()
        val e = tv.engine()
        e.rounds(tv, minute)
        assertEquals(0, tv.guards())
        tv.mark("off", a)
        File(tv.files, "tvf-disabled").writeText("$a\n")
        tv.pass(61 * minute)
        e.tend()
        assertEquals(1, tv.guards())
    }

    @Test fun `after a crash rescue the guard still brings the rest back`() = test {
        val tv = cleaned()
        tv.linked = false
        assertTrue(tv.engine().distress())
        tv.guardRuns(100)
        assertEquals(setOf(a), tv.off())
        assertEquals("opened once", listOf(google), tv.opened())
        tv.uninstall()
        tv.guardRuns(40)
        assertEquals(emptySet<String>(), tv.off())
    }

    @Test fun `a TV that lets no guard run for a day gets its home screen back`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(listOf(google, a))
        e.keep()
        tv.endProcesses()
        tv.keepsProcesses = false
        e.relinked()
        e.tend()
        assertEquals(false, e.guarded)
        e.rounds(tv, 23 * 60 * minute)
        assertEquals(setOf(google, a), tv.off())
        e.rounds(tv, 2 * 60 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals(CleanupEngine.NOTE_GUARD, tv.prefs[CleanupEngine.NOTE])
    }

    // A link that comes back by itself

    @Test fun `Google's home waits for a restart after which nobody was asked`() = test {
        val tv = FakeTv(a, b, google)
        val e = tv.engine()
        tv.linked = false
        tv.reach(ask = true)
        assertEquals(Why.LinkFirst, e.turnOff(listOf(google, a)).why)
        assertTrue(tv.off().isEmpty())
        assertTrue("the others need not wait", e.turnOff(listOf(a)).worked)
        e.keep()
        tv.endProcesses()
        e.relinked()
        e.rounds(tv, minute)
        assertFalse("connecting again without a restart shows nothing", e.proven)
        tv.restart()
        val after = tv.engine()
        after.rounds(tv, minute)
        assertTrue(after.proven)
        assertEquals("the computer tool can tell", "${tv.boot}", File(tv.files, "tvf-link").readText().trim())
        assertTrue(after.turnOff(listOf(google)).worked)
        assertEquals(1, tv.guards())
    }

    @Test fun `a TV that asks every time never gets that far`() = test {
        val tv = FakeTv(a, b, google)
        tv.forgetful = true
        repeat(3) {
            tv.restart()
            val e = tv.engine()
            tv.reach(ask = true)
            e.rounds(tv, minute)
            assertEquals(Why.LinkFirst, e.turnOff(listOf(google)).why)
            assertEquals("said only once it is known", it > 0, e.forgets)
            assertEquals("the computer tool can tell", if (it > 0) "asks" else null, File(tv.files, "tvf-link").takeIf { f -> f.exists() }?.readText()?.trim())
        }
    }

    @Test fun `a TV that begins to ask again gets Google's home back once, and keeps it`() = test {
        val tv = cleaned()
        tv.forgetful = true
        tv.answers = false
        tv.restart()
        val e = tv.engine()
        e.rounds(tv, 10 * minute)
        assertEquals("nobody said yes", setOf(google, a), tv.off())
        assertEquals("and Home says so", Hold.NotLinked, e.hold)
        assertNull("without claiming anything", tv.prefs[CleanupEngine.NOTE])
        tv.answers = true
        val later = tv.engine() // the app was killed meanwhile
        later.rounds(tv, 10 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals(listOf(a), tv.list())
        assertEquals(CleanupEngine.NOTE_LINK, tv.prefs[CleanupEngine.NOTE])
        assertEquals("nothing is put in front of somebody", emptyList<String>(), tv.opened())
        assertEquals(Hold.None, later.hold)
        assertEquals(Why.LinkFirst, later.turnOff(listOf(google)).why)
        tv.prefs -= CleanupEngine.NOTE
        later.rounds(tv, 10 * minute)
        assertNull("told once", tv.prefs[CleanupEngine.NOTE])
        tv.forgetful = false
        tv.restart()
        val proven = tv.engine()
        assertEquals("nobody is bothered with a question for this alone", null, proven.tend())
        tv.reach(ask = true) // the owner opens the page, or uses the phone remote
        proven.rounds(tv, minute)
        assertTrue("proven anew", proven.turnOff(listOf(google)).worked)
    }

    @Test fun `Google's home turned off by an older version comes back when the TV asks`() = test {
        val tv = cleaned()
        tv.prefs -= listOf("link_proven", "link_boot")
        tv.forgetful = true
        tv.restart()
        tv.engine().rounds(tv, 10 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals(CleanupEngine.NOTE_LINK, tv.prefs[CleanupEngine.NOTE])
        assertEquals("nothing is put in front of somebody", emptyList<String>(), tv.opened())
    }

    @Test fun `the guard is the first thing after a start`() = test {
        val tv = cleaned()
        tv.restart()
        File(tv.files, "tvf-trial-deadbeefdeadbeef").writeText("$b\n")
        tv.prefs[CleanupEngine.WANT] = b
        tv.log.clear()
        val e = tv.engine()
        e.tend()
        val guard = tv.log.indexOfFirst { it.startsWith("nohup") && "tvf-guard" in it }
        assertTrue("started", guard >= 0)
        assertTrue("before all this: ${tv.log.take(guard)}", tv.log.take(guard).all { it.startsWith("cat ") || it.startsWith("echo ${HomeGuard.PREFIX}") || it.startsWith("if grep") })
        // While the link is not there yet, it is tried again at once.
        tv.restart()
        tv.up = false
        assertEquals(2_000L, tv.engine().tend())
    }

    @Test fun `no guard, no Google's home off`() = test {
        val tv = tv()
        tv.keepsProcesses = false
        assertEquals(Why.NoGuard, tv.engine().turnOff(listOf(google)).why)
        assertTrue(tv.off().isEmpty())
    }

    @Test fun `Google's home that the computer tool turned off gets its guard too`() = test {
        val tv = tv()
        val e = tv.engine()
        e.rounds(tv, minute)
        tv.mark("off", google)
        File(tv.files, "tvf-disabled").writeText("$google\n")
        e.rounds(tv, minute)
        assertEquals(1, tv.guards())
        assertEquals(true, e.guarded)
    }

    // An app that keeps stopping

    @Test fun `the guard hears an app that cannot start, without any link`() = test {
        val tv = cleaned()
        tv.linked = false
        tv.quiet = false
        tv.log.clear()
        assertTrue("told", tv.engine().distress())
        tv.guardRuns(20)
        assertEquals("only the home screen", setOf(a), tv.off())
        assertEquals("no link was used", emptyList<String>(), tv.log)
        assertEquals("and it is on screen", listOf(google), tv.opened())
        // It starts well again, still without a link.
        val e = tv.engine()
        e.tend()
        assertEquals("told once", CleanupEngine.NOTE_CRASH, tv.prefs[CleanupEngine.NOTE])
        assertEquals(Hold.None, e.hold)
        tv.prefs -= CleanupEngine.NOTE
        tv.linked = true
        e.relinked()
        e.rounds(tv, 60 * minute)
        assertEquals("and it stays on", setOf(a), tv.off())
        assertNull(tv.prefs[CleanupEngine.NOTE])
        assertEquals("never opened again", listOf(google), tv.opened())
        // Off again by the owner: a new guard, which the old call does not reach.
        assertTrue(e.turnOff(listOf(google)).worked)
        e.keep()
        tv.endProcesses()
        tv.linked = true
        e.relinked()
        e.tend()
        tv.guardRuns(60)
        assertEquals(setOf(google, a), tv.off())
    }

    @Test fun `without the right to call, or a guard that answers, the link is used`() = test {
        val barred = cleaned()
        barred.maySignal = false
        assertFalse(barred.engine().distress())
        assertTrue(barred.engine().homesBack())
        assertEquals(setOf(a), barred.off())
        assertEquals(CleanupEngine.NOTE_CRASH, barred.prefs[CleanupEngine.NOTE])
        assertEquals(listOf(google), barred.opened())
        assertTrue(barred.engine().homesBack())
        assertEquals("once", listOf(google), barred.opened())
        val dead = cleaned()
        dead.endProcesses()
        assertTrue("it gets its time", dead.engine().distress())
        dead.pass(10_000)
        assertTrue(dead.engine().distress())
        dead.pass(40_000)
        assertFalse("and then no more", dead.engine().distress())
        assertTrue(dead.engine().homesBack())
        assertEquals(setOf(a), dead.off())
        assertFalse("nothing left lying about", dead.call.exists())
    }

    @Test fun `an old call never reaches a later guard`() = test {
        val tv = cleaned()
        tv.engine().distress()
        val old = tv.call.readText()
        tv.restart()
        tv.prefs -= listOf("link_forgot", "guard_called") // even if the app forgot that it called
        val e = tv.engine()
        e.rounds(tv, minute)
        assertEquals(old, tv.call.readText())
        assertEquals(1, tv.guards())
        tv.guardRuns(60)
        assertEquals(setOf(google, a), tv.off())
    }

    @Test fun `stopping again and again right after a restart leaves Google's home on`() = test {
        val tv = cleaned()
        tv.engine!!.goingDown()
        tv.restart()
        tv.engine().distress()
        val e = tv.engine()
        e.rounds(tv, 10 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals(CleanupEngine.NOTE_CRASH, tv.prefs[CleanupEngine.NOTE])
    }

    @Test fun `a guard from an older version is replaced`() = test {
        val tv = cleaned()
        tv.endProcesses()
        val old = "g1" + "0".repeat(15)
        File(tv.files, "tvf-guard").writeText("$old\n")
        tv.process(88, "sh -c id=$old; g=tvf-guard")
        val e = tv.engine()
        e.tend()
        val now = File(tv.files, "tvf-guard").readText().trim()
        assertTrue("the old one reads another name and ends", now != old && now.startsWith(HomeGuard.PREFIX))
        assertEquals(now, tv.prefs["guard_id"])
    }

    // A restart in good order

    @Test fun `Google's home is on while the TV restarts, and off again behind the guard`() = test {
        val tv = cleaned()
        tv.engine!!.goingDown()
        assertEquals("on, whatever happens now", setOf(a), tv.off())
        tv.engine!!.tend()
        assertEquals("and not turned off in the same breath", setOf(a), tv.off())
        tv.restart()
        tv.log.clear()
        val e = tv.engine()
        e.rounds(tv, minute)
        assertEquals(setOf(google, a), tv.off())
        assertEquals(1, tv.guards())
        assertEquals(true, e.guarded)
        assertTrue(tv.log.indexOfFirst { it.startsWith("nohup") } in 0 until tv.log.indexOfFirst { "disable-user" in it })
        // The owner can still have everything back.
        assertTrue(e.putBack().worked)
        clean(tv, e)
    }

    @Test fun `after a restart that never came, Google's home goes off again`() = test {
        val tv = cleaned()
        val e = tv.engine!!
        e.goingDown()
        e.rounds(tv, 5 * minute)
        assertEquals(setOf(google, a), tv.off())
        assertEquals(1, tv.guards())
    }

    @Test fun `without a guard after the restart Google's home stays on`() = test {
        val tv = cleaned()
        tv.engine!!.goingDown()
        tv.restart()
        tv.keepsProcesses = false
        val e = tv.engine()
        e.rounds(tv, 60 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals("nothing to worry the owner with", Hold.None, e.hold)
        tv.keepsProcesses = true
        e.rounds(tv, 60 * minute)
        assertEquals(setOf(google, a), tv.off())
        assertEquals(1, tv.guards())
    }

    @Test fun `on a TV that asks after the restart Google's home was on all along, and stays on`() = test {
        val tv = cleaned()
        tv.engine!!.goingDown()
        tv.forgetful = true
        tv.answers = false
        tv.restart()
        tv.engine().rounds(tv, 5 * minute)
        assertEquals("nobody answered, nobody is stranded", setOf(a), tv.off())
        tv.answers = true
        tv.engine().rounds(tv, 10 * minute)
        assertEquals(setOf(a), tv.off())
        assertEquals(listOf(a), tv.list())
        assertEquals(CleanupEngine.NOTE_LINK, tv.prefs[CleanupEngine.NOTE])
        assertEquals("nothing is put in front of somebody", emptyList<String>(), tv.opened())
    }

    @Test fun `what the owner or the TV decided meanwhile counts`() = test {
        suspend fun restarted(then: suspend (FakeTv, CleanupEngine) -> Unit) = cleaned().also {
            it.engine!!.goingDown()
            it.restart()
            val e = it.engine()
            then(it, e)
            e.rounds(it, 5 * minute)
        }
        assertEquals("put back in the app", emptySet<String>(), restarted { tv, e -> tv.reach(true); e.putBack() }.off())
        assertEquals("put back from a computer", setOf(a), restarted { tv, _ -> File(tv.files, "tvf-disabled").writeText("$a\n") }.off())
        assertEquals("tv-freedom kept stopping", setOf(a), restarted { _, e -> e.homesBack() }.off())
        assertEquals("updated to Android 14", setOf(a), restarted { tv, _ -> tv.sdk = 34 }.off())
        val lost = restarted { tv, _ -> tv.home = null }
        assertEquals("nothing else answers Home", setOf(a), lost.off())
        assertEquals(CleanupEngine.NOTE_HOME, lost.prefs[CleanupEngine.NOTE])
        val cut = cleaned()
        cut.engine!!.goingDown()
        cut.restart()
        cut.home = null
        cut.lies = { if ("disable-user" in it) { cut.mark("off", google); cut.up = false; cut.linked = false }; false }
        val e = cut.engine()
        e.tend()
        assertTrue(google in cut.off())
        assertNull("not on, so not said", cut.prefs[CleanupEngine.NOTE])
        cut.up = true
        e.rounds(cut, 5 * minute)
        assertEquals(setOf(a), cut.off())
    }

    @Test fun `on trial, a restart ends it and Google's home stays on`() = test {
        val tv = tv()
        val e = tv.engine()
        e.turnOff(listOf(google, a))
        e.goingDown()
        assertEquals(setOf(a), tv.off())
        tv.restart()
        val after = tv.engine()
        after.rounds(tv)
        clean(tv, after)
    }

    @Test fun `the link drops at every step of a restart`() = test {
        for (late in listOf(false, true)) for (part in listOf("down", "up")) {
            var step = 1
            while (true) {
                val tv = cleaned()
                if (part == "down") tv.cutAt(step, late)
                tv.engine!!.goingDown()
                val cutDown = !tv.up
                tv.up = true
                tv.restart()
                if (part == "up") tv.cutAt(step, late) else tv.dropAt = 0
                val e = tv.engine()
                e.tend()
                val at = "$part, late $late, cut at $step"
                val cut = cutDown || !tv.up
                // Off without a guard is only for a TV that restarted in no order, never the doing of this.
                if (part == "up" && google in tv.off()) assertEquals("$at: off without a guard", 1, tv.guards())
                tv.up = true
                tv.dropAt = 0
                e.rounds(tv, 15 * minute)
                assertEquals(at, setOf(google, a), tv.off())
                assertEquals(at, setOf(google, a), tv.list().toSet())
                assertEquals(at, 1, tv.guards())
                assertEquals(at, Hold.None, e.hold)
                tv.root.deleteRecursively()
                if (!cut) break
                step++
            }
            assertTrue("$part has steps", step > 1)
        }
    }

    // Everything at once

    /**
     * Drops the link at every single command of a change in turn, before the
     * TV did it and after, with the timer alive, gone with debugging, or gone
     * with a restart. The app may even be killed. Nothing may claim to be done
     * while a package is stuck, and in the end all is as the owner wanted.
     */
    @Test fun `the link drops at every step`() = test {
        val changes: Map<String, suspend (CleanupEngine) -> Outcome> = mapOf(
            "apply" to { it.turnOff(listOf(google, a)) },
            "keep" to { it.keep() },
            "undo" to { it.putBack(it.trial!!.packages) },
            "undo all" to { it.putBack() },
        )
        for ((name, change) in changes) for ((after, late) in listOf("timer" to false, "no timer" to true, "restart" to false, "restart" to true)) {
            var step = 1
            while (true) {
                val tv = tv()
                val e = tv.engine()
                if (name != "apply") e.turnOff(listOf(google, a))
                if (name == "undo all") e.keep()
                tv.cutAt(step, late)
                val out = change(e)
                if (tv.up) break
                val at = "$name, $after, late $late, cut at $step: ${tv.log.last().take(60)}"
                if (name != "keep" && out.worked && tv.off().isNotEmpty() && name != "apply") fail("$at: says it worked with ${tv.off()} off")
                if (name == "apply" && out.worked) assertEquals(at, setOf(google, a), tv.off())
                if (out.problem?.contains("Everything was put back") == true) assertTrue(at, tv.off().isEmpty())
                for (p in out.back) assertFalse("$at: $p is not back", p in tv.off())
                // Whatever is off, somebody still knows.
                for (p in tv.off()) assertTrue("$at: $p is off and not on the list", p in tv.list())
                if (tv.off().isNotEmpty() && name != "undo all" && !(name == "keep" && out.worked)) {
                    assertTrue("$at: forgotten", e.trial != null || tv.prefs[CleanupEngine.WANT] != null)
                }
                val kept = name == "keep" && out.worked || name == "apply" && out.worked
                when (after) {
                    "no timer" -> tv.endProcesses()
                    "restart" -> tv.restart()
                }
                tv.pass(minute)
                tv.dropAt = 0
                tv.up = true
                val next = if (step % 2 == 0) tv.engine() else e
                next.relinked()
                if (kept && name == "keep") {
                    next.rounds(tv)
                    assertEquals(at, setOf(google, a), tv.off())
                } else {
                    next.rounds(tv)
                    // A timer that was started for a change that never came about ends by itself, and tidies up.
                    assertEquals("$at: off", emptySet<String>(), tv.off())
                    tv.pass(10 * minute)
                    clean(tv, next, at, listed = name == "apply" || name == "keep")
                }
                tv.root.deleteRecursively()
                step++
            }
            assertTrue("$name has steps", step > 3)
        }
    }

    @Test fun `apps that arrived switched off are switched on`() = test {
        val tv = tv()
        tv.mark("bornOff", a)
        val e = tv.engine()
        e.turnOff(both)
        assertTrue(e.putBack(both).worked)
        clean(tv, e)
    }

    @Test fun `the search for a process does not find itself`() {
        val id = "deadbeefdeadbeef"
        assertTrue(Regex(CleanupEngine.pattern(id)).containsMatchIn("sleep 600; [ -f x-$id ]"))
        assertFalse(Regex(CleanupEngine.pattern(id)).containsMatchIn("grep -lq ${CleanupEngine.pattern(id)} /proc/1/cmdline"))
    }
}
