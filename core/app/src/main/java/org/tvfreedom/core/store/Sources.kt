package org.tvfreedom.core.store

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** A place the owner added to get apps from. */
data class OwnerSource(
    val id: String,
    val name: String,
    /** Where it is: the repository's address, or the project's page. */
    val address: String,
    /** For a repository, the certificate its list has to be signed with. Empty for a release page. */
    val fingerprint: String = "",
    val holder: String = "",
    /** The newest list seen. An older one is refused, so nobody can hide an update by replaying one. */
    val stamp: Long = 0,
    val checked: Long = 0,
    /** For a release page: the site's kind and project, and the app it turned out to hold. */
    val page: Source.Page? = null,
    val pkg: String = "",
) {
    val isRepo get() = page == null
}

/** The signer an app from an owner's source is held to, from the moment the owner said yes to it. */
data class Pin(val pkg: String, val name: String, val cert: String, val source: String)

/**
 * The owner's own sources, and who signs what comes from them.
 *
 * tv-freedom has not looked at these apps, so trust works the way it does for
 * a new contact: the first time, the owner is shown who signs the app and says
 * yes or no. That certificate is then kept, and anything signed by someone
 * else is refused, for updates too. Kept on the TV only.
 */
object Sources {
    private const val TAG = "tvf-sources"
    private const val EVERY_MS = 12 * 60 * 60 * 1000L

    val list = mutableStateListOf<OwnerSource>()
    val pins = mutableStateMapOf<String, Pin>()

    /** The apps of each repository, once read. */
    internal val apps = mutableStateMapOf<String, List<RepoApp>>()

    /** What is being fetched right now, in words, or null. */
    var busy by mutableStateOf<String?>(null)
        private set

    private var loaded = false

    private fun folder(context: Context) = File(context.noBackupFilesDir, "sources").apply { mkdirs() }
    private fun state(context: Context) = File(folder(context), "sources.json")
    private fun index(context: Context, id: String) = File(folder(context), "$id.apps")

    internal val machine by lazy { Machine(Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList()) }

    /** Reads what was kept. Call from the main thread; the files are read on another. */
    suspend fun load(context: Context) {
        if (loaded) return
        val ctx = context.applicationContext
        val (sources, kept) = withContext(Dispatchers.IO) { read(state(ctx)) }
        val lists = withContext(Dispatchers.IO) {
            sources.filter { it.isRepo }.associate { it.id to runCatching { RepoIndex.load(index(ctx, it.id)) }.getOrDefault(emptyList()) }
        }
        if (loaded) return
        loaded = true
        list.addAll(sources)
        pins.putAll(kept.associateBy { it.pkg })
        apps.putAll(lists)
    }

    internal fun read(file: File): Pair<List<OwnerSource>, List<Pin>> = runCatching {
        val o = JsonStream.parse(file.readText())
        val sources = o.list("sources").map { s ->
            val forge = Forge.entries.firstOrNull { it.name == s.str("forge") }
            OwnerSource(
                s.str("id"), s.str("name"), s.str("address"), s.str("fingerprint"), s.str("holder"), s.long("stamp"), s.long("checked"),
                forge?.let { Source.Page(it, s.str("site"), s.str("project")) }, s.str("pkg"),
            )
        }.filter { it.id.isNotEmpty() && (it.page != null || it.fingerprint.length == 64) }
        val pins = o.list("pins").map { Pin(it.str("pkg"), it.str("name"), it.str("cert"), it.str("source")) }.filter { it.cert.length == 64 }
        sources to pins
    }.getOrDefault(emptyList<OwnerSource>() to emptyList())

    internal fun write(file: File, sources: List<OwnerSource>, pins: List<Pin>) {
        val text = JsonStream.write(
            mapOf(
                "sources" to sources.map {
                    mapOf(
                        "id" to it.id, "name" to it.name, "address" to it.address, "fingerprint" to it.fingerprint, "holder" to it.holder,
                        "stamp" to it.stamp, "checked" to it.checked, "forge" to it.page?.forge?.name.orEmpty(),
                        "site" to it.page?.site.orEmpty(), "project" to it.page?.project.orEmpty(), "pkg" to it.pkg,
                    )
                },
                "pins" to pins.map { mapOf("pkg" to it.pkg, "name" to it.name, "cert" to it.cert, "source" to it.source) },
            ),
        )
        // Beside it, then swapped, so losing power halfway leaves the old one.
        val next = File(file.path + ".new")
        next.writeText(text)
        if (!next.renameTo(file)) next.delete()
    }

    private suspend fun save(context: Context) {
        val s = list.toList()
        val p = pins.values.toList()
        withContext(Dispatchers.IO) { synchronized(this@Sources) { write(state(context), s, p) } }
    }

