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
    fun ourOwnUpdatesAreFoundAmongPreviews() {
        fun release(tag: String, vararg names: String, draft: Boolean = false) =
            """{"tag_name":"$tag","draft":$draft,"prerelease":true,"assets":[${names.joinToString(",") { """{"name":"$it","browser_download_url":"https://e.org/$tag/$it"}""" }}]}"""
        val own = Regex(Updates.SELF)
        val list = "[" + listOf(
            release("v0.5.0", "tv-freedom-0.5.0.apk", draft = true),
            release("v0.4.0", "SHA256SUMS", "tv-freedom-phone-0.4.0.apk"),
            release("v0.3.0", "tv-freedom-phone-0.3.0.apk", "tv-freedom-0.3.0.apk", "tvf-0.3.0-linux-amd64"),
            release("v0.2.1", "tv-freedom-0.2.1.apk"),
        ).joinToString(",") + "]"
        val found = Releases.newestWith(list, own)!!
        assertEquals("v0.3.0", found.tag)
        assertEquals("tv-freedom-0.3.0.apk", found.files.first { own.matches(it.name) }.name)
        assertNull(Releases.newestWith("[]", own))
        assertNull(Releases.newestWith("""{"message":"Not Found"}""", own))
    }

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

    @Test
    fun everyHomeServerAppHasASourceAnIconAndAShelf() {
        // File names as each project's newest release had them on 2026-12-24.
        val files = mapOf(
            "org.moonfin.androidtv" to listOf("Moonfin_Android_v3.2.0.apk"),
            "ca.devmesh.seerrtv" to listOf("SeerrTV-v0.36.3.apk"),
            "us.materialio.app.tv" to listOf("app-arm64-v8a-release-tv-signed.apk", "app-armeabi-v7a-release-tv-signed.apk"),
            "at.bernhardberger.tvhplayer" to listOf("tvheadend-player-0.5.9-play.apk"),
            "com.prodigytech.jellybox" to listOf("jellybox-universal.apk"),
            "io.github.hazymorning.klangbild" to listOf("klangbild.apk"),
            "com.amalkrishna.books" to listOf("books-1.1.1.apk"),
            "com.nendo.argosy" to listOf("argosy-v3.11.0-arm64.apk", "argosy-v3.11.0-arm32.apk"),
            "com.iiordanov.freebVNC" to listOf("freebVNC-v6.5.1_0-arm64-v8a.apk", "freebVNC-v6.5.1_0-armeabi-v7a.apk"),
            "com.iiordanov.freeaRDP" to listOf("freeaRDP-v6.5.1_0-arm64-v8a.apk", "freeaRDP-v6.5.1_0-armeabi-v7a.apk"),
            "de.blinkt.openvpn" to listOf("ics-openvpn-0.7.69.apk"),
            "app.opah.tv" to listOf("opah-latest.apk"),
        )
        // The other files of the same releases, which are not for a TV.
        val others = listOf(
            "SeerrTV-v0.36.3.launcher.apk", "tvheadend-player-0.5.9-appliance.apk", "app-arm64-v8a-release-signed.apk", "app-universal-release-tv-signed.apk",
            "argosy-v3.11.0.apk", "freebVNC-v6.5.1_0-final.apk", "freebVNC-v6.5.1_0-x86_64.apk", "freeaSPICE-v6.5.1_0-arm64-v8a.apk", "opah-v0.8.0.apk",
        )
        val fdroid = listOf("com.sshborg", "com.termux", "com.vladpen.cams", "org.openhab.habdroid.beta")
        val stores = listOf("com.edde746.plezy", "tv.emby.embyatv", "com.silicondust.view", "dev.trooped.tvquickbars")
        for (pkg in files.keys + fdroid + stores) {
            val a = Catalog.apps.single { it.pkg == pkg }
            assertTrue(pkg, a in Catalog.on(a.group) && a in Catalog.on(Shelf.SERVER))
            assertTrue(pkg, File("src/main/assets/icons/$pkg.webp").length() > 0)
            when (val s = a.source) {
                is Source.GitHub -> {
                    assertEquals(pkg, files[pkg], listOfNotNull(s.arm64, s.arm).map { p -> files.getValue(pkg).first { Regex(p).matches(it) } })
                    assertTrue(pkg, others.none { o -> listOfNotNull(s.arm64, s.arm).any { Regex(it).matches(o) } })
                }
                is Source.FDroid -> assertTrue(pkg, pkg in fdroid && s.pkg == pkg)
                else -> assertTrue(pkg, a.source is Source.Store && pkg in stores)
            }
        }
    }

    @Test
    fun theServerShelfStartsWithWhatPeopleOpenMost() {
        val shelf = Catalog.on(Shelf.SERVER)
        assertEquals("org.jellyfin.androidtv", shelf.first().pkg)
        assertTrue(shelf.all { it.group in Shelf.atHome })
        assertEquals(shelf.map { Shelf.atHome.indexOf(it.group) }.sorted(), shelf.map { Shelf.atHome.indexOf(it.group) })
    }
}
