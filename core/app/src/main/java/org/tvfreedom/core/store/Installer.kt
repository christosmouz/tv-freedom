package org.tvfreedom.core.store

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Where one app is in its install, as shown on its row. */
sealed interface InstallState {
    data class Downloading(val fraction: Float?) : InstallState
    data object Checking : InstallState
    data object Installing : InstallState
    data class Failed(val reason: String) : InstallState
}

/**
 * Installs catalog apps: finds the newest release at its source, downloads
 * it, checks that it is the app it claims to be and is signed by the same
 * people as before, then hands it to Android's own installer.
 *
 * Android shows its own "Install?" prompt once per app. Nothing can skip
 * that without system privileges, and nothing here tries to.
 */
object Installer {
    private const val TAG = "tvf-store"
    private const val ACTION_RESULT = "org.tvfreedom.core.store.INSTALL_RESULT"
    private const val EXTRA_PKG = "pkg"

    /** State per package name. No entry means nothing is happening. */
    val states = mutableStateMapOf<String, InstallState>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * An app from one of the owner's own sources, downloaded and read but not
     * installed: the owner is shown who signs it and decides. [known] is set
     * when the app claims to be one tv-freedom knows, signed by someone else.
     */
    class Ask internal constructor(
        val app: StoreApp,
        val source: OwnerSource,
        val pkg: String,
        val name: String,
        val version: String,
        val mb: Int,
        val cert: String,
        val holder: String,
        val known: String?,
        internal val file: File,
        internal val marker: String?,
    )

    /** The question waiting for the owner, if any. Get apps shows it. */
    var ask by mutableStateOf<Ask?>(null)
        private set

    /** The owner's answer. Yes keeps the signer, and only that signer is accepted from then on. */
    fun answer(context: Context, yes: Boolean) {
        val a = ask ?: return
        ask = null
        if (!yes) {
            states.remove(a.app.pkg)
            scope.launch(Dispatchers.IO) { a.file.delete() }
            return
        }
        val ctx = context.applicationContext
        states.remove(a.app.pkg)
        states[a.pkg] = InstallState.Installing
        scope.launch {
            try {
                Sources.pin(ctx, a.source.id, a.pkg, a.name, a.cert)
                val app = a.app.copy(pkg = a.pkg, name = a.name, cert = a.cert)
                withContext(Dispatchers.IO) {
                    verify(ctx, app, a.file)
                    a.marker?.let { Updates.noteRelease(a.pkg, it) }
                    commit(ctx, app, a.file)
                }
            } catch (e: Exception) {
                Log.w(TAG, "install ${a.pkg} failed", e)
                states[a.pkg] = InstallState.Failed(e.message ?: "Something went wrong")
            }
        }
    }

    /** The first install of an app from an owner's source: download it, read it, then ask. */
    private suspend fun prepare(ctx: Context, app: StoreApp, source: OwnerSource) {
        if (ask != null) throw Problem("Answer the open question first")
        val a = withContext(Dispatchers.IO) {
            val latest = Updates.latest(app.source)
            val file = download(ctx, app, resolve(app.source))
            states[app.pkg] = InstallState.Checking
            val info = read(ctx, file)
            val pkg = info.packageName
            val signers = signers(info)
            fun refuse(why: String): Nothing {
                file.delete()
                throw Problem(why)
            }
            // The signer a later update has to match: the one in use now, not an older one it replaced.
            val now = signers.lastOrNull() ?: refuse("The download is not signed, so Android would not install it")
            val cert = sha256(now)
            if (app.source is Source.Repo) {
                if (pkg != app.pkg) refuse("The download is a different app than expected")
                if (app.cert != cert) refuse("The download is not signed by who the source says. Nothing was installed")
            }
            if (pkg == ctx.packageName) refuse("tv-freedom only updates itself from its own releases")
            val here = Updates.signers(ctx, pkg)
            if (here.isNotEmpty() && cert !in here) {
                refuse("The TV already has this app, signed by someone else. Uninstall that one first")
            }
            val known = (Catalog.apps + TvApps.load(ctx)).firstOrNull { it.pkg == pkg && it.cert.isNotEmpty() && it.cert != cert }
            Ask(
                app, source, pkg,
                name = clean(runCatching { info.applicationInfo!!.also { it.sourceDir = file.path; it.publicSourceDir = file.path }.loadLabel(ctx.packageManager).toString() }.getOrDefault(app.name), 60).ifEmpty { pkg },
                version = clean(info.versionName.orEmpty(), 40),
                mb = megabytes(file.length()),
                cert = cert,
                holder = runCatching { holder(CertificateFactory.getInstance("X.509").generateCertificate(now.inputStream()) as X509Certificate) }.getOrDefault(""),
                known = known?.name ?: Sources.pins[pkg]?.takeIf { it.cert != cert }?.name,
                file = file,
                marker = latest?.marker,
            )
        }
        ask = a
    }

