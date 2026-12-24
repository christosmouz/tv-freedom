package org.tvfreedom.core.store

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.tvfreedom.core.BuildConfig
import java.net.URLDecoder
import java.security.MessageDigest

/** A newer release of an app that is on the TV. */
data class Update(val app: StoreApp, val installed: String, val latest: String)

/**
 * Looks for newer releases of the apps that came from Get apps, and of
 * tv-freedom itself, so nothing on the TV quietly goes stale.
 *
 * It asks each app's own source what its newest release is: one small request
 * per app, nothing downloaded. An update is offered only for an app that is
 * signed by the makers the catalog pins, because Android refuses anything
 * else. Installing one goes through [Installer], with the same checks as a
 * first install.
 *
 * How "newer" is decided:
 *  - F-Droid states a version number per release: a higher one is newer.
 *  - Elsewhere a release has a name (a tag, or a file name). When Get apps
 *    installed the app it wrote that name down; a different name later means
 *    a newer release. For apps that came another way, the numbers in the
 *    release name are compared with the installed version.
 */
object Updates {
    private const val TAG = "tvf-updates"
    private const val PREFS = "tvf_updates"
    private const val K_CHECKED = "checked"
    private const val EVERY_MS = 12 * 60 * 60 * 1000L

    /** Updates waiting, by package name. */
    val available = mutableStateMapOf<String, Update>()
    var checking by mutableStateOf(false)
        private set

    /** When the last check finished. Zero before the first one. */
    var checkedAt by mutableLongStateOf(0L)
        private set

    /** True when the last check could not reach some source, so "up to date" is not certain. */
    var incomplete by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The newest release at a source: its name, and the version to show. */
    internal class Latest(val marker: String, val code: Long? = null, val label: String = marker)

    /** Release names seen at install time, kept until Android says the install worked. */
    private val pending = HashMap<String, String>()

    /** tv-freedom itself, once it has a place to publish releases. Signed by whoever signed this copy. */
    fun self(context: Context): StoreApp? {
        if (BuildConfig.UPDATE_REPO.isBlank()) return null
        val cert = signers(context, context.packageName).firstOrNull() ?: return null
        return StoreApp(
            context.packageName, "tv-freedom", "This home screen", "",
            Source.GitHub(BuildConfig.UPDATE_REPO, arm64 = SELF, early = true), cert, listed = false,
        )
    }

