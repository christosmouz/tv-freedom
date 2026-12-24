package org.tvfreedom.core.tv

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.shield.CutOff
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/** Something an app may do that its owner can take back. */
enum class Right(val id: String, val means: String, val short: String) {
    Install("install", "May install other apps", "install apps"),
    Accessibility("access", "May read the screen and press buttons", "read the screen"),
    Notifications("notify", "May read notifications and see what is playing", "notifications"),
    Mic("mic", "May use the microphone", "microphone"),
    Usage("usage", "May see which apps you use, and when", "what you use"),
}

/** One right one app has, or had until the owner took it back. */
class Holder(val right: Right, val pkg: String, val label: String, val taken: Boolean, val cameBack: Boolean, val note: String?, val change: Change, val preinstalled: Boolean) {
    val item get() = change.item
}

/**
 * What is known about content recognition on this TV: the function that takes
 * samples of the picture or sound and has them matched. It is part of the TV,
 * and only sometimes a package of its own, so finding none proves nothing.
 */
class Recognition(
    val on: List<Bloat>,
    val off: List<Bloat>,
    /** System parts known to hold it, which the TV needs for other things. */
    val builtin: List<Bloat>,
    /** Whose servers get no answer on this TV right now. Null when no filter is set, or it could not be tried. */
    val servers: Map<String, Boolean>?,
)

/** What the page shows, as read from the TV. Null means it could not be read. */
class LockState(
    val plan: CleanupPlan,
    /** Trackers the catalog would turn off that are still on. */
    val trackers: List<Bloat>,
    val trackersOff: Int,
    /** The Private DNS server the TV is set to. Empty when there is none. */
    val dns: String,
    val dnsWorking: Boolean,
    /** True when no filter is set here because the network the TV is on has one. */
    val networkFilters: Boolean,
    val vpn: Boolean,
    val cutOff: Int,
    val cutOffRunning: Boolean,
    val updatesAsk: Boolean,
    val updatesCameBack: Boolean,
    /** True when a computer on the network can reach the debugging port. */
    val debugOpen: Boolean,
    val debugOn: Boolean,
    /** False when the TV lets any computer in without asking. */
    val debugAsks: Boolean?,
    val wirelessDebug: Boolean,
    val holders: List<Holder>,
    /** Rights that belong to the TV itself or to this app, and stay. */
    val fixed: Int,
    /** Rights that could not be read without the link. */
    val unread: Set<Right>,
    /** Rows with a change on record. */
    val changed: Set<String>,
    /** Packages turned off by this app, on this page or on Clean up this TV. */
    val packagesOff: Int?,
    val recognition: Recognition,
    /** Rights the main action takes back. */
    val takeable: List<Holder>,
)

/**
 * Closes what can be closed on a TV without root, and says what cannot.
 *
 * Everything shown is read from the TV each time. Every change is written
 * down before it is made, in the app and in a file on the TV, with what was
 * there before. Packages go through [Cleanup] and its ten-minute trial.
 */
object Lockdown {
    private const val TAG = "tvf-lockdown"
    private const val FILE = "/data/local/tmp/tvf-lockdown"
    private const val DEBUG_PORT = 5555

    const val DNS = "dns"
    const val UPDATES = "updates.google"
    const val DEBUGGING = "debugging"
    const val WIRELESS = "debugging.wireless"

    private const val ACCESSIBILITY = "enabled_accessibility_services"
    private const val LISTENERS = "enabled_notification_listeners"
    private val OPS = mapOf(Right.Install to "REQUEST_INSTALL_PACKAGES", Right.Usage to "GET_USAGE_STATS")

    /** Google's own services keep what they have: apps people pay for depend on them. */
    private val GOOGLE_CORE = setOf("com.google.android.gms", "com.google.android.gsf", "com.android.vending")

    // The record.

    private fun file(context: Context) = File(context.filesDir, "lockdown")

    /** What is on record. Null when the record cannot be read; nothing may be changed then. */
    fun record(context: Context): List<Change>? =
        file(context).takeIf { it.exists() }?.let { f -> runCatching { Change.parse(f.readText()) }.getOrNull() } ?: if (file(context).exists()) null else emptyList()

