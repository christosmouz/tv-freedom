package org.tvfreedom.core.tv

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.core.BuildConfig
import org.tvfreedom.core.remote.RemoteService
import org.tvfreedom.core.remote.TvKeyboard

/** One package the catalog knows as unwanted, as it is on this TV. */
class Bloat(
    val pkg: String,
    val label: String,
    val category: String,
    val note: String,
    /** How many owners' published lists for real TVs turn it off. 0 where the catalog does not say. */
    val reports: Int = 0,
    val enabled: Boolean = true,
    /** Where a side effect is known to show, see [Area]. Empty when none is known. */
    val affects: List<String> = emptyList(),
    /** That side effect in one sentence. */
    val breaks: String = "",
)

/** What a clean-up would do. */
class CleanupPlan(
    /** What the clean-up picks by itself. No side effect is known for any of these, wherever the clean-up is started from. */
    val steps: List<Bloat>,
    /** Catalog packages that are already off. */
    val off: List<Bloat>,
    /** Packages that were off and are on again: an update of the TV does that. */
    val returned: List<Bloat>,
    /** Extras nobody asked for, and everything with a known side effect. Left on unless the owner picks them. */
    val optional: List<Bloat> = emptyList(),
    /** The maker's own firmware updaters, on or off. Only the lock-down page offers them. */
    val updaters: List<Bloat> = emptyList(),
    /** Parts that watch or report and also do a job the TV needs. Named, never turned off. */
    val builtin: List<Bloat> = emptyList(),
    /** Home screens that can go once Home is known to open tv-freedom. */
    val later: List<Bloat> = emptyList(),
) {
    /** Everything the owner may turn off now. Nothing else can be asked for, from the TV or from a phone. */
    val offered: List<Bloat> get() = steps + optional

    /** The same plan with only [pkgs] of what it offers. */
    fun only(pkgs: Set<String>) = CleanupPlan(offered.filter { it.pkg in pkgs }, off, returned)
}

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
 *  - What was turned off can be found and turned on again whatever happens in
 *    between. [CleanupEngine] does the work and sees to that.
 *
 * Turning off Google's own services is left to the computer tool: that needs
 * its app checks and a way back that does not depend on this app.
 */
object Cleanup {
    private const val TAG = "tvf-cleanup"
    private const val PREFS = "tvf_cleanup"

    @Volatile private var made: CleanupEngine? = null

    private fun engine(context: Context): CleanupEngine = made ?: synchronized(this) {
        made ?: CleanupEngine(ThisTv(context.applicationContext ?: context)) { pkg ->
            load(context)
            isCritical(pkg)
        }.also { made = it }
    }

    val trial: Trial? get() = made?.trial

    /** Counts trials that ran out and were seen to be undone. */
    val ranOut: Int get() = made?.ranOut ?: 0

    /** Set while apps that should be on again are not, and why. */
    val hold: Hold get() = made?.hold ?: Hold.None

    /** False when an uninstall might leave the TV without its own home screen. Null when that one is on. */
    val guarded: Boolean? get() = made?.guarded

    /** What the last change came to, for whoever wants more than a sentence. */
    var last by mutableStateOf<Outcome?>(null)
        private set

    /** Whole minutes left, rounded up: a new trial shows 10, and 0 means the time is up. */
    fun minutes(left: Long): Long = ((left + 59_999) / 60_000).coerceIn(0, CleanupEngine.TRIAL_MS / 60_000)

    /** How many packages came back since they were last seen off. Read by Settings. */
    var returnedCount by mutableStateOf(0)
        private set

    private class Entry(val pkg: String, val category: String, val level: String, val requires: String, val note: String, val reports: Int, val notOn: List<String>, val affects: List<String>, val breaks: String)

    @Volatile private var entries: List<Entry>? = null
    @Volatile private var keeps: Set<String> = emptySet()
    private var protectedApps: List<String> = emptyList()
    private var youtube: List<String> = emptyList()