    /** Checks unless that was done in the last half day. Call from the main thread. */
    fun refresh(context: Context, force: Boolean = false) {
        val ctx = context.applicationContext
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (checkedAt == 0L) checkedAt = sp.getLong(K_CHECKED, 0)
        if (checking || (!force && System.currentTimeMillis() - checkedAt < EVERY_MS)) return
        checking = true
        scope.launch {
            try {
                var failed = !Sources.refreshUsed(ctx, force)
                val pool = Catalog.apps + TvApps.load(ctx) + listOfNotNull(self(ctx)) + Sources.pinned()
                val found = withContext(Dispatchers.IO) {
                    val pm = ctx.packageManager
                    val candidates = pool.filter { it.source !is Source.Store }.mapNotNull { app ->
                        val info = runCatching { pm.getPackageInfo(app.pkg, 0) }.getOrNull() ?: return@mapNotNull null
                        // A copy signed by someone else (a store's own build) cannot be updated from here.
                        if (app.cert !in signers(ctx, app.pkg)) return@mapNotNull null
                        app to info
                    }.distinctBy { (app, _) -> app.pkg }
                    candidates.map { (app, info) ->
                        async {
                            try {
                                check(sp.getString(recordKey(app.pkg), null), app, info)
                            } catch (e: Exception) {
                                Log.w(TAG, "check ${app.pkg} failed: ${e.message}")
                                failed = true
                                null
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                available.clear()
                found.forEach { available[it.app.pkg] = it }
                incomplete = failed
                checkedAt = System.currentTimeMillis()
                sp.edit().putLong(K_CHECKED, checkedAt).apply()
                Log.i(TAG, "checked: ${found.size} updates" + if (failed) ", some sources did not answer" else "")
            } finally {
                checking = false
            }
        }
    }

    private fun check(record: String?, app: StoreApp, info: PackageInfo): Update? {
        val latest = latest(app.source) ?: return null
        val code = versionCode(info)
        val name = info.versionName.orEmpty()
        val newer = when {
            latest.code != null -> latest.code > code
            record != null && record.substringAfterLast('\t').toLongOrNull() == code ->
                record.substringBeforeLast('\t') != latest.marker
            else -> isNewer(latest.marker, name)
        }
        return if (newer) Update(app, name.ifEmpty { "?" }, latest.label) else null
    }

    /** Asks a source for its newest release. Null when the source has none to compare. */
    internal fun latest(source: Source): Latest? = when (source) {
        is Source.GitHub -> if (source.early) early(source) else tag(source.repo)
        is Source.Url -> {
            // Some makers publish the version number next to the file.
            source.version?.let { at -> Installer.text(at).trim().toLongOrNull()?.let { return Latest(it.toString(), it) } }
            val repo = GITHUB_LATEST.find(source.url)?.groupValues?.get(1)
            when {
                repo != null -> tag(repo)
                // F-Droid's own client is served from a fixed address; its listing has the version.
                source.url.startsWith("https://f-droid.org/") -> fdroid("org.fdroid.fdroid")
                else -> null
            }
        }
        is Source.FDroid -> fdroid(source.pkg)
        is Source.Repo -> Sources.entryFor(source)?.let { Latest(it.code.toString(), it.code, it.version) }
        is Source.Page -> if (source.forge == Forge.GitHub) tag(source.project) else Releases.latest(source).tag.let { Latest(it, label = it.removePrefix("v")) }
        is Source.Listing -> Regex(source.file).find(Installer.text(source.page))?.value?.let {
            Latest(it, label = numbers(it).joinToString("."))
        }
        is Source.Store -> null
    }

    private fun early(source: Source.GitHub): Latest? {
        val tag = Releases.early(source.repo, Regex(source.arm64))?.tag ?: return null
        return Latest(tag, label = tag.removePrefix("v"))
    }

    /** The newest release's tag, read from where GitHub sends "releases/latest". */
    private fun tag(repo: String): Latest? {
        val c = Installer.open("https://github.com/$repo/releases/latest")
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "HEAD"
            val to = c.getHeaderField("Location") ?: throw IllegalStateException("GitHub answered ${c.responseCode}")
            val tag = URLDecoder.decode(to.substringAfter("/releases/tag/", ""), "UTF-8")
            return if (tag.isEmpty()) null else Latest(tag, label = tag.removePrefix("v"))
        } finally {
            c.disconnect()
        }
    }

    private fun fdroid(pkg: String): Latest {
        val json = JSONObject(Installer.text("https://f-droid.org/api/v1/packages/$pkg"))
        val code = json.getLong("suggestedVersionCode")
        val list = json.optJSONArray("packages")
        var label = code.toString()
        for (i in 0 until (list?.length() ?: 0)) {
            val p = list!!.getJSONObject(i)
            if (p.optLong("versionCode") == code) label = p.optString("versionName", label)
        }
        return Latest(code.toString(), code, label)
    }

    /** Called by the installer before a download, so the release's name can be written down afterwards. */
    internal fun noteRelease(app: StoreApp) {
        runCatching { latest(app.source) }.getOrNull()?.let { noteRelease(app.pkg, it.marker) }
    }

    internal fun noteRelease(pkg: String, marker: String) {
        synchronized(pending) { pending[pkg] = marker }
    }

    /** Called when Android reports that an install worked. */
    internal fun installed(context: Context, pkg: String) {
        val marker = synchronized(pending) { pending.remove(pkg) }
        val info = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        if (marker != null && info != null) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(recordKey(pkg), marker + "\t" + versionCode(info)).apply()
        }
        available.remove(pkg)
    }

    private fun recordKey(pkg: String) = "from:$pkg"

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    /** SHA-256 of every certificate an installed app is signed with. */
    @Suppress("DEPRECATION")
    internal fun signers(context: Context, pkg: String): List<String> = runCatching {
        val pm = context.packageManager
        val list = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        }
        list.orEmpty().map { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }.getOrDefault(emptyList())

    /** This app's own file. A number has to follow, so the phone's app is never taken for it. */
    internal const val SELF = """tv-freedom-[0-9].*\.apk"""

    private val GITHUB_LATEST = Regex("""^https://github\.com/([^/]+/[^/]+)/releases/latest/download/""")

    /** The numbers in a version or a release name, in order: "v0.20.1" gives 0, 20, 1. */
    internal fun numbers(text: String): List<Long> =
        Regex("""\d+""").findAll(text).mapNotNull { it.value.take(15).toLongOrNull() }.toList()

    /**
     * True when [release] names a higher version than [installed]. Compared
     * number by number over the numbers both have, so a build suffix on
     * either side ("1.2.3-tv", "1.2.3 (45)") does not look like a new release.
     */
    internal fun isNewer(release: String, installed: String): Boolean {
        val a = numbers(release)
        val b = numbers(installed)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until minOf(a.size, b.size)) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }
}