    private fun write(context: Context, text: String): Boolean = runCatching {
        val tmp = File(context.filesDir, "lockdown.tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        check(tmp.renameTo(file(context)))
    }.onFailure { Log.w(TAG, "could not write the record: ${it.message}") }.isSuccess

    private fun text(list: List<Change>) = list.joinToString("") { it.line() + "\n" }

    private suspend fun writeOnTv(list: List<Change>): Boolean =
        TvShell.run(if (list.isEmpty()) "rm -f $FILE" else "printf '%s\\n' ${list.joinToString(" ") { Change.quote(it.line()) }} > $FILE").ok

    private suspend fun save(context: Context, list: List<Change>): Boolean =
        withContext(Dispatchers.IO) { write(context, text(list)) } && writeOnTv(list)

    /** After a reinstall the TV still has the record; otherwise the app's copy is the newer one. */
    private suspend fun syncRecord(context: Context) {
        val there = TvShell.run("cat $FILE 2>/dev/null || true").takeIf { it.ok }?.text ?: return
        if (!file(context).exists()) {
            if (there.isNotBlank()) withContext(Dispatchers.IO) { write(context, there + "\n") }
        } else {
            val mine = record(context) ?: return
            val theirs = Change.parse(there).orEmpty()
            // Struck off on the TV and really back: a computer put it back with "tvf lockdown undo".
            val left = mine.filter { it in theirs || !reads(context, it, undone = true) }
            if (left != mine) save(context, left) else if (theirs != mine) writeOnTv(mine)
        }
    }

    // Making and undoing changes.

    private suspend fun setting(namespace: String, name: String): String? =
        TvShell.run("settings get $namespace $name").takeIf { it.ok }?.text?.trim()?.ifEmpty { Change.UNSET }

    private fun granted(context: Context, c: Change) =
        context.packageManager.checkPermission(c.name, c.target) == PackageManager.PERMISSION_GRANTED

    private suspend fun listens(component: String): Boolean {
        val wanted = ComponentName.unflattenFromString(component)
        return Change.entries(setting("secure", LISTENERS).orEmpty()).any { ComponentName.unflattenFromString(it) == wanted }
    }

    /** Whether the TV is now the way [c] left it, or the way it was before when [undone]. */
    private suspend fun holds(context: Context, c: Change, undone: Boolean): Boolean {
        // Android writes some of these down a moment after the command returns.
        repeat(5) {
            if (reads(context, c, undone)) return true
            delay(400)
        }
        return false
    }

    private suspend fun reads(context: Context, c: Change, undone: Boolean): Boolean = when (c.kind) {
        Change.SETTING -> setting(c.target, c.name) == if (undone) c.before else c.after
        Change.LIST -> {
            val now = Change.entries(setting(c.target, c.name).orEmpty())
            val gone = Change.entries(c.before) - Change.entries(c.after).toSet()
            if (undone) now.containsAll(gone) else gone.none { it in now }
        }
        Change.OP -> Change.mode(TvShell.run("appops get ${c.target} ${c.name}").text, c.name) == if (undone) c.before else c.after
        Change.PERMISSION -> granted(context, c) == undone
        else -> listens(c.name) == undone
    }

    /** Makes [changes], checks each one, and takes all of them back when one did not hold. */
    private suspend fun make(context: Context, changes: List<Change>): String? {
        val old = record(context) ?: return "The record of earlier changes cannot be read, so nothing was changed"
        if (changes.any { !it.valid }) return "This TV answered in a way tv-freedom does not know, so nothing was changed"
        fun same(a: Change, b: Change) = a.item == b.item && a.kind == b.kind && a.target == b.target && a.name == b.name
        // Changed before and come back since: what it was the first time is what counts.
        val new = changes.map { c -> old.firstOrNull { same(it, c) }?.let { c.copy(before = it.before) } ?: c }
        if (!save(context, old.filter { o -> new.none { same(it, o) } } + new)) {
            save(context, old)
            return "Could not write the change down, so nothing was changed"
        }
        for (c in changes) {
            val out = TvShell.run(c.apply())
            if (holds(context, c, undone = false)) continue
            Log.w(TAG, "${c.item}: the TV did not keep it: ${out.text.lineSequence().firstOrNull()}")
            // Back to what it was a moment ago, which is not always what it was the first time.
            for (d in changes.reversed()) revert(context, d)
            save(context, old)
            return "The TV did not allow it, so nothing was changed"
        }
        return null
    }

    private suspend fun revert(context: Context, c: Change): Boolean {
        val now = if (c.kind == Change.LIST) setting(c.target, c.name) ?: return false else ""
        c.undo(now)?.let { TvShell.run(it) }
        return holds(context, c, undone = true)
    }

    /** Puts rows back to what they were, or every row. */
    suspend fun putBack(context: Context, vararg items: String): String? {
        var left = record(context) ?: return "The record of earlier changes cannot be read"
        val stuck = ArrayList<String>()
        for (c in left.reversed()) {
            if (items.isNotEmpty() && c.item !in items) continue
            // The app is gone, and its rights with it.
            val gone = c.kind in setOf(Change.OP, Change.PERMISSION, Change.LISTENER) &&
                runCatching { context.packageManager.getPackageInfo(c.target, PackageManager.MATCH_DISABLED_COMPONENTS) }.isFailure
            if (gone || revert(context, c)) {
                left = left - c
                save(context, left)
            } else stuck += c.item
        }
        return if (stuck.isEmpty()) null else "The TV did not put everything back: ${stuck.distinct().joinToString()}"
    }

    /** Turns the ad-blocking DNS on, checks that the TV still gets answers, and goes back when it does not. */
    suspend fun filterDns(context: Context): String? {
        val server = Trackers.first
        val home = Trackers.homeName(context)
        val mode = setting("global", "private_dns_mode") ?: return "The TV did not answer"
        val host = setting("global", "private_dns_specifier") ?: return "The TV did not answer"
        val problem = make(
            context,
            listOf(
                Change(DNS, Change.SETTING, "global", "private_dns_specifier", host, server.host),
                Change(DNS, Change.SETTING, "global", "private_dns_mode", mode, "hostname"),
            ),
        )
        if (problem != null) return problem
        val answers = Trackers.answers(context, server.host)
        if (answers && (home == null || Trackers.finds(context, home))) return null
        val stuck = putBack(context, DNS)
        return stuck ?: if (answers) "With the filter on, the TV no longer found your assistant at $home, so the filter is off again"
        else "${server.name} did not answer, so the filter is off again"
    }

    /**
     * The page's main action: everything that can be closed without risk to the
     * TV or to the owner's own apps. The packages go last, on their trial.
     */
    internal suspend fun closeAll(context: Context, s: LockState, desk: Desk): String? {
        val problems = ArrayList<String>()
        for (h in s.takeable) take(context, h)?.let { problems += "${h.label}: $it" }
        if (!s.updatesAsk) askBeforeUpdates(context)?.let { problems += "Updates: $it" }
        if (canFilter(s)) filterDns(context)?.let { problems += it }
        if (s.trackers.isNotEmpty()) desk.finished(desk.turnOff(s.trackers.map { it.pkg }.toSet(), remember = false))?.let { problems += it }
        return problems.joinToString(". ").ifEmpty { null }
    }

    fun canFilter(s: LockState) = canFilter(s.dns, s.networkFilters)
    internal fun canFilter(dns: String, networkFilters: Boolean, sdk: Int = Build.VERSION.SDK_INT) = sdk >= 28 && dns.isEmpty() && !networkFilters

    /** Asks Google's updater not to install by itself. Android's own developer option, set from here. */
    suspend fun askBeforeUpdates(context: Context): String? {
        val now = setting("global", "ota_disable_automatic_update") ?: return "The TV did not answer"
        return make(context, listOf(Change(UPDATES, Change.SETTING, "global", "ota_disable_automatic_update", now, "1")))
    }

    suspend fun closeWireless(context: Context): String? {
        val now = setting("global", "adb_wifi_enabled") ?: return "The TV did not answer"
        return make(context, listOf(Change(WIRELESS, Change.SETTING, "global", "adb_wifi_enabled", now, "0")))
    }

    suspend fun take(context: Context, holder: Holder): String? {
        val c = holder.change
        val fresh = when (c.kind) {
            // Another service may have come or gone since the page was read.
            Change.LIST -> {
                val now = setting(c.target, c.name) ?: return "The TV did not answer"
                val entries = Change.entries(now)
                val mine = entries.filter { it.substringBefore('/') == holder.pkg }
                c.copy(before = now, after = (entries - mine.toSet()).joinToString(":").ifEmpty { Change.UNSET })
            }
            Change.OP -> c.copy(before = Change.mode(TvShell.run("appops get ${c.target} ${c.name}").text, c.name) ?: return "The TV did not answer")
            else -> c
        }
        return make(context, listOf(fresh))
    }

    /**
     * Switches debugging off, which closes the port to the whole network. The
     * link this app uses is that same port, and only root can keep it for the
     * TV alone, so the phone remote and the clean-up stop with it.
     */
    suspend fun closeDebugging(context: Context): String? {
        if (!Trackers.allowed(context)) return "First take control of this TV, in Settings, This TV. Without it the way back would need a computer"
        // Stopping the debugging service would also stop the timer that ends a trial.
        if (Cleanup.trial != null) return "A change is still on trial. Keep it or put it back first"
        if (Cleanup.hold != Hold.None) return "Some apps are still being put back on. Try again when that is done"
        // The way back to it after an uninstall goes through the same service.
        if (Cleanup.homeAway(context)) return "Google\u2019s home screen is off, and without debugging it could not come back after an uninstall. Turn it on first in Clean up this TV"
        val old = record(context) ?: return "The record of earlier changes cannot be read, so nothing was changed"
        val c = Change(DEBUGGING, Change.SETTING, "global", Settings.Global.ADB_ENABLED, "1", "0")
        if (!save(context, old.filter { it.item != DEBUGGING } + c)) return "Could not write the change down, so nothing was changed"
        val done = runCatching { Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) }.getOrDefault(false)
        repeat(8) {
            delay(500)
            if (done && !TvShell.listening()) {
                TvShell.run("true") // notices that the link is gone
                return null
            }
        }
        openDebugging(context)
        return "The port stayed open, so nothing was changed"
    }

