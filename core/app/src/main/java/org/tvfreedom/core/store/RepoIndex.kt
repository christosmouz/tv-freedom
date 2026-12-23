package org.tvfreedom.core.store

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.jar.JarFile

/** What this TV can run. */
internal class Machine(val sdk: Int, val abis: List<String>)

/** One app in an owner's repository: its newest version that runs on this TV. */
internal data class RepoApp(
    val pkg: String,
    val name: String,
    val blurb: String,
    /** Path of the file inside the repository, and what it has to be. */
    val file: String,
    val sha256: String,
    val size: Long,
    val code: Long,
    val version: String,
    /** SHA-256 of the certificate the list says the app is signed with. */
    val cert: String,
    val icon: String,
    val iconSha256: String,
    /** Made for a TV, going by its listing. */
    val tv: Boolean,
)

/**
 * Reads F-Droid format repositories.
 *
 * A repository's `entry.jar` is a small signed file that names the list of
 * apps and its SHA-256. The list in turn names every app file with its
 * SHA-256. So one signature covers everything, wherever the bytes came from,
 * and the certificate behind that signature is what a source is known by.
 */
internal object RepoIndex {
    const val ENTRY = "/entry.jar"
    const val MAX_ENTRY = 1 shl 20
    private const val MAX_INDEX = 120L * 1024 * 1024
    private const val MAX_APPS = 20_000

    class Entry(
        val fingerprint: String,
        /** The name the certificate carries. Anyone can write anything there. */
        val holder: String,
        val stamp: Long,
        val index: String,
        val sha256: String,
        val size: Long,
        val apps: Int,
    )

    /** Checks the signature on an entry file and reads it. Nothing in it is used before the signature holds. */
    fun entry(jar: File): Entry {
        val (json, cert) = try {
            JarFile(jar, true).use { j ->
                val e = j.getJarEntry("entry.json") ?: throw Problem("That source has no list of apps in a form this app reads")
                // Reading to the end is what makes Java check the signature.
                val bytes = j.getInputStream(e).use { Fetch.limited(it, MAX_ENTRY) } ?: throw Problem("The source's list is larger than expected")
                val signers = e.codeSigners.orEmpty()
                val chain = signers.singleOrNull()?.signerCertPath?.certificates
                    ?: throw Problem(if (signers.isEmpty()) "That source is not signed, so it cannot be trusted" else "That source is signed by more than one key")
                String(bytes, Charsets.UTF_8) to (chain.singleOrNull() as? X509Certificate ?: throw Problem("That source's signature is not one this app reads"))
            }
        } catch (e: Problem) {
            throw e
        } catch (e: SecurityException) {
            throw Problem("The source's list was changed after it was signed. Nothing was used")
        } catch (e: java.io.IOException) {
            throw Problem("That address does not hold a list of apps")
        }
        val o = JsonStream.parse(json)
        val index = o.at("index")
        val made = Entry(
            fingerprint = sha256(cert.encoded),
            holder = holder(cert),
            stamp = o.long("timestamp"),
            index = path(index.str("name")) ?: throw Problem("The source's list is not complete"),
            sha256 = index.str("sha256").lowercase(),
            size = index.long("size"),
            apps = index.long("numPackages").toInt(),
        )
        if (made.sha256.length != 64 || made.stamp <= 0) throw Problem("The source's list is not complete")
        if (made.size !in 1..MAX_INDEX) throw Problem("The source's list is too large for this TV")
        return made
    }

    /**
     * Whether a freshly read entry may replace what is known about a source:
     * same signer as always, and not older than what the TV has already seen.
     */
    fun accept(entry: Entry, fingerprint: String, stamp: Long) {
        if (entry.fingerprint != fingerprint) throw Problem("This source is now signed by someone else. Nothing was used from it")
        if (entry.stamp < stamp) throw Problem("This source sent an older list than before. Nothing was used from it")
    }

    /** The name of a repository and the apps in it that run on [machine]. */
    fun read(input: InputStream, machine: Machine): Pair<String, List<RepoApp>> {
        val json = JsonStream(input.bufferedReader(Charsets.UTF_8))
        var name = ""
        val apps = ArrayList<RepoApp>()
        json.members { part ->
            when (part) {
                "repo" -> name = clean(best(json.value().at("name")), 40)
                "packages" -> json.members { pkg ->
                    val app = app(pkg, json.value(), machine)
                    if (app != null && apps.size < MAX_APPS) apps += app
                }
                else -> json.skip()
            }
        }
        return name to apps.sortedWith(compareBy({ !it.tv }, { it.name.lowercase() }))
    }

