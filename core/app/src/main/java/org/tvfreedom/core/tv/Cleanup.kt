package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One package the catalog knows as unwanted, as it is on this TV. */
class Bloat(
    val pkg: String,
    val label: String,
    val category: String,
    val note: String,
    /** How many owners' published lists for real TVs turn it off. 0 where the catalog does not say. */
    val reports: Int = 0,
    val enabled: Boolean = true,
)

/** What a clean-up would do. */
class CleanupPlan(
    val steps: List<Bloat>,
    /** Catalog packages that are already off. */
    val off: List<Bloat>,
    /** Packages that were off and are on again: an update of the TV does that. */
    val returned: List<Bloat>,
    /** Harmless preinstalled apps nobody asked for. Left on unless the owner picks them. */
    val optional: List<Bloat> = emptyList(),
    /** The maker's own firmware updaters, on or off. Only the lock-down page offers them. */
    val updaters: List<Bloat> = emptyList(),
    /** Parts that watch or report and also do a job the TV needs. Named, never turned off. */
    val builtin: List<Bloat> = emptyList(),
)

/** A change that is on trial: the TV undoes it at [deadline] unless the owner keeps it. */
class Trial(val id: String, val pid: String, val deadline: Long, val packages: List<String>)

/**
 * Turns unwanted packages off from the TV itself, by the rules of the
 * computer tool (installer/internal/debloat), which stays the reference:
 *
 *  - Only packages the catalog lists are touched: the standard level by
 *    default, the optional level only where the owner picks a package, and a
 *    maker's updater only from the lock-down page.
 *  - Packages are switched off for this user, never deleted, and each one is
 *    written to the same list on the TV that the computer tool keeps.
 *  - The TV must stay usable: a home screen, the keyboard in use, the
 *    assistant behind the mic button and the big streaming apps are left alone.
 *  - Every run is a trial. A timer on the TV switches everything back on
 *    unless the owner says keep.
 *
 * Turning off Google's own services is left to the computer tool: that needs
 * its app checks and a way back that does not depend on this app.
 */
object Cleanup {
    private const val TAG = "tvf-cleanup"
    private const val PREFS = "tvf_cleanup"
    private const val TRIAL_FILE = "/data/local/tmp/tvf-trial"
    private const val LIST_FILE = "/data/local/tmp/tvf-disabled"
    const val TRIAL_MS = 10 * 60 * 1000L
    private val PACKAGE = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")

    var trial by mutableStateOf<Trial?>(null)
        private set

    /** How many packages came back since they were last seen off. Read by Settings. */
    var returnedCount by mutableStateOf(0)
        private set

    private class Entry(val pkg: String, val category: String, val level: String, val requires: String, val note: String, val reports: Int)

    private var entries: List<Entry>? = null
    private var protectedApps: List<String> = emptyList()
    private var youtube: List<String> = emptyList()