    private fun load(context: Context): List<Entry> = entries ?: run {
        val list = JSONArray(context.assets.open("catalog/packages.json").bufferedReader().use { it.readText() })
        val apps = JSONObject(context.assets.open("catalog/apps.json").bufferedReader().use { it.readText() })
        protectedApps = apps.optJSONArray("protected")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("package") } }.orEmpty()
        youtube = apps.optJSONObject("replacements")?.optJSONArray("youtube")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            Entry(it.getString("package"), it.optString("category"), it.optString("level"), it.optString("requires"), it.optString("note"), it.optInt("reports"),
                strings(it.optJSONArray("not_on")), strings(it.optJSONArray("affects")), it.optString("breaks"))
        }.also { all ->
            keeps = needed(all.map { it.pkg to it.category })
            entries = all
        }
    }

    private fun strings(a: JSONArray?) = a?.let { (0 until a.length()).map(a::getString) }.orEmpty()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun usable(pm: PackageManager, pkg: String): Boolean =
        runCatching { pm.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)

    private fun installed(pm: PackageManager, pkg: String): Boolean? =
        runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled }.getOrNull()

    /** Works out what a clean-up would do. Reads the TV, changes nothing. */
    fun plan(context: Context): CleanupPlan {
        val pm = context.packageManager
        val ime = TvKeyboard.owners(context).substringBefore('/')
        val assistant = Settings.Secure.getString(context.contentResolver, "assistant")?.substringBefore('/').orEmpty()
        val kept = load(context).let { protectedApps.filter { usable(pm, it) }.toSet() }
        val seenOff = prefs(context).getStringSet("seen_off", emptySet()).orEmpty()

        val resting = CleanupEngine.names(prefs(context).getString(CleanupEngine.REST, null))

        val steps = ArrayList<Bloat>()
        val off = ArrayList<Bloat>()
        val optional = ArrayList<Bloat>()
        val replaced = ArrayList<Bloat>()
        val updaters = ArrayList<Bloat>()
        val builtin = ArrayList<Bloat>()
        for (e in load(context)) {
            if (e.level != "standard" && e.level != "optional" && e.level != "updates" && e.level != "builtin") continue
            val enabled = installed(pm, e.pkg) ?: continue
            // On only for a restart of the TV, see [CleanupEngine.goingDown]. In a moment it is off again.
            if (enabled && e.pkg in resting) continue
            if (enabled && !fits(e.notOn, Build.MANUFACTURER)) continue
            val named = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(e.pkg, PackageManager.MATCH_DISABLED_COMPONENTS)).toString() }.getOrDefault(e.pkg)
            // A package with no name of its own shows under what the catalog calls it, never under its id.
            val (label, note) = if (named == e.pkg) titled(e.note) else named to e.note
            val item = Bloat(
                e.pkg,
                label,
                e.category,
                note,
                e.reports,
                enabled,
                e.affects,
                e.breaks,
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
            if (e.pkg == context.packageName || isCritical(e.pkg) || homeIsWired(e.pkg) || e.pkg == ime || e.pkg in kept) continue
            // An optional package is only offered where nothing has to stand in for it.
            if (e.level == "optional") {
                if (e.requires.isEmpty()) optional += item
                continue
            }
            if (picked(e.requires, e.affects)) steps += item else replaced += item
        }
        // A stand-in must exist before the thing it replaces goes.
        val going = replaced.map { it.pkg }.toSet()
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }.filter { it !in FALLBACK_HOMES }
        val homeLeft = homes.any { it !in going }
        val byPkg = load(context).associateBy { it.pkg }
        val dream = screensaver(context)
        val standing = replaced.filter { item ->
            standsIn(
                byPkg[item.pkg]?.requires,
                home = homeLeft,
                assistant = assistant.isNotEmpty() && assistant != item.pkg && usable(pm, assistant),
                youtube = youtube.any { usable(pm, it) },
                screensaver = dream != null && dream != item.pkg && usable(pm, dream),
            )
        }
        val ready = ThisTv(context).homeWorks && engine(context).proven
        val (later, allowed) = standing.partition { it.pkg in CleanupEngine.HOMES && !ready }
        // Remember what has been seen off, so its return can be noticed later.
        val nowOff = off.map { it.pkg }.toSet()
        val nowSeen = seen(seenOff, nowOff, CleanupEngine.names(prefs(context).getString("trial_pkgs", null)))
        if (nowSeen != seenOff) prefs(context).edit().putStringSet("seen_off", nowSeen).apply()
        optional += allowed
        // Only what tv-freedom turned off counts: the TV's list is the proof of that.
        val ours = CleanupEngine.names(prefs(context).getString(CleanupEngine.SEEN, null)).toSet()
        val returned = (steps + optional).filter { it.pkg in seenOff && it.pkg in ours }
        returnedCount = returned.size
        return CleanupPlan(steps, off, returned, optional, updaters, builtin, later)
    }

    /** The clean-up picks an app by itself only when nothing is known to stop with it and it needs no stand-in. */
    internal fun picked(requires: String?, affects: List<String>) = requires.isNullOrEmpty() && affects.isEmpty()

    /** For a package without a name: the start of its note as the name, and the rest as the note. */
    internal fun titled(note: String): Pair<String, String> {
        val cut = note.indexOfFirst { it == ':' }.takeIf { it > 0 } ?: note.indexOf(". ").takeIf { it > 0 } ?: return note.ifEmpty { "Part of this TV" } to ""
        return note.take(cut).trim() to note.drop(cut + 1).trim().replaceFirstChar { it.uppercase() }
    }

    /** What counts as seen off. An app on trial does not: when it comes back, the trial ended, and nothing turned it on behind the owner's back. */
    internal fun seen(before: Set<String>, off: Set<String>, onTrial: List<String>) = before + (off - onTrial.toSet())

    /** The owner wants the returned packages left on: stop pointing at them. */
    fun acceptReturned(context: Context, plan: CleanupPlan) {
        val sp = prefs(context)
        sp.edit().putStringSet("seen_off", sp.getStringSet("seen_off", emptySet()).orEmpty() - plan.returned.map { it.pkg }.toSet()).apply()
        returnedCount = 0
    }

    /** What has to happen before the home screens in [CleanupPlan.later] can go: what to say beside them, and why. */
    fun homeFirst(context: Context): Pair<String, String> = homeFirst(ThisTv(context).homeWorks, engine(context).forgets)

    internal fun homeFirst(works: Boolean, forgets: Boolean) = when {
        !works -> "Stays on" to "Press Home on the remote. When tv-freedom opens, come back here"
        forgets -> "Stays on" to "This TV asks again after every restart whether tv-freedom is allowed. Tick Always allow when it does"
        else -> "After the next restart" to "This TV first has to show that Google\u2019s home screen can always be brought back"
    }

    /** The same in one sentence, for pages that only list what can go now. Null when nothing waits. */
    fun homeLater(context: Context, plan: CleanupPlan?): String? =
        if (plan?.later.isNullOrEmpty()) null else homeLater(ThisTv(context).homeWorks, engine(context).forgets)

    internal fun homeLater(works: Boolean, forgets: Boolean) = when {
        !works -> "Google\u2019s home screen can go once Home has opened tv-freedom"
        forgets -> "Google\u2019s home screen stays on, because this TV asks for permission again after every restart"
        else -> "Google\u2019s home screen can go after the next restart of this TV"
    }

    /** True while the TV's own home screen is off, so that the way back to it has to stay open. */
    fun homeAway(context: Context) = engine(context).homeAway

    /** How the TV answered [TvShell], see [CleanupEngine.answered]. */
    internal fun answered(context: Context, asked: Boolean, up: Boolean) = engine(context).answered(asked, up)

    /** The TV restarts or switches off. Android waits for [done], ten seconds at most. */
    fun goingDown(context: Context, done: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(9_000) { engine(context).goingDown() }
            } catch (e: Exception) {
                Log.w(TAG, "going down: ${e.message}")
            } finally {
                done()
            }
        }
    }

    /** Only for a TV where no guard can run now, see [needsCare]. Everywhere else an uninstall turns the apps on again by itself. */
    internal const val BEFORE_UNINSTALL = "Before you uninstall tv-freedom, press \u201CTurn all of them on\u201D. Right now the apps would not come back by themselves."

    /** Whether what stands in for a package is there. A condition this version does not know is one it cannot check. */
    internal fun standsIn(requires: String?, home: Boolean, assistant: Boolean, youtube: Boolean, screensaver: Boolean) = when (requires) {
        null, "" -> true
        "home" -> home
        "assistant" -> assistant
        "youtube" -> youtube
        "screensaver" -> screensaver
        else -> false
    }

    /** A TV that does not say its make is treated as one of those it must stay on. */
    internal fun fits(notOn: List<String>, maker: String?) = notOn.isEmpty() || !maker.isNullOrBlank() && maker != Build.UNKNOWN && notOn.none { it.equals(maker, ignoreCase = true) }

    /** The app behind the screensaver that is set and switched on, if its screensaver is really there. */
    private fun screensaver(context: Context): String? = runCatching {
        val cr = context.contentResolver
        if (Settings.Secure.getString(cr, "screensaver_enabled") == "0") return null
        val set = ComponentName.unflattenFromString(Settings.Secure.getString(cr, "screensaver_components").orEmpty().substringBefore(','))
        set?.takeIf { context.packageManager.getServiceInfo(it, 0).enabled }?.packageName
    }.getOrNull()

    /** Cheap check for Home: did anything come back? Also picks up a trial after a restart of the app. */
    fun look(context: Context): CleanupPlan? {
        val plan = runCatching { plan(context) }.getOrNull()
        engine(context).load()
        return plan
    }

    // Work goes on when the page that asked for it is gone, so Back never stops it half way.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal suspend fun <T> outlive(scope: CoroutineScope = this.scope, block: suspend () -> T): T = scope.async { block() }.await()

    private suspend fun change(context: Context, block: suspend CleanupEngine.() -> Outcome): Outcome = outlive {
        last = null
        val out = engine(context).block()
        Log.i(TAG, "off ${out.turnedOff}, refused ${out.refused}, back ${out.back}, still off ${out.stillOff}, unknown ${out.unknown}, ${out.why}")
        // Put back on purpose: their return is not news.
        val sp = prefs(context)
        sp.edit().putStringSet("seen_off", sp.getStringSet("seen_off", emptySet()).orEmpty() - out.back.toSet()).apply()
        withContext(Dispatchers.Default) { plan(context) }
        diary(context).note(out, trial)
        last = out
        tend(context)
        out
    }

    /** Since when each app is off, and how the last trial ended. */
    internal fun diary(context: Context) = Diary(ThisTv(context.applicationContext ?: context))

    /** Where [pkg] stands, from Android itself. */
    internal fun power(context: Context, pkg: String) = ThisTv(context).power(pkg)

    /** The big streaming apps on this TV, by name. */
    fun streamingNames(context: Context): List<String> {
        val pm = context.packageManager
        return load(context).let { protectedApps }.filter { usable(pm, it) }.mapNotNull { runCatching { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() }.getOrNull() }
    }

    /** Turns the plan's packages off, on trial. */
    suspend fun turnOff(context: Context, plan: CleanupPlan): Outcome = change(context) { turnOff(plan.steps.map { it.pkg }) }

    /** Keeps what is on trial. */
    suspend fun keepOff(context: Context): Outcome = change(context) { keep() }

    /** Switches packages back on. With no list, everything tv-freedom ever turned off on this TV. */
    suspend fun putBack(context: Context, packages: List<String>? = null): Outcome = change(context) { putBack(packages) }

    /** [turnOff] in one sentence. Null when all of it went off. */
    suspend fun apply(context: Context, plan: CleanupPlan): String? = turnOff(context, plan).let { it.problem ?: it.refusal }

    /** [keepOff] in one sentence. Null when it worked. */
    suspend fun keep(context: Context): String? = keepOff(context).problem

    /** [putBack] in one sentence. Null when everything asked for is on again. */
    suspend fun undo(context: Context, packages: List<String>? = null): String? = putBack(context, packages).problem

    /** The packages tv-freedom has turned off on this TV, from the list kept on the TV. Null when it could not be read. */
    suspend fun listed(context: Context): List<String>? = engine(context).listed()

    /** Whether anything is off because of tv-freedom. A TV can come with packages that are off, and those do not count. */
    suspend fun anyOff(context: Context): Boolean = engine(context).offByUs().isNotEmpty()

    /** Does now what is left to do: ends a trial that ran out, finishes an undo that was cut short. */
    suspend fun settle(context: Context) {
        outlive { engine(context).tend() }
    }

    private val poke = Channel<Unit>(Channel.CONFLATED)
    private var tending: Job? = null

    /**
     * Sees to it that everything unfinished gets finished, for as long as the app runs. Called from everything that
     * can start the app: the start of the TV, an update, Home, the Home button service, the phone remote.
     */
    fun tend(context: Context) {
        val app = context.applicationContext ?: context
        engine(app)
        poke.trySend(Unit)
        if (tending?.isActive == true) return
        diary(app).woke()
        tending = scope.launch {
            // Home gets to show itself first, unless the way back to the TV's own home screen has to be made safe.
            if (!engine(app).homeAway) delay(1_500)
            while (true) {
                poke.tryReceive()
                val wait = runCatching { engine(app).tend() }.getOrElse {
                    Log.w(TAG, "could not finish: ${it.message}")
                    60_000L
                }
                if (trial != null) wakeAt(app, wait ?: CleanupEngine.TRIAL_MS)
                if (wait == null) poke.receive() else withTimeoutOrNull(wait) { poke.receive() }
            }
        }
    }

    /** The link is new: whatever could not be done without it can be done now. */
    fun linked(context: Context) {
        engine(context).relinked()
        tend(context)
    }

    /** Android starts the app again for this, should it have ended by then. It does not wake a TV that sleeps. */
    private fun wakeAt(context: Context, wait: Long) {
        runCatching {
            val intent = Intent(context, RemoteService.Boot::class.java).setAction(ACTION_TEND)
            val pending = PendingIntent.getBroadcast(context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + wait + 5_000, pending)
        }.onFailure { Log.w(TAG, "no alarm: ${it.message}") }
    }

    const val ACTION_TEND = "org.tvfreedom.core.TEND"

    // Our own Home, and Google's.

    /** Home was pressed, or Android asked for a home screen, and this app's showed. */
    fun homeShown(context: Context) = ThisTv(context).homeShown()

    /**
     * For an app that keeps stopping at its start. The guard is told first, which takes no time and no link. The link is
     * used as well where Android does not ask, or when there is no guard that answers. That blocks for a few seconds.
     */
    fun rescueHome(context: Context) {
        val app = context.applicationContext ?: context
        val engine = engine(app)
        if (!engine.homeAway) return openTheirs(app)
        // From now on the Home button is not caught, or it would only open what keeps stopping. The guard can be quick.
        standBack(app)
        val told = engine.distress()
        Log.w(TAG, "tv-freedom kept stopping. ${if (told) "The guard was called" else "No guard to call"}")
        if (told && !TvShell.quiet(app)) return
        val work = Thread {
            val back = runCatching { runBlocking(Dispatchers.IO) { engine.homesBack() } }.getOrDefault(false)
            Log.w(TAG, "tv-freedom kept stopping. Google's home screen is ${if (back) "on again" else "still off"}")
        }
        work.start()
        work.join(RESCUE_MS)
    }

    /**
     * The TV's own home screen is on, and still this app is what Android keeps starting on the screen. Android does not
     * look for another home screen until one is opened, see [CleanupEngine.toFront]. This needs no link.
     */
    private fun openTheirs(context: Context) {
        val now = ActivityManager.RunningAppProcessInfo()
        runCatching { ActivityManager.getMyMemoryState(now) }
        // Started for something in the background: whatever the owner is watching stays.
        if (now.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        standBack(context)
        val tv = ThisTv(context)
        val home = CleanupEngine.HOMES.firstOrNull { tv.power(it) == Power.On } ?: return
        Log.w(TAG, "tv-freedom kept stopping. The TV's own home screen is opened")
        runCatching {
            context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(home).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "could not open the TV's home screen: ${it.message}") }
    }

    private fun standBack(context: Context) = prefs(context).edit().putInt(STAND_BACK, BuildConfig.VERSION_CODE).commit()

    private const val RESCUE_MS = 8_000L
    private const val STAND_BACK = "stand_back"

    /** True while this app leaves the Home button alone, because it kept stopping. A new version tries again. */
    fun standsBack(context: Context) = prefs(context).getInt(STAND_BACK, 0) == BuildConfig.VERSION_CODE

    /** Home has been on screen for a while without trouble. */
    fun homeHolds(context: Context) {
        if (prefs(context).contains(STAND_BACK)) prefs(context).edit().remove(STAND_BACK).apply()
    }

    /** What the owner should know about Google's home screen having come back by itself, or null. */
    fun homeNote(context: Context): String? = when (prefs(context).getString(CleanupEngine.NOTE, null)) {
        CleanupEngine.NOTE_CRASH -> "tv-freedom stopped several times in a row, so it turned that on for you. Press to hide this"
        CleanupEngine.NOTE_LINK -> "This TV asked again whether tv-freedom is allowed, so it could not promise to bring it back later. Press to hide this"
        CleanupEngine.NOTE_HOME -> "Without it, the Home button would not have opened tv-freedom. Press to hide this"
        CleanupEngine.NOTE_GUARD -> "This TV could not promise to bring it back after an uninstall. Press to hide this"
        else -> null
    }

    fun homeNoteSeen(context: Context) = prefs(context).edit().remove(CleanupEngine.NOTE).apply()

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
    private val FALLBACK_HOMES = CleanupEngine.STAND_INS + "android"

    /**
     * Google TV's setup wizard can answer Home when Google's own home screen is off. On Android 14 owners report that
     * it then crashes over and over, so from there on Google's home screen is left on.
     */
    internal fun homeIsWired(pkg: String, sdk: Int = Build.VERSION.SDK_INT) = pkg in CleanupEngine.HOMES && sdk >= 34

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
    fun needed(context: Context): Set<String> = load(context).let { keeps }
    internal fun needed(catalog: List<Pair<String, String>>) = catalog.filter { (_, category) -> category == "keep" }.map { it.first }.toSet()

    /** Packages that have to do with speaking to the TV. The remote's voice button may need any of them. */
    fun voice(context: Context): Set<String> = load(context).filter { it.category == "voice" }.map { it.pkg }.toSet()

    /** Everything the catalog marks as needed counts too, once it has been read. */
    fun isCritical(pkg: String) = isCritical(pkg, keeps)
    internal fun isCritical(pkg: String, keeps: Set<String>) = pkg in CRITICAL || pkg in keeps || CRITICAL_PREFIXES.any { pkg.startsWith(it) }
}
