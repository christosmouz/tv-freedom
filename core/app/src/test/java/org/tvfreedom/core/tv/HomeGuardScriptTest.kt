package org.tvfreedom.core.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Runs the guard's own text under a real shell. Its `sleep` moves a clock and lets things happen on the way. */
class HomeGuardScriptTest {
    private val google = "com.google.android.apps.tv.launcherx"
    private val a = "com.maker.ads"
    private val b = "com.maker.reports"
    private val app = "org.tvfreedom.core"

    private fun tv(vararg off: String = arrayOf(a, google, b)) = FakeTv(a, b, google).apply {
        mark("off", *off)
        File(files, "tvf-disabled").writeText(off.joinToString("") { "$it\n" })
        File(files, "tvf-guard").writeText("g1abc\n")
        File(root, "clock").writeText("0")
    }

    private fun FakeTv.at(second: Int, what: String) = File(dir("at"), "$second-${what.hashCode()}").writeText(what)
    private fun FakeTv.uninstall(second: Int) = at(second, "rm -f $root/pkg/$app")
    private fun FakeTv.install(second: Int) = at(second, ": > $root/pkg/$app")

    private fun FakeTv.guard(until: Int = 600, id: String = "g1abc", homes: List<String> = listOf(google)): Int {
        File(root, "limit").writeText("$until")
        File(root, "pm.log").writeText("")
        // The strictest plain shell here, and the closest to the TV's.
        sh(HomeGuard.script(id, app, homes), if (File("/bin/dash").exists()) "/bin/dash" else "sh")
        return File(root, "clock").readText().trim().toInt()
    }

    private fun FakeTv.changes() = File(root, "pm.log").readLines().filter { " list " !in it }

    @Test fun `it can be handed over inside single quotes`() = assertFalse('\'' in HomeGuard.script("g1abc", app, listOf(google)))

    @Test fun `nothing happens while the app is there`() {
        val tv = tv()
        tv.guard()
        assertEquals(setOf(a, google, b), tv.off())
        assertEquals(emptyList<String>(), tv.changes())
    }

    @Test fun `an uninstall brings everything back, home screens first`() {
        for (second in listOf(100, 101, 119)) {
            val tv = tv()
            tv.uninstall(second)
            val end = tv.guard()
            assertTrue("within 40 seconds, took ${end - second}", end - second <= 40)
            assertEquals(emptySet<String>(), tv.off())
            assertTrue(tv.changes().first().endsWith("default-state $google"))
            assertEquals(emptyList<String>(), tv.list())
            assertFalse(File(tv.files, "tvf-guard").exists())
        }
    }

    @Test fun `an uninstall gives the screensaver back, unless it is somebody else's`() {
        for ((set, after) in listOf("$app/$app.dream.AmbientDream" to null, "com.other/.Dream" to "com.other/.Dream")) {
            val tv = tv()
            val saver = File(tv.root, "set-screensaver_components").apply { writeText(set) }
            tv.uninstall(100)
            tv.guard()
            assertEquals(after, saver.takeIf { it.exists() }?.readText())
            assertEquals(emptySet<String>(), tv.off())
        }
    }

    @Test fun `an update never does, wherever it falls`() {
        for (second in 100 until 120) {
            val tv = tv()
            tv.uninstall(second)
            tv.install(second + 14)
            tv.guard(until = 200)
            assertEquals("update at $second", emptyList<String>(), tv.changes())
        }
    }

    @Test fun `a TV that does not answer has not lost the app`() {
        val tv = tv()
        tv.at(100, ": > ${tv.root}/silent; rm -f ${tv.root}/pkg/$app")
        tv.at(300, ": > ${tv.root}/pkg/$app; rm -f ${tv.root}/silent")
        tv.guard()
        assertEquals(emptyList<String>(), tv.changes())
    }

    @Test fun `of two guards only the named one acts`() {
        val tv = tv()
        tv.uninstall(50)
        assertEquals("the older one ends at its first look", 20, tv.guard(id = "g1old"))
        assertEquals(emptyList<String>(), tv.changes())
        assertEquals(setOf(a, google, b), tv.off())
        tv.guard()
        assertEquals(emptySet<String>(), tv.off())
        // Put everything back removes the name, in the middle of its checks too.
        val ended = tv()
        ended.uninstall(100)
        ended.at(113, "rm -f ${ended.files}/tvf-guard")
        ended.guard()
        assertEquals(emptyList<String>(), ended.changes())
    }

    @Test fun `what does not come back stays on the list`() {
        val tv = tv()
        tv.mark("refuseOn", a)
        tv.uninstall(100)
        val end = tv.guard(until = 5_000)
        assertTrue("it gives up at some point: $end", end < 1_000)
        assertEquals(setOf(a), tv.off())
        assertEquals(listOf(a), tv.list())
    }