    private fun load(context: Context): List<Entry> = entries ?: run {
        val list = JSONArray(context.assets.open("catalog/packages.json").bufferedReader().use { it.readText() })
        val apps = JSONObject(context.assets.open("catalog/apps.json").bufferedReader().use { it.readText() })
        protectedApps = apps.optJSONArray("protected")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("package") } }.orEmpty()
        youtube = apps.optJSONObject("replacements")?.optJSONArray("youtube")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            Entry(it.getString("package"), it.optString("category"), it.optString("level"), it.optString("requires"), it.optString("note"), it.optInt("reports"))
        }.also { entries = it }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun usable(pm: PackageManager, pkg: String): Boolean =
        runCatching { pm.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)

    private fun installed(pm: PackageManager, pkg: String): Boolean? =
        runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled }.getOrNull()

    /** Works out what a clean-up would do. Reads the TV, changes nothing. */
    fun plan(context: Context): CleanupPlan {
        val pm = context.packageManager
        val ime = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/').orEmpty()
        val assistant = Settings.Secure.getString(context.contentResolver, "assistant")?.substringBefore('/').orEmpty()
        val kept = load(context).let { protectedApps.filter { usable(pm, it) }.toSet() }
        val seenOff = prefs(context).getStringSet("seen_off", emptySet()).orEmpty()

        val steps = ArrayList<Bloat>()
        val off = ArrayList<Bloat>()
        val optional = ArrayList<Bloat>()
        val updaters = ArrayList<Bloat>()
        val builtin = ArrayList<Bloat>()
        for (e in load(context)) {
            if (e.level != "standard" && e.level != "optional" && e.level != "updates" && e.level != "builtin") continue
            val enabled = installed(pm, e.pkg) ?: continue
            val named = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(e.pkg, PackageManager.MATCH_DISABLED_COMPONENTS)).toString() }.getOrDefault(e.pkg)
            // A package with no name of its own shows under what the catalog calls it, not its id.
            val nameless = named == e.pkg && ':' in e.note
            val item = Bloat(
                e.pkg,
                if (nameless) e.note.substringBefore(':').trim() else named,
                e.category,
                if (nameless) e.note.substringAfter(':').trim().replaceFirstChar { it.uppercase() } else e.note,
                e.reports,
                enabled,
            )
            if (e.level == "builtin") {
                if (enabled) builtin += item
                continue
            }
            if (e.level == "updates") {
                if (!isCritical(e.pkg)) updaters += item
                continue
            }
            if (!enabled) {
                off += item
                continue
            }
            if (e.pkg == context.packageName || isCritical(e.pkg) || e.pkg == ime || e.pkg in kept) continue
            // An optional package is only offered where nothing has to stand in for it.
            if (e.level == "optional") {
                if (e.requires.isEmpty()) optional += item
                continue
            }
            steps += item
        }
        // A stand-in must exist before the thing it replaces goes.
        val going = steps.map { it.pkg }.toSet()
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }.filter { it !in FALLBACK_HOMES }
        val homeLeft = homes.any { it !in going }
        val byPkg = load(context).associateBy { it.pkg }
        val allowed = steps.filter { item ->
            when (byPkg[item.pkg]?.requires) {
                "home" -> homeLeft
                "assistant" -> assistant.isNotEmpty() && assistant != item.pkg && usable(pm, assistant)
                "youtube" -> youtube.any { usable(pm, it) }
                else -> true
            }
        }
        // Remember what has been seen off, so its return can be noticed later.
        val nowOff = off.map { it.pkg }.toSet()
        if (!seenOff.containsAll(nowOff)) prefs(context).edit().putStringSet("seen_off", seenOff + nowOff).apply()
        val returned = allowed.filter { it.pkg in seenOff }
        returnedCount = returned.size
        return CleanupPlan(allowed, off, returned, optional, updaters, builtin)
    }

    /** The owner wants the returned packages left on: stop pointing at them. */
    fun acceptReturned(context: Context, plan: CleanupPlan) {
        val sp = prefs(context)
        sp.edit().putStringSet("seen_off", sp.getStringSet("seen_off", emptySet()).orEmpty() - plan.returned.map { it.pkg }.toSet()).apply()
        returnedCount = 0
    }

    /** Cheap check for Home: did anything come back? Also picks up a trial after a restart of the app. */
    fun look(context: Context): CleanupPlan? {
        val plan = runCatching { plan(context) }.getOrNull()
        val sp = prefs(context)
        val id = sp.getString("trial_id", null)
        val deadline = sp.getLong("trial_deadline", 0)
        trial = when {
            id == null -> null
            else -> {
                val t = Trial(id, sp.getString("trial_pid", "").orEmpty(), deadline, sp.getString("trial_pkgs", "").orEmpty().split(' ').filter { it.isNotBlank() })
                // Past the deadline the TV's own timer has put everything back, unless a restart ended
                // the timer. Then the trial stays open until [settle] has done its work.
                if (deadline < System.currentTimeMillis() && t.packages.none { installed(context.packageManager, it) == false }) {
                    clearTrial(context)
                    null
                } else t
            }
        }
        return plan
    }

    /** Ends a trial that ran out while its timer was gone, which a restart of the TV does. Needs the link. */
    suspend fun settle(context: Context) {
        val t = trial ?: return
        // A little grace: the timer itself may be at work right now.
        if (System.currentTimeMillis() < t.deadline + 5_000 || TvShell.state != TvShell.State.Ready) return
        undo(context, t.packages)
    }

    private fun clearTrial(context: Context) {
        prefs(context).edit().remove("trial_id").remove("trial_pid").remove("trial_deadline").remove("trial_pkgs").apply()
        trial = null
    }

    /**
     * Turns the plan's packages off, on trial. Returns null when it worked,
     * or what went wrong; in that case everything from this run is back on.
     */
    suspend fun apply(context: Context, plan: CleanupPlan): String? {
        val pkgs = plan.steps.map { it.pkg }
        if (pkgs.isEmpty()) return null
        if (trial != null) return "An earlier change is still on trial. Keep it or put it back first"
        if (pkgs.any { !PACKAGE.matches(it) || isCritical(it) }) return "Refusing: the list holds something the TV needs"

        // The safety timer first. If it cannot be started, nothing is changed.
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        val seconds = TRIAL_MS / 1000
        if (!TvShell.run("echo $id > $TRIAL_FILE").ok) return "Could not start the safety timer, so nothing was changed"
        val script = "sleep $seconds; [ \"\$(cat $TRIAL_FILE 2>/dev/null)\" = \"$id\" ] || exit 0; " +
            "for p in ${pkgs.joinToString(" ")}; do ${turnOn("\$p")}; done; rm -f $TRIAL_FILE"
        val pid = TvShell.run("nohup sh -c '$script' >/dev/null 2>&1 & echo \$!").text.trim()
        val alive = pid.toIntOrNull() != null &&
            TvShell.run("if grep -q $id /proc/$pid/cmdline 2>/dev/null; then echo alive; else echo dead; fi").text.trim() == "alive"
        if (!alive) {
            TvShell.run("rm -f $TRIAL_FILE")
            return "The safety timer did not stay running on the TV, so nothing was changed"
        }
        val t = Trial(id, pid, System.currentTimeMillis() + TRIAL_MS, pkgs)
        prefs(context).edit().putString("trial_id", id).putString("trial_pid", pid)
            .putLong("trial_deadline", t.deadline).putString("trial_pkgs", pkgs.joinToString(" ")).apply()
        trial = t

        val pm = context.packageManager
        var problem: String? = null
        for (p in pkgs) {
            // Written down on the TV first, then done.
            if (!TvShell.run("echo $p >> $LIST_FILE").ok) { problem = "Lost contact with the TV"; break }
            val out = TvShell.run("pm disable-user --user 0 $p")
            if (TvShell.state != TvShell.State.Ready) { problem = "Lost contact with the TV"; break }
            if (installed(pm, p) != false) Log.w(TAG, "the TV kept $p on: ${out.text.lineSequence().firstOrNull()}")
        }
        if (problem == null) problem = homeProblem(context)
        if (problem != null) {
            undo(context, pkgs)
            return "$problem. Everything was put back"
        }
        withContext(Dispatchers.Default) { plan(context) }
        return null
    }

    /** Back to the state a package came with. One that came switched off is switched on instead. */
    private fun turnOn(p: String) = "pm default-state $p; pm list packages -e | grep -qx package:$p || pm enable $p"

    private fun homeProblem(context: Context): String? {
        val home = context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        return when {
            home == null -> "The TV has no home screen left"
            FALLBACK_HOMES[home] == true -> "The TV fell back to its placeholder home screen"
            else -> null
        }
    }

    /** Ends the timer and the wait it is sitting in. */
    private suspend fun stopTimer(pid: String) {
        if (pid.toIntOrNull() == null) return
        TvShell.run("pkill -P $pid 2>/dev/null; kill $pid 2>/dev/null; true")
    }

    /** The packages tv-freedom has turned off on this TV, from the list kept on the TV. */
    suspend fun listed(): List<String> =
        TvShell.run("cat $LIST_FILE 2>/dev/null || true").text.lines().map { it.trim() }.filter { PACKAGE.matches(it) }.distinct()

    /** Keeps what is on trial. */
    suspend fun keep(context: Context) {
        val t = trial ?: return
        TvShell.run("rm -f $TRIAL_FILE")
        stopTimer(t.pid)
        clearTrial(context)
    }

    /** Switches packages back on. With no list, everything tv-freedom ever turned off on this TV. */
    suspend fun undo(context: Context, packages: List<String>? = null): String? {
        val listed = listed()
        val pkgs = (packages ?: (listed + trial?.packages.orEmpty())).distinct().filter { PACKAGE.matches(it) }
        val pm = context.packageManager
        val stuck = ArrayList<String>()
        for (p in pkgs) {
            if (installed(pm, p) == false) {
                TvShell.run(turnOn(p))
                if (installed(pm, p) == false) stuck += p
            }
        }
        // The list on the TV keeps only what is still off.
        val left = listed.filter { it !in pkgs || it in stuck }
        TvShell.run(if (left.isEmpty()) "rm -f $LIST_FILE" else "printf '%s\\n' ${left.joinToString(" ")} > $LIST_FILE")
        if (trial != null) {
            TvShell.run("rm -f $TRIAL_FILE")
            trial?.pid?.let { stopTimer(it) }
            clearTrial(context)
        }
        // Put back on purpose: their return is not news.
        val sp = prefs(context)
        sp.edit().putStringSet("seen_off", sp.getStringSet("seen_off", emptySet()).orEmpty() - pkgs.toSet()).apply()
        withContext(Dispatchers.Default) { plan(context) }
        return if (stuck.isEmpty()) null else "Could not turn back on: ${stuck.joinToString(", ")}"
    }

    /** The grants `tvf setup` makes from a computer, made from the TV. Returns how many of them held. */
    suspend fun grants(context: Context): Pair<Int, Int> {
        val app = context.packageName
        val steps = listOf(
            listOf("cmd role add-role-holder android.app.role.ASSISTANT $app", "pm grant $app android.permission.RECORD_AUDIO"),
            listOf("appops set $app REQUEST_INSTALL_PACKAGES allow"),
            listOf(
                "settings put secure screensaver_components $app/$app.dream.AmbientDream",
                "settings put secure screensaver_enabled 1",
                "settings put secure screensaver_activate_on_sleep 1",
            ),
            listOf("cmd notification allow_listener $app/$app.dream.MediaListener"),
            listOf("appops set $app ACTIVATE_VPN allow"),
            // Lets the app flip the TV's Private DNS switch for tracker blocking.
            listOf("pm grant $app android.permission.WRITE_SECURE_SETTINGS"),
        )
        var held = 0
        for (step in steps) if (step.all { TvShell.run(it).ok }) held++
        return held to steps.size
    }

    // Kept in step with installer/internal/debloat/state.go.
    private val FALLBACK_HOMES = mapOf("com.android.tv.settings" to true, "com.android.settings" to true, "android" to false)

    private val CRITICAL = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.tv.settings", "com.android.shell",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.permissioncontroller",
        "com.google.android.permissioncontroller", "com.android.webview", "com.google.android.webview",
        "com.android.bluetooth", "com.android.inputdevices", "com.android.keychain", "com.android.se",
        "com.google.android.ext.services", "com.android.ext.services", "com.google.android.modulemetadata",
        "com.google.android.tv.remote.service", "com.google.android.tungsten.setupwraith", "org.tvfreedom.core",
        "com.android.location.fused", "com.android.sdksandbox", "com.google.android.sdksandbox",
    )
    private val CRITICAL_PREFIXES = listOf(
        "com.android.providers.", "com.google.android.providers.", "com.android.networkstack",
        "com.google.android.networkstack", "com.android.internal.",
    )

    /** The big streaming apps. What they may do is left to the owner, one app at a time. */
    fun streaming(context: Context): Set<String> = load(context).let { protectedApps.toSet() }

    /** Packages the catalog says a TV needs. */
    fun needed(context: Context): Set<String> = load(context).filter { it.category == "keep" }.map { it.pkg }.toSet()

    fun isCritical(pkg: String) = pkg in CRITICAL || CRITICAL_PREFIXES.any { pkg.startsWith(it) }
}