    /** Switches debugging on again. Needs no link: Android lets the app do it once setup is finished. */
    suspend fun openDebugging(context: Context): String? {
        val done = runCatching { Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1) }.getOrDefault(false)
        if (!done) return "The TV refused. Turn on USB debugging in developer options"
        record(context)?.let { list -> withContext(Dispatchers.IO) { write(context, text(list.filter { it.item != DEBUGGING })) } }
        repeat(20) {
            if (TvShell.listening()) return null
            delay(500)
        }
        return "Debugging is on, but its network port did not open. Restart the TV, or switch it on in developer options"
    }

    // Reading the TV.

    private fun read(context: Context, global: Boolean, name: String): String = runCatching {
        if (global) Settings.Global.getString(context.contentResolver, name) else Settings.Secure.getString(context.contentResolver, name)
    }.getOrNull().orEmpty()

    /** True when the debugging port answers at the address other devices use for this TV. */
    private fun reachable(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val addresses = cm.allNetworks.mapNotNull { cm.getLinkProperties(it) }.flatMap { it.linkAddresses }.map { it.address }.filterIsInstance<Inet4Address>()
        return addresses.any { a -> runCatching { Socket().use { it.connect(InetSocketAddress(a, DEBUG_PORT), 1_000) } }.isSuccess }
    }

    private fun dnsWorking(context: Context, host: String): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getLinkProperties(cm.activeNetwork ?: return false)?.privateDnsServerName == host
    }

    /** Names used by the companies that match samples from TVs. The same ones as in blocklists/. */
    private val MATCHERS = mapOf("Samba TV" to "samba.tv", "Alphonso" to "alphonso.tv", "Inscape" to "inscape.tv")
    private var tried: Pair<String, Map<String, Boolean>>? = null

    /** Asks the filter for each name and sees whether it answers. Tried once per filter, not at every look. */
    private fun matchers(context: Context, host: String): Map<String, Boolean>? {
        tried?.let { if (it.first == host) return it.second }
        fun answered(name: String) = Trackers.found(context, name)
        val out = MATCHERS.mapValues { !answered(it.value) }
        // No answer means "blocked" only while other names do get one.
        if (!answered("f-droid.org")) return null
        return out.also { tried = host to it }
    }

    private fun label(pm: PackageManager, pkg: String) =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)).toString() }.getOrDefault(pkg)

    /** Reads everything the page shows, beside the [plan] of the clean-up. Changes nothing but the record's second copy. */
    suspend fun look(context: Context, plan: CleanupPlan?): LockState = withContext(Dispatchers.IO) {
        val linked = TvShell.state == TvShell.State.Ready
        if (linked) syncRecord(context)
        val pm = context.packageManager
        val plan = plan ?: CleanupPlan(emptyList(), emptyList(), emptyList())
        val record = record(context).orEmpty()
        val tracking = setOf("acr", "telemetry")

        // Who holds what.
        val ime = org.tvfreedom.core.remote.TvKeyboard.owners(context).substringBefore('/')
        val assistant = read(context, false, "assistant").substringBefore('/')
        // Turns speech into text for every app. Android gives it the microphone back by itself.
        val speech = read(context, false, "voice_recognition_service").substringBefore('/')
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val needed = Cleanup.needed(context) + GOOGLE_CORE + setOf(context.packageName, ime, home.orEmpty())
        fun stays(pkg: String) = pkg in needed || Cleanup.isCritical(pkg) ||
            runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).uid < Process.FIRST_APPLICATION_UID }.getOrDefault(true)

        val unread = HashSet<Right>()
        val held = LinkedHashMap<String, Change>()
        var fixed = 0
        fun hold(right: Right, pkg: String, change: (String) -> Change) {
            if (stays(pkg)) fixed++ else change("${right.id}:$pkg").let { held.putIfAbsent(it.item, it) }
        }
        for ((right, op) in OPS) {
            val out = if (linked) TvShell.run("appops query-op $op allow") else null
            if (out == null || !out.ok) {
                unread += right
                continue
            }
            out.text.lines().map { it.trim() }.filter { p -> '.' in p && ' ' !in p }.distinct().forEach { pkg ->
                hold(right, pkg) { Change(it, Change.OP, pkg, op, "allow", "deny") }
            }
        }
        pm.getPackagesHoldingPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 0).forEach { p ->
            hold(Right.Mic, p.packageName) { Change(it, Change.PERMISSION, p.packageName, Manifest.permission.RECORD_AUDIO, "granted", "revoked") }
        }
        val services = read(context, false, ACCESSIBILITY)
        Change.entries(services).groupBy { it.substringBefore('/') }.forEach { (pkg, mine) ->
            val rest = (Change.entries(services) - mine.toSet()).joinToString(":").ifEmpty { Change.UNSET }
            hold(Right.Accessibility, pkg) { Change(it, Change.LIST, "secure", ACCESSIBILITY, services, rest) }
        }
        // One app can have several listeners. Each is a row of its own, so each can be put back by itself.
        Change.entries(read(context, false, LISTENERS)).forEach { name ->
            val pkg = name.substringBefore('/')
            if (stays(pkg)) fixed++
            else Change("${Right.Notifications.id}:$name", Change.LISTENER, pkg, name, "allowed", "off").let { held[it.item] = it }
        }
        val rights = Right.entries.associateBy { it.id }
        val onRecord = record.filter { it.item.substringBefore(':') in rights }.associateBy { it.item }
        val holders = (onRecord + held).values.map { c ->
            val right = rights.getValue(c.item.substringBefore(':'))
            val pkg = if (c.kind == Change.LIST) c.item.substringAfter(':') else c.target
            Holder(
                right, pkg, label(pm, pkg),
                taken = c.item !in held && right !in unread,
                cameBack = c.item in held && c.item in onRecord,
                note = when {
                    pkg == assistant -> "Your assistant. The mic button needs this"
                    pkg == speech && right == Right.Mic -> "May use the microphone, to turn speech into text for other apps. Android may give it back"
                    else -> null
                },
                change = c,
                preinstalled = runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false),
            )
        }.sortedWith(compareBy({ it.right.ordinal }, { it.label.lowercase() }, { it.item }))

        val dns = if (read(context, true, "private_dns_mode") == "hostname") read(context, true, "private_dns_specifier") else ""
        val works = dns.isNotEmpty() && dnsWorking(context, dns)
        val networkFilters = dns.isEmpty() && Trackers.networkFilters(context)
        val streaming = Cleanup.streaming(context)
        val voice = Cleanup.voice(context)
        val ask = read(context, true, "ota_disable_automatic_update") == "1"
        val offNow = (plan.off + plan.updaters.filter { !it.enabled }).map { it.pkg }.toSet()
        LockState(
            plan = plan,
            trackers = plan.steps.filter { it.category in tracking },
            trackersOff = plan.off.count { it.category in tracking },
            dns = dns,
            dnsWorking = works,
            networkFilters = networkFilters,
            vpn = CutOff.otherVpn(context),
            cutOff = Prefs.of(context).cutOff.size,
            cutOffRunning = CutOff.running,
            updatesAsk = ask,
            updatesCameBack = !ask && record.any { it.item == UPDATES },
            debugOpen = reachable(context),
            debugOn = read(context, true, Settings.Global.ADB_ENABLED) == "1",
            debugAsks = if (!linked) null else when (TvShell.run("getprop ro.adb.secure").text.trim()) { "1" -> true; "0" -> false; else -> null },
            wirelessDebug = read(context, true, "adb_wifi_enabled") == "1",
            holders = holders,
            fixed = fixed,
            unread = unread,
            changed = record.map { it.item }.toSet(),
            packagesOff = if (linked) Cleanup.listed(context)?.count { it in offNow } else null,
            recognition = Recognition(
                on = plan.steps.filter { it.category == "acr" },
                off = plan.off.filter { it.category == "acr" },
                builtin = plan.builtin.filter { it.category == "acr" },
                servers = if (works || networkFilters) matchers(context, dns) else null,
            ),
            // Only from apps the TV came with: what the owner installed, the owner chose. A screen
            // reader or a button helper may be what makes the TV usable, so that right stays a choice too.
            takeable = holders.filter { it.right !in unread && forMainButton(it, streaming, voice) },
        )
    }

    /** Parts that have to do with speaking stay a choice of their own: the remote's voice button may need any of them. */
    internal fun forMainButton(h: Holder, streaming: Set<String>, voice: Set<String>) =
        h.preinstalled && !h.taken && h.right != Right.Accessibility && h.note == null && h.pkg !in streaming && h.pkg !in voice

    /**
     * The nearest page to the TV's own switch for content recognition: the
     * recognizer's own screen where it has one, else Android's privacy page,
     * else the TV's settings. No app can read that switch.
     */
    fun recognitionPage(context: Context): Intent? {
        val pm = context.packageManager
        val own = "tv.samba.ssm.ui"
        return listOfNotNull(
            pm.getLeanbackLaunchIntentForPackage(own) ?: pm.getLaunchIntentForPackage(own),
            Intent("android.settings.PRIVACY_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS),
        ).firstOrNull { opens(context, it) }
    }

    /** Android TV answers for pages it does not have, only to say "You don't have an app that can do this". Those are not pages. */
    private fun opens(context: Context, page: Intent): Boolean {
        val by = page.resolveActivity(context.packageManager)?.packageName ?: return false
        return by != "com.android.tv.frameworkpackagestubs"
    }

    /** Google's own page for usage and diagnostics. No app can read that switch, only open its page. */
    fun diagnosticsPage(context: Context): Intent? =
        Intent("com.google.android.settings.USAGE_AND_DIAGNOSTICS_SETTING").takeIf { opens(context, it) }
}