    fun install(context: Context, app: StoreApp) {
        val busy = states[app.pkg]
        if (busy != null && busy !is InstallState.Failed) return
        val ctx = context.applicationContext
        if (app.source is Source.Store) {
            // A store app fetches it. market: links are answered by the Play Store and by Aurora Store.
            val page = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${app.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(page) }.isFailure) {
                states[app.pkg] = InstallState.Failed("Install Aurora Store first, under More apps")
            }
            return
        }
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            // Android asks the owner once to let this app install others.
            states[app.pkg] = InstallState.Failed("Allow installs for tv-freedom, then press again")
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        states[app.pkg] = InstallState.Downloading(null)
        scope.launch {
            try {
                val owned = Sources.of(app)
                if (owned != null && Sources.pins[app.pkg]?.source != owned.id) {
                    prepare(ctx, app, owned)
                    return@launch
                }
                val file = withContext(Dispatchers.IO) {
                    // Which release this is gets written down, so a later one is known to be newer.
                    Updates.noteRelease(app)
                    val url = resolve(app.source)
                    download(ctx, app, url)
                }
                states[app.pkg] = InstallState.Checking
                withContext(Dispatchers.IO) { verify(ctx, app, file) }
                states[app.pkg] = InstallState.Installing
                withContext(Dispatchers.IO) { commit(ctx, app, file) }
            } catch (e: Exception) {
                Log.w(TAG, "install ${app.pkg} failed", e)
                states[app.pkg] = InstallState.Failed(e.message ?: "Something went wrong")
            }
        }
    }

    /**
     * The same download and the same checks, asked for from the phone remote.
     * The file is then installed over the TV's debugging link, so no prompt
     * covers what is on screen. Only catalog apps, and only after the signer check.
     */
    fun installQuietly(context: Context, app: StoreApp) {
        val busy = states[app.pkg]
        if (busy != null && busy !is InstallState.Failed) return
        val ctx = context.applicationContext
        if (app.source is Source.Store) {
            states[app.pkg] = InstallState.Failed("This one comes from the TV's app store")
            return
        }
        states[app.pkg] = InstallState.Downloading(null)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Updates.noteRelease(app)
                    val file = download(ctx, app, resolve(app.source))
                    states[app.pkg] = InstallState.Checking
                    verify(ctx, app, file)
                    states[app.pkg] = InstallState.Installing
                    // Somewhere the debugging shell can read.
                    val shared = File(ctx.getExternalFilesDir(null), "${app.pkg}.apk")
                    file.copyTo(shared, overwrite = true)
                    file.delete()
                    val done = org.tvfreedom.core.remote.RemoteInput.shell(
                        ctx, "cat '${shared.path}' | pm install -r -i ${ctx.packageName} -S ${shared.length()}", long = true,
                    )
                    shared.delete()
                    if (!done) throw Problem("The TV refused the install")
                    // The file sat for a moment where the debugging shell could read it. Whatever was
                    // installed has to carry the signature that was checked, or it does not stay.
                    if (app.cert !in Updates.signers(ctx, app.pkg)) {
                        org.tvfreedom.core.remote.RemoteInput.shell(ctx, "pm uninstall ${app.pkg}")
                        throw Problem("What was installed is not the app that was checked, so it was removed")
                    }
                }
                states.remove(app.pkg)
                Updates.installed(ctx, app.pkg)
            } catch (e: Exception) {
                Log.w(TAG, "quiet install ${app.pkg} failed", e)
                states[app.pkg] = InstallState.Failed(e.message ?: "Something went wrong")
            }
        }
    }

    internal fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "tv-freedom")
        }

    internal fun text(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode == 403 || c.responseCode == 429) {
                throw Problem("The download site is limiting requests. Try again later")
            }
            if (c.responseCode != 200) throw Problem("The download site answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun is64() = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().startsWith("arm64")

    /** Turns a source into the URL of the newest APK for this TV. */
    private fun resolve(source: Source): String = when (source) {
        is Source.Url -> source.url
        is Source.GitHub -> if (source.early) {
            val file = Regex(source.arm64)
            Releases.early(source.repo, file)?.files?.firstOrNull { file.matches(it.name) }?.url
                ?: throw Problem("The newest release has no file for this TV")
        } else {
            val pattern = Regex(if (is64()) source.arm64 else source.arm ?: source.arm64)
            val assets = JSONObject(text("https://api.github.com/repos/${source.repo}/releases/latest"))
                .optJSONArray("assets")
            var found: String? = null
            for (i in 0 until (assets?.length() ?: 0)) {
                val a = assets!!.getJSONObject(i)
                if (pattern.matches(a.getString("name"))) {
                    found = a.getString("browser_download_url")
                    break
                }
            }
            found ?: throw Problem("The newest release has no file for this TV")
        }
        is Source.Store -> throw Problem("This app comes from an app store")
        is Source.Repo -> {
            val from = Sources.list.firstOrNull { it.id == source.id } ?: throw Problem("That source was removed")
            from.address + (Sources.entryFor(source) ?: throw Problem("The source no longer has this app")).file
        }
        is Source.Page -> Releases.pick(Releases.latest(source).files, Sources.machine.abis)?.url
            ?: throw Problem("The newest release has no file for this TV")
        is Source.Listing -> {
            val name = Regex(if (is64()) source.file else source.arm ?: source.file).find(text(source.page))?.value
                ?: throw Problem("The download page lists no file for this TV")
            source.page.trimEnd('/') + "/" + name
        }
        is Source.FDroid -> {
            val code = JSONObject(text("https://f-droid.org/api/v1/packages/${source.pkg}"))
                .getLong("suggestedVersionCode")
            "https://f-droid.org/repo/${source.pkg}_$code.apk"
        }
    }

    private fun download(context: Context, app: StoreApp, url: String): File {
        // The owner's own sources have their own rules: a signed repository may be a plain server at home.
        val owned = app.source is Source.Repo || app.source is Source.Page
        if (!url.startsWith("https://") && app.source !is Source.Repo) throw Problem("Refusing a download that is not encrypted")
        val listed = (app.source as? Source.Repo)?.let { Sources.entryFor(it) ?: throw Problem("The source no longer has this app") }
        val hash = MessageDigest.getInstance("SHA-256")
        val dir = File(context.cacheDir, "store").apply { mkdirs() }
        val file = File(dir, "${app.pkg}.apk")
        val c = if (owned) Fetch.open(url) else open(url)
        try {
            if (c.responseCode != 200) throw Problem("The download answered ${c.responseCode}")
            val total = c.contentLengthLong
            if (total > MAX_BYTES) throw Problem("The download is larger than expected")
            var done = 0L
            var shown = -1
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (listed != null) hash.update(buf, 0, n)
                        done += n
                        if (done > MAX_BYTES) throw Problem("The download is larger than expected")
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != shown) {
                                shown = pct
                                states[app.pkg] = InstallState.Downloading(pct / 100f)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw Problem("The download was cut short")
            // The signed list says exactly which file this has to be.
            if (listed != null && hash.digest().joinToString("") { "%02x".format(it) } != listed.sha256) {
                file.delete()
                throw Problem("The download is not the file the source lists. Nothing was installed")
            }
        } finally {
            c.disconnect()
        }
        return file
    }

    /** The file must be the app that was asked for, signed by the pinned key. */
    private fun verify(context: Context, app: StoreApp, file: File) {
        val info = read(context, file)
        if (info.packageName != app.pkg) {
            file.delete()
            throw Problem("The download is a different app than expected")
        }
        if (app.cert !in signers(info).map(::sha256)) {
            file.delete()
            throw Problem(
                if (Sources.of(app) == null) "The download is not signed by the app's makers. Nothing was installed"
                else "This app is now signed by someone else than when you added it. Nothing was installed",
            )
        }
    }

    private fun read(context: Context, file: File): PackageInfo {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return context.packageManager.getPackageArchiveInfo(file.path, flags) ?: run {
            file.delete()
            throw Problem("The download is not a valid app")
        }
    }

    /** The certificates a downloaded file is signed with, oldest first when the makers changed theirs. */
    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): List<ByteArray> = (
        if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            info.signatures
        }
        ).orEmpty().map { it.toByteArray() }

    private fun commit(context: Context, app: StoreApp, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.pkg)
            setSize(file.length())
            // An update to an app that came from here needs no second "Install?" from Android 12 on.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out, 1 shl 16) }
                session.fsync(out)
            }
            val intent = Intent(context, Receiver::class.java).setAction(ACTION_RESULT).putExtra(EXTRA_PKG, app.pkg)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
        }
    }

    /** Hears back from Android's installer. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.getStringExtra(EXTRA_PKG) ?: return
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    // Android's own "Install?" prompt.
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    runCatching { context.startActivity(confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { states[pkg] = InstallState.Failed("Android could not show its install prompt") }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    states.remove(pkg)
                    Updates.installed(context, pkg)
                    File(File(context.cacheDir, "store"), "$pkg.apk").delete()
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> states.remove(pkg)
                else -> {
                    Log.w(TAG, "install $pkg: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    states[pkg] = InstallState.Failed(
                        when (status) {
                            PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough free space"
                            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This app does not run on this TV"
                            PackageInstaller.STATUS_FAILURE_CONFLICT -> "A different build of this app is already installed"
                            else -> "Android refused the install"
                        },
                    )
                }
            }
        }
    }

    private const val MAX_BYTES = 400L * 1024 * 1024
}
