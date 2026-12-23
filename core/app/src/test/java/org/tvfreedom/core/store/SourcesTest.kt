package org.tvfreedom.core.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What is kept about sources, what is picked from a release, and the catalog's own promises. */
class SourcesTest {
    @get:Rule
    val dir = TemporaryFolder()

    @Test
    fun sourcesAndSignersSurviveARestart() {
        val f = File(dir.root, "s.json")
        val sources = listOf(
            OwnerSource("a", "Repo \"x\"\n", "https://e.org/repo", "b".repeat(64), "Who", 1_700_000_000_000, 7),
            OwnerSource("c", "App", "https://github.com/o/a", page = Source.Page(Forge.GitHub, "https://github.com", "o/a"), pkg = "org.a"),
        )
        val pins = listOf(Pin("org.a", "A", "c".repeat(64), "c"))
        Sources.write(f, sources, pins)
        assertEquals(sources to pins, Sources.read(f))
        f.writeText("{\"sources\":[{")
        assertEquals(emptyList<OwnerSource>() to emptyList<Pin>(), Sources.read(f))
    }

    private fun picked(vararg names: String, abis: List<String> = listOf("armeabi-v7a", "armeabi")) =
        Releases.pick(Releases.read("""{"tag_name":"v1","assets":[${names.joinToString(",") { """{"name":"$it","browser_download_url":"https://e.org/$it"}""" }}]}""").files, abis)?.name

    @Test
    fun theFileForThisTvsChip() {
        assertEquals("app-armeabi-v7a.apk", picked("app-arm64-v8a.apk", "app-armeabi-v7a.apk", "app-x86_64.apk"))
        assertEquals("app-arm64-v8a.apk", picked("app-arm64-v8a.apk", "app-armeabi-v7a.apk", abis = listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("app-universal.apk", picked("app-arm64-v8a.apk", "app-universal.apk", "app-x86.apk"))
        assertEquals("app.apk", picked("app.apk", "app.apk.sha256", "source.zip"))
        assertNull(picked("app-arm64-v8a.apk", "app-x86.apk"))
        assertNull(picked("notes.txt"))
    }

    @Test
    fun brokenJsonIsAnErrorAndNotAGuess() {
        for (bad in listOf("{", "[1,", "{\"a\":}", "\"abc", "{\"a\" 1}", "")) assertThrows(bad, Exception::class.java) { JsonStream.parse(bad) }
        assertEquals(mapOf("a" to "\u00e9\"\n"), JsonStream.parse("{\"a\":\"\\u00e9\\\"\\n\"}"))
        assertThrows(Exception::class.java) { JsonStream.parse("[".repeat(100_000)) }
    }

    @Test
    fun everyCatalogAppIsPinnedAndUnderAKnownHeading() {
        assertEquals(Catalog.apps.size, Catalog.apps.map { it.pkg }.toSet().size)
        for (a in Catalog.apps) {
            if (a.source is Source.Store) assertEquals(a.name, "", a.cert)
            else assertTrue(a.name, Regex("[0-9a-f]{64}").matches(a.cert) && a.mb > 0)
            if (a.listed) assertTrue(a.name, (listOf(a.group) + a.also).all { it in Shelf.all })
            assertTrue(a.name, a.blurb.length <= 80 && '\u2014' !in a.blurb)
        }
        assertEquals(org.tvfreedom.core.services.Browsers.SUGGESTED, Catalog.apps.first { it.group == Shelf.BROWSERS }.pkg)
    }
}