    /** What was found at a typed address, for the owner to say yes or no to. */
    internal class Found(
        val source: OwnerSource,
        val count: Int,
        /** True when the address itself said which fingerprint to expect, and it was right. */
        val expected: Boolean,
        val entry: RepoIndex.Entry?,
        /** For a release page: its newest release, and the file for this TV. */
        val release: String = "",
    )

    /** Looks at an address without adding it. Throws a [Problem] with the reason when it is no good. */
    internal suspend fun look(context: Context, typed: String): Found = working("Looking") {
        withContext(Dispatchers.IO) {
            when (val a = Address.parse(typed)) {
                is Address.Release -> page(Source.Page(a.forge, a.site, a.project))
                is Address.Repo -> repo(context, a)
            }
        }
    }.also { f -> if (list.any { it.address == f.source.address }) throw Problem("That source is already in your list") }

    private fun page(page: Source.Page): Found {
        val newest = Releases.latest(page)
        Releases.pick(newest.files, machine.abis) ?: throw Problem("The newest release has no app file for this TV")
        val address = "${page.site}/${page.project}"
        return Found(
            OwnerSource(id("page $address"), clean(page.project.substringAfterLast('/'), 40), address, page = page),
            count = 1, expected = false, entry = null, release = newest.tag,
        )
    }

    private fun repo(context: Context, a: Address.Repo): Found {
        // Most repositories live at one of two places under a site, so the short address is enough.
        val places = listOf(a.url, "${a.url}/fdroid/repo", "${a.url}/repo").let { if (a.url.endsWith("/repo")) it.take(1) else it }
        for (url in places) {
            val entry = entry(context, url) ?: continue
            if (a.fingerprint != null && a.fingerprint != entry.fingerprint) {
                throw Problem("The signature does not match the fingerprint in that address. Do not use this source")
            }
            val host = URL(url).host
            return Found(OwnerSource(id("repo $url"), host, url, entry.fingerprint, entry.holder), entry.apps, a.fingerprint != null, entry)
        }
        // A site of the owner's own that publishes releases, such as Forgejo or Gitea.
        val u = URL(a.url)
        val path = u.path.trim('/')
        if (a.fingerprint == null && u.protocol == "https" && path.count { it == '/' } == 1) {
            runCatching { page(Source.Page(Forge.Gitea, a.url.removeSuffix("/$path"), path)) }.getOrNull()?.let { return it }
        }
        throw Problem("No list of apps was found at that address")
    }

    /** Fetches and checks a repository's signed entry. Null when there is none at that address. */
    private fun entry(context: Context, url: String): RepoIndex.Entry? {
        val bytes = Fetch.bytes(url + RepoIndex.ENTRY, RepoIndex.MAX_ENTRY) ?: return null
        val file = File.createTempFile("entry", ".jar", context.cacheDir)
        try {
            file.writeBytes(bytes)
            return RepoIndex.entry(file)
        } finally {
            file.delete()
        }
    }

    /** Adds what [look] found, after the owner said yes. */
    internal suspend fun add(context: Context, found: Found) {
        val ctx = context.applicationContext
        var source = found.source
        if (found.entry != null) source = working("Reading the list of apps") { withContext(Dispatchers.IO) { fetch(ctx, source, found.entry) } }.let { (s, a) ->
            apps[s.id] = a
            s
        }
        list.removeAll { it.id == source.id }
        list += source
        save(ctx)
    }