    private fun app(pkg: String, p: Any?, machine: Machine): RepoApp? {
        if (!PACKAGE.matches(pkg)) return null
        val meta = p.at("metadata")
        val versions = (p.at("versions") as? Map<*, *>)?.values.orEmpty()
        val best = versions.filter { v ->
            val m = v.at("manifest")
            val sdk = m.at("usesSdk")
            val abis = m.list("nativecode")
            sdk.long("minSdkVersion") <= machine.sdk &&
                (sdk.long("maxSdkVersion").let { it == 0L || it >= machine.sdk }) &&
                (abis.isEmpty() || machine.abis.any { it in abis }) &&
                // Test versions, and ones the source itself warns about.
                v.list("releaseChannels").isEmpty() && v.at("antiFeatures").at("KnownVuln") == null
        }.sortedWith(
            // The same release can come as one file per chip: take the one for this TV's own.
            compareByDescending<Any?> { it.at("manifest").long("versionCode") },
        ).let { list ->
            val top = list.firstOrNull() ?: return null
            val release = top.at("manifest").str("versionName")
            list.filter { it.at("manifest").str("versionName") == release }.minByOrNull { v ->
                val abis = v.at("manifest").list("nativecode")
                machine.abis.indexOfFirst { it in abis }.let { if (it < 0) machine.abis.size else it }
            }
        } ?: return null
        val m = best.at("manifest")
        val file = best.at("file")
        val cert = m.at("signer").list("sha256").singleOrNull() as? String ?: return null
        val sha = file.str("sha256").lowercase()
        val path = path(file.str("name")) ?: return null
        if (cert.length != 64 || sha.length != 64) return null
        val icon = (meta.at("icon") as? Map<*, *>)?.let { it["en-US"] ?: it.values.firstOrNull() }
        return RepoApp(
            pkg = pkg,
            name = clean(best(meta.at("name")), 60).ifEmpty { pkg },
            blurb = clean(best(meta.at("summary")), 160),
            file = path,
            sha256 = sha,
            size = file.long("size"),
            code = m.long("versionCode"),
            version = clean(m.str("versionName"), 40),
            cert = cert.lowercase(),
            icon = path(icon.str("name")).orEmpty(),
            iconSha256 = icon.str("sha256").lowercase(),
            tv = meta.at("tvBanner") != null || meta.at("screenshots").at("tv") != null ||
                m.list("features").any { "leanback" in it.str("name") },
        )
    }

    private fun best(texts: Any?): String {
        val all = texts as? Map<*, *> ?: return ""
        return (all["en-US"] ?: all.entries.firstOrNull { it.key.toString().startsWith("en") }?.value ?: all.values.firstOrNull()) as? String ?: ""
    }

    /** A path inside the repository. Null for one that would lead out of it. */
    private fun path(name: String): String? =
        name.takeIf { it.startsWith("/") && !it.startsWith("//") && it.split('/').none { p -> p == ".." } && it.none { c -> c <= ' ' || c == '?' || c == '#' || c == '\\' } }

    private val PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

    // The list as this app keeps it, so opening a source does not mean reading all of it again.

    private const val FORMAT = 1

    fun save(apps: List<RepoApp>, file: File) {
        val next = File(file.path + ".new")
        DataOutputStream(next.outputStream().buffered()).use { s ->
            s.writeInt(FORMAT)
            s.writeInt(apps.size)
            for (a in apps) {
                for (t in listOf(a.pkg, a.name, a.blurb, a.file, a.sha256, a.version, a.cert, a.icon, a.iconSha256)) s.writeUTF(t)
                s.writeLong(a.size)
                s.writeLong(a.code)
                s.writeBoolean(a.tv)
            }
        }
        if (!next.renameTo(file)) throw Problem("The TV has no room to keep this source")
    }

    fun load(file: File): List<RepoApp> = DataInputStream(file.inputStream().buffered()).use { s ->
        if (s.readInt() != FORMAT) return emptyList()
        List(s.readInt()) {
            val t = List(9) { s.readUTF() }
            RepoApp(t[0], t[1], t[2], t[3], t[4], s.readLong(), s.readLong(), t[5], t[6], t[7], t[8], s.readBoolean())
        }
    }
}

/** Text from somewhere else, made safe to show: one line, no control or direction-changing characters. */
internal fun clean(text: String, max: Int): String =
    text.map { if (it.isWhitespace()) ' ' else it }
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .joinToString("").replace(Regex(" {2,}"), " ").trim().take(max).trim()

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Who a certificate says it belongs to: its organisation or name. */
internal fun holder(cert: X509Certificate): String {
    val parts = names(cert.subjectX500Principal.name)
    val names = listOf(parts["CN"], parts["O"]).map { clean(it.orEmpty(), 40) }.filter { it.isNotEmpty() && !it.equals("unknown", true) }.distinct()
    return names.joinToString(", ")
}

/** The parts of a certificate's name, with commas and the like inside a part written as they are. */
internal fun names(subject: String): Map<String, String> =
    Regex("""(?:^|,)(CN|O)=((?:\\.|[^,\\])*)""").findAll(subject)
        .associate { it.groupValues[1] to it.groupValues[2].replace(Regex("""\\(.)"""), "$1").trim() }

/** A fingerprint the way people compare one: groups of four. */
internal fun grouped(cert: String): String = cert.uppercase().chunked(4).joinToString(" ")
