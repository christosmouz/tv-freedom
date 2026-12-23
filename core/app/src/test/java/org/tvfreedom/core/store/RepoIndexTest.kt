package org.tvfreedom.core.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Lists of apps from an owner's repository: who signed them, and what is taken from them. */
class RepoIndexTest {
    @get:Rule
    val dir = TemporaryFolder()

    private lateinit var keys: File
    private val index = """{"repo":{"name":{"en-US":"Test repo"}},"packages":{}}"""

    private fun tool(name: String, vararg args: String) {
        val p = ProcessBuilder(listOf(File(System.getProperty("java.home"), "bin/$name").path) + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "$name: $out" }
    }

    private fun key(alias: String) = tool(
        "keytool", "-genkeypair", "-keystore", keys.path, "-storepass", "test-only", "-alias", alias,
        "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650", "-dname", "CN=$alias, O=Tests",
    )

    private fun entry(stamp: Long = 5, name: String = "/index-v2.json") =
        """{"timestamp":$stamp,"version":30001,"index":{"name":"$name","sha256":"${sha256(index.toByteArray())}","size":${index.length},"numPackages":0}}"""

    private fun jar(json: String, vararg signers: String): File {
        val jar = dir.newFile()
        ZipOutputStream(jar.outputStream()).use { it.putNextEntry(ZipEntry("entry.json")); it.write(json.toByteArray()); it.closeEntry() }
        for (s in signers) tool("jarsigner", "-keystore", keys.path, "-storepass", "test-only", "-digestalg", "SHA-256", jar.path, s)
        return jar
    }

    /** The same signed file with other contents under the same name. */
    private fun changed(jar: File, json: String): File {
        val out = dir.newFile()
        ZipFile(jar).use { from ->
            ZipOutputStream(out.outputStream()).use { to ->
                for (e in from.entries()) {
                    to.putNextEntry(ZipEntry(e.name))
                    to.write(if (e.name == "entry.json") json.toByteArray() else from.getInputStream(e).readBytes())
                    to.closeEntry()
                }
            }
        }
        return out
    }

    private fun refused(part: String, block: () -> Unit) {
        val why = assertThrows(Problem::class.java) { block() }.message.orEmpty()
        assertTrue("said: $why", part in why)
    }

    @Before
    fun keys() {
        keys = File(dir.root, "keys.p12")
        key("first")
        key("second")
    }

    @Test
    fun aSignedListIsReadAndItsSignerNamed() {
        val e = RepoIndex.entry(jar(entry(), "first"))
        assertEquals(5, e.stamp)
        assertEquals("/index-v2.json", e.index)
        assertEquals("first, Tests", e.holder)
        assertEquals(64, e.fingerprint.length)
        RepoIndex.accept(e, e.fingerprint, 5)
    }

    @Test
    fun aChangedUnsignedOrDoublySignedListIsRefused() {
        refused("changed after it was signed") { RepoIndex.entry(changed(jar(entry(), "first"), entry(stamp = 9))) }
        refused("not signed") { RepoIndex.entry(jar(entry())) }
        refused("more than one key") { RepoIndex.entry(jar(entry(), "first", "second")) }
        refused("does not hold a list") { RepoIndex.entry(dir.newFile().apply { writeText("<html>") }) }
    }

    @Test
    fun anotherSignerOrAnOlderListIsRefused() {
        val a = RepoIndex.entry(jar(entry(), "first"))
        val b = RepoIndex.entry(jar(entry(stamp = 9), "second"))
        refused("signed by someone else") { RepoIndex.accept(b, a.fingerprint, a.stamp) }
        refused("older list") { RepoIndex.accept(a, a.fingerprint, 6) }
    }

    @Test
    fun aListCannotPointOutsideItsRepository() {
        for (name in listOf("/../secret", "//elsewhere.example/index", "https://elsewhere.example/i", "index-v2.json", "/a?b")) {
            refused("not complete") { RepoIndex.entry(jar(entry(name = name), "first")) }
        }
    }

    private val tv = Machine(31, listOf("armeabi-v7a", "armeabi"))
    private val a = "a".repeat(64)

    private fun version(code: Int, name: String, min: Int = 21, abis: String = "", extra: String = "", signers: String = "\"$a\"", file: String = "/x_$code.apk") =
        """"v$code$abis":{"file":{"name":"$file","sha256":"$a","size":2600000},$extra"manifest":{"versionName":"$name","versionCode":$code,
        "usesSdk":{"minSdkVersion":$min,"targetSdkVersion":34},"signer":{"sha256":[$signers]}${if (abis.isEmpty()) "" else ""","nativecode":["$abis"]"""}}}"""

    private fun read(vararg versions: String): RepoApp? {
        val json = """{"packages":{"org.example.app":{"metadata":{"name":{"de":"Anders","en-US":"Example\u202e\n app"},"summary":{"en-US":"Does things"}},
            "versions":{${versions.joinToString(",")}}}},"repo":{"name":{"en-US":"Test repo"},"other":[1,{"x":null}]}}"""
        val (name, apps) = RepoIndex.read(json.byteInputStream(), tv)
        assertEquals("Test repo", name)
        return apps.singleOrNull()
    }

    @Test
    fun theNewestVersionThisTvCanRunIsTaken() {
        val app = read(version(1, "1.0"), version(3, "3.0", min = 33), version(2, "2.0"), version(4, "4.0", abis = "arm64-v8a"))!!
        assertEquals(2L, app.code)
        assertEquals("Example app", app.name)
        assertEquals(3, megabytes(app.size))
        assertEquals("/x_12.apk", read(version(11, "2.0", abis = "armeabi"), version(12, "2.0", abis = "armeabi-v7a"), version(13, "2.0", abis = "x86"))!!.file)
    }

    @Test
    fun testVersionsWarnedOnesAndOddEntriesAreSkipped() {
        assertEquals(1L, read(version(1, "1.0"), version(2, "2.0", extra = """"releaseChannels":["Beta"],"""))!!.code)
        assertEquals(1L, read(version(1, "1.0"), version(2, "2.0", extra = """"antiFeatures":{"KnownVuln":{}},"""))!!.code)
        assertEquals(null, read(version(1, "1.0", signers = "\"$a\",\"$a\"")))
        assertEquals(null, read(version(1, "1.0", file = "/../x.apk")))
    }

    @Test
    fun whatIsKeptReadsBackTheSame() {
        val app = read(version(2, "2.0"))!!
        val file = dir.newFile()
        RepoIndex.save(listOf(app), file)
        assertEquals(listOf(app), RepoIndex.load(file))
    }

    @Test
    fun namesWithCommasInThem() {
        assertEquals(mapOf("CN" to "Doe, Jane", "O" to "A \"B\" C"), names("CN=Doe\\, Jane,OU=X\\,O=no,O=A \\\"B\\\" C,C=US"))
    }
}