    /** Downloads the list an entry names, checks it against the signature, and keeps what this TV can use. */
    private fun fetch(context: Context, source: OwnerSource, entry: RepoIndex.Entry): Pair<OwnerSource, List<RepoApp>> {
        RepoIndex.accept(entry, source.fingerprint, source.stamp)
        val file = File.createTempFile("index", ".json", context.cacheDir)
        try {
            val c = Fetch.open(source.address + entry.index)
            val hash = MessageDigest.getInstance("SHA-256")
            try {
                if (c.responseCode != 200) throw Problem("The source answered ${c.responseCode}")
                var done = 0L
                c.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            if (done > entry.size) throw Problem("The source's list is not the one that was signed. Nothing was used")
                            hash.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            if (hash.digest().joinToString("") { "%02x".format(it) } != entry.sha256) {
                throw Problem("The source's list is not the one that was signed. Nothing was used")
            }
            val (name, found) = file.inputStream().use { RepoIndex.read(it, machine) }
            RepoIndex.save(found, index(context, source.id))
            return source.copy(name = name.ifEmpty { source.name }, holder = entry.holder, stamp = entry.stamp, checked = System.currentTimeMillis()) to found
        } catch (e: JsonStream.Malformed) {
            throw Problem("The source's list cannot be read")
        } finally {
            file.delete()
        }
    }

    /** Asks a repository whether its list changed, and reads it if so. Call from the main thread. */
    internal suspend fun refresh(context: Context, id: String, force: Boolean = true) {
        val ctx = context.applicationContext
        val source = list.firstOrNull { it.id == id && it.isRepo } ?: return
        if (!force && System.currentTimeMillis() - source.checked < EVERY_MS) return
        val (now, found) = working("Checking ${source.name}") {
            withContext(Dispatchers.IO) {
                val entry = entry(ctx, source.address) ?: throw Problem("${source.name} no longer has a list of apps")
                RepoIndex.accept(entry, source.fingerprint, source.stamp)
                if (entry.stamp == source.stamp && !apps[id].isNullOrEmpty()) source.copy(checked = System.currentTimeMillis()) to null
                else fetch(ctx, source, entry)
            }
        }
        // It may have been removed meanwhile.
        val at = list.indexOfFirst { it.id == id }
        if (at < 0) return
        list[at] = now
        if (found != null) apps[id] = found
        save(ctx)
    }

    /** Forgets a source and who signs its apps. The apps themselves stay, without updates from here. */
    suspend fun remove(context: Context, id: String) {
        val ctx = context.applicationContext
        list.removeAll { it.id == id }
        apps.remove(id)
        pins.values.filter { it.source == id }.forEach { pins.remove(it.pkg) }
        withContext(Dispatchers.IO) {
            index(ctx, id).delete()
            File(folder(ctx), "icons-$id").deleteRecursively()
        }
        save(ctx)
    }

    /** Keeps the signer of an app the owner said yes to. */
    internal suspend fun pin(context: Context, sourceId: String, pkg: String, name: String, cert: String) {
        val at = list.indexOfFirst { it.id == sourceId }
        if (at < 0) return
        pins[pkg] = Pin(pkg, name, cert, sourceId)
        if (list[at].page != null) list[at] = list[at].copy(pkg = pkg, name = name)
        save(context.applicationContext)
    }

    /** One app of a repository, in the shape the rest of Get apps works with. */
    internal fun storeApp(source: OwnerSource, app: RepoApp) = StoreApp(
        app.pkg, app.name, app.blurb, source.name, Source.Repo(source.id, app.pkg), pin(source, app.pkg)?.cert ?: app.cert, mb = megabytes(app.size),
    )

    /** The apps of one repository whose name or description holds every word of [query]. */
    internal fun search(source: OwnerSource, query: String): List<StoreApp> =
        TvApps.search(query, apps[source.id].orEmpty().map { storeApp(source, it) })

    /** The app behind a release page. Until the first install, which app that is is not known. */
    internal fun storeApp(source: OwnerSource): StoreApp {
        val pin = pin(source, source.pkg)
        return StoreApp(pin?.pkg ?: source.id, source.name, source.address.removePrefix("https://"), source.name, source.page!!, pin?.cert.orEmpty())
    }

    private fun pin(source: OwnerSource, pkg: String) = pins[pkg]?.takeIf { it.source == source.id }

    /** The source an app comes from. Null for the apps tv-freedom picked itself. */
    internal fun of(app: StoreApp): OwnerSource? = when (val s = app.source) {
        is Source.Repo -> list.firstOrNull { it.id == s.id }
        is Source.Page -> list.firstOrNull { it.page == s }
        else -> null
    }

    internal fun entryFor(source: Source.Repo): RepoApp? = apps[source.id]?.firstOrNull { it.pkg == source.pkg }

    /** Every app the owner said yes to, so Updates covers them. */
    internal fun pinned(): List<StoreApp> = pins.values.mapNotNull { pin ->
        val source = list.firstOrNull { it.id == pin.source } ?: return@mapNotNull null
        if (source.page != null) storeApp(source)
        else StoreApp(pin.pkg, pin.name, "", source.name, Source.Repo(source.id, pin.pkg), pin.cert)
    }

    /** Before looking for updates: brings the lists up to date of the repositories an app was installed from. */
    internal suspend fun refreshUsed(context: Context, force: Boolean): Boolean {
        load(context)
        var all = true
        for (id in pins.values.map { it.source }.distinct()) {
            runCatching { refresh(context, id, force) }.onFailure {
                Log.w(TAG, "source not refreshed: ${it.message}")
                all = false
            }
        }
        return all
    }

    private suspend fun <T> working(what: String, block: suspend () -> T): T {
        busy = what
        try {
            return block()
        } finally {
            busy = null
        }
    }

    private fun id(address: String) = "src" + sha256(address.toByteArray()).take(16)

    internal fun iconFile(context: Context, source: String, sha: String) = File(File(folder(context), "icons-$source"), sha)
}

/** Sizes are shown rounded: what matters is whether an app is small or large. */
internal fun megabytes(bytes: Long): Int = if (bytes <= 0) 0 else maxOf(1, ((bytes + 500_000) / 1_000_000).toInt())