    @Test fun `called by an app that cannot start, it brings back the home screen only`() {
        val tv = tv()
        tv.at(100, "echo g1abc > ${tv.call}")
        tv.at(121, "cp ${tv.root}/am.log ${tv.root}/early")
        tv.guard()
        assertTrue("within one look", File(tv.root, "early").exists())
        assertEquals(setOf(a, b), tv.off())
        assertFalse("the call is used up", tv.call.exists())
        assertTrue("it goes on looking", File(tv.files, "tvf-guard").exists())
        assertEquals("and opens it, once", listOf(google), tv.opened())
        assertEquals("$google/.Home", tv.front)
    }

    @Test fun `it opens the home screen only where nothing else is in front`() {
        val old = "com.google.android.tvlauncher"
        for ((front, opens) in listOf(
            "$app/.home.HomeActivity" to true,
            null to true,
            "com.android.tv.settings/.system.FallbackHome" to true,
            "com.google.android.tungsten.setupwraith/.home.MainActivity" to true,
            "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity" to false,
            "com.android.tv.settings/.device.apps.AppManagementActivity" to false,
            "$google/.home.HomeActivity" to false,
            "$old/.MainActivity" to false,
        )) for (gone in listOf(true, false)) {
            val tv = tv()
            tv.front = front
            if (gone) tv.uninstall(1) else tv.call.writeText("g1abc\n")
            tv.guard()
            assertEquals("$front, gone: $gone", if (opens) listOf(google) else emptyList(), tv.opened())
            assertFalse(google in tv.off())
        }
    }

    @Test fun `an uninstall opens it at once, whatever else will not come back`() {
        val tv = tv()
        tv.mark("refuseOn", a)
        tv.front = "com.android.tv.settings/.system.FallbackHome"
        tv.uninstall(1)
        tv.at(41, "cp ${tv.root}/am.log ${tv.root}/early")
        tv.guard(until = 5_000)
        assertEquals("once", listOf(google), tv.opened())
        assertTrue("not after all the tries", File(tv.root, "early").exists())
    }

    @Test fun `the older home screen is opened where it is the only one`() {
        val old = "com.google.android.tvlauncher"
        val tv = FakeTv(old).apply {
            mark("off", old)
            File(files, "tvf-guard").writeText("g1abc\n")
            File(root, "clock").writeText("0")
            call.writeText("g1abc\n")
        }
        File(tv.root, "limit").writeText("600")
        tv.sh(HomeGuard.script("g1abc", app, listOf(old)))
        assertEquals(listOf(old), tv.opened())
    }

    @Test fun `a call for another guard is not for this one`() {
        for (other in listOf("g1old", "null", "1", "")) {
            val tv = tv()
            tv.call.writeText("$other\n")
            tv.guard(until = 200)
            assertEquals(other, emptyList<String>(), tv.changes())
        }
    }

    @Test fun `called, it keeps trying, and still notices an uninstall`() {
        val tv = tv()
        tv.mark("refuseOn", google)
        tv.call.writeText("g1abc\n")
        tv.at(200, "rm -f ${tv.root}/refuseOn/$google")
        tv.guard(until = 240)
        assertEquals(setOf(a, b), tv.off())
        val gone = tv()
        gone.mark("refuseOn", google)
        gone.call.writeText("g1abc\n")
        gone.uninstall(100)
        gone.guard()
        assertEquals("all but the one that refuses", setOf(google), gone.off())
    }

    @Test fun `for other apps alone it looks every minute, and an update still never does`() {
        for (second in listOf(100, 119, 120, 121, 130, 170)) {
            val tv = tv(a, b)
            tv.uninstall(second)
            tv.install(second + 14)
            tv.guard(until = 400, homes = emptyList())
            assertEquals("update at $second", emptyList<String>(), tv.changes())
            val gone = tv(a, b)
            gone.uninstall(second)
            val end = gone.guard(homes = emptyList())
            assertTrue("within 80 seconds, took ${end - second}", end - second <= 80)
            assertEquals(emptySet<String>(), gone.off())
        }
    }

    @Test fun `with the list lost the home screen still comes back`() {
        val tv = tv()
        File(tv.files, "tvf-disabled").delete()
        tv.uninstall(100)
        tv.guard()
        assertEquals(setOf(a, b), tv.off())
    }

    @Test fun `after a restart a new guard still sees that the app is gone`() {
        val tv = tv()
        File(tv.dir("pkg"), app).delete()
        assertTrue(tv.guard() <= 40)
        assertEquals(emptySet<String>(), tv.off())
    }
}
