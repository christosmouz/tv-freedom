package org.tvfreedom.core.remote

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.photos.Immich
import org.tvfreedom.core.photos.KeptPhotos
import org.tvfreedom.core.home.Buttons
import org.tvfreedom.core.home.HomeActivity
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.settingsIntent
import org.tvfreedom.core.settings.Choices
import org.tvfreedom.core.settings.Open
import org.tvfreedom.core.settings.VPN_APPS
import org.tvfreedom.core.setup.PhoneSetup
import org.tvfreedom.core.setup.SetupStatus
import org.tvfreedom.core.setup.TvControl
import org.tvfreedom.core.setup.controlSummary
import org.tvfreedom.core.setup.readSetupStatus
import org.tvfreedom.core.shield.Candidate
import org.tvfreedom.core.shield.CutOff
import org.tvfreedom.core.speed.Phase
import org.tvfreedom.core.speed.SpeedTest
import org.tvfreedom.core.store.InstallState
import org.tvfreedom.core.store.Installer
import org.tvfreedom.core.store.Updates
import org.tvfreedom.core.store.updatesSummary
import org.tvfreedom.core.tv.AppUse
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupWork
import org.tvfreedom.core.tv.Desk
import org.tvfreedom.core.tv.LockWork
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.TvCare
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.tv.buildReport
import org.tvfreedom.core.tv.cleanupSummary
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.voice.Assistant
import org.tvfreedom.core.weather.Place
import org.tvfreedom.core.weather.Weather

/**
 * The TV's settings for a paired phone, one address per page. Reading waits
 * for news, so a phone and the TV show the same. Writing names one thing from
 * a fixed list, and what it does is what the TV's own page does: every rule
 * lives where both ask, in [Choices], [Desk], [LockWork], [CutOff] and [TvCare].
 */
internal object PhonePages {
    const val SETTINGS = "/api/settings"
    const val APPS = "/api/apps"
    const val CUT_OFF = "/api/cutoff"
    const val CLEANUP = "/api/cleanup"
    const val LOCK = "/api/lock"
    const val TV = "/api/tv"

    /** For a paired phone's key only, see [RemoteServer.phoneOnly]. */
    val PATHS = setOf(SETTINGS, APPS, CUT_OFF, CLEANUP, LOCK, TV)

    private const val TAG = "tvf-phone"
    private const val HOLD_MS = 20_000L
    private const val PHONES_AWAY = "This can only be done on the TV"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** What the server knows of the TV's apps. */
    interface Shelf {
        val all: List<TvApp>
        fun removable(pkg: String): Boolean
    }

    fun answer(context: Context, r: WebRequest, shelf: Shelf): WebReply {
        fun asked(name: String) = r.query.split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=').orEmpty()
        if (r.method == "GET") return json(200, if (r.path == TV && "report" in r.query) report(context) else read(context, r.path, asked("rev"), shelf))
        if (r.method != "POST") return fail(404, "Nothing here")
        val o = runCatching { JSONObject(r.body.ifEmpty { "{}" }) }.getOrNull() ?: return fail(400, PhoneCleanup.UNKNOWN)
        // These two answer with something of their own, and change nothing.
        if (r.path == SETTINGS && o.optString("do") == "search") return json(200, search(o.optString("text")))
        if (r.path == CLEANUP && o.optString("do") == "review") {
            return json(200, PhoneCleanup.review(CleanupWork.desk(context), o.strings("ids").orEmpty(), Cleanup.streamingNames(context)) ?: return fail(409, Desk.CHANGED))
        }
        val why = runBlocking {
            withContext(Dispatchers.Main) {
                when (r.path) {
                    SETTINGS -> settings(context, Choices.of(context), o)
                    APPS -> apps(context, o, shelf)
                    CUT_OFF -> cutOff(context, o, shelf)
                    CLEANUP -> PhoneCleanup.act(CleanupWork.desk(context), o)
                    LOCK -> if (o.optString("do") == "open") openRow(context, o.optString("key")) else LockWork.press(context, o.optString("key"), o.optBoolean("sure"), phone = true)
                    else -> tv(context, o, shelf)
                }
            }
        }
        if (why != null) return fail(409, why)
        return json(200, read(context, r.path, "", shelf))
    }

    /** The page as it is. With [seen], the mark of what the phone shows already, this waits until there is something new. */
    private fun read(context: Context, path: String, seen: String, shelf: Shelf): JSONObject {
        val end = SystemClock.elapsedRealtime() + HOLD_MS
        while (true) {
            val o = describe(context, path, shelf)
            val rev = Integer.toHexString(o.toString().hashCode())
            if (rev != seen || SystemClock.elapsedRealtime() > end) {
                // Runs on by itself, so it is no news.
                Cleanup.trial?.let { o.put("left", it.left) }
                return o.put("rev", rev)
            }
            Thread.sleep(200)
        }
    }

    private fun describe(context: Context, path: String, shelf: Shelf): JSONObject = when (path) {
        SETTINGS -> settings(context, Choices.of(context), shelf)
        APPS -> apps(context, shelf)
        CUT_OFF -> cutOff(context, shelf)
        CLEANUP -> {
            val desk = CleanupWork.desk(context)
            if (desk.plan == null) look { desk.look() }
            PhoneCleanup.state(desk, Cleanup.trial, Prefs.of(context).clock24, System.currentTimeMillis(), Cleanup.homeLater(context, desk.plan), TvShell.state == TvShell.State.Asking)
        }
        LOCK -> {
            if (LockWork.state == null) look { LockWork.look(context) }
            PhoneCleanup.lock(LockWork.page(context), LockWork.busy, LockWork.note, LockWork.state?.let(LockWork::review))
        }
        else -> tv(context, shelf)
    }

    @Volatile private var looking = false

    /** The first look at the TV, when no page on it has looked yet. */
    private fun look(block: suspend () -> Unit) {
        if (looking) return
        looking = true
        scope.launch { try { block() } finally { looking = false } }
    }

    private class Facts(val at: Long, val status: SetupStatus, val vpn: Boolean, val vpnApp: TvApp?)
    @Volatile private var facts: Facts? = null

    /** What takes Android a moment to say, asked at most every two seconds. */
    private fun facts(context: Context, shelf: Shelf): Facts {
        val now = SystemClock.elapsedRealtime()
        facts?.takeIf { now - it.at < 2_000 }?.let { return it }
        val app = VPN_APPS.firstNotNullOfOrNull { pkg -> shelf.all.firstOrNull { it.packageName == pkg } }
        return Facts(now, readSetupStatus(context), CutOff.otherVpn(context), app).also { facts = it }
    }

    // Settings

    private fun settings(context: Context, choices: Choices, shelf: Shelf): JSONObject {
        val prefs = Prefs.of(context)
        val desk = CleanupWork.desk(context)
        if (desk.plan == null) look { desk.look() }
        val f = facts(context, shelf)
        val o = plain(choices)
        o.put("looks", array(Looks.all.map { l -> JSONObject().put("id", l.id).put("name", l.name).put("colors", array(listOf(l.base, l.topLeft, l.topRight, l.bottomLeft, l.bottomRight).map(PhoneSetup::hex))) }))
        o.put("photos", Immich.ready(context) || KeptPhotos.all(context).isNotEmpty())
        o.put("updates", JSONObject().put("says", updatesSummary()).put("checking", Updates.checking).put("list", array(Updates.available.values.sortedBy { it.app.name.lowercase() }.map { u ->
            JSONObject().put("id", u.app.pkg).put("name", u.app.name).put("from", u.installed).put("to", u.latest).put("state", state(u.app.pkg))
        })))
        val off = desk.off.size
        o.put("watch", JSONObject()
            .put("cleanup", cleanupSummary(desk)).put("off", if (desk.plan == null) "" else if (off == 0) "None" else "$off off")
            .put("trial", Cleanup.trial != null).put("cutoff", prefs.cutOff.size)
            .put("ads", JSONObject().put("can", Trackers.allowed(context)).put("busy", Trackers.busy).put("problem", Trackers.problem.orEmpty()).put("now", Trackers.shownName(context))
                .put("network", Trackers.byNetwork && Trackers.current(context).host.isEmpty()).put("options", array(Trackers.names(context)))))
        o.put("tv", JSONObject().put("since", TvCare.sinceStart()).put("cleared", if (TvCare.clearing) "Clearing" else TvCare.cleared).put("clearing", TvCare.clearing)
            .put("control", controlSummary(f.status)).put("ready", TvShell.state == TvShell.State.Ready).put("down", SpeedTest.down?.let { "%.0f Mbps".format(it) }.orEmpty()))
        // That it is there and what it is called. Never where, and no key.
        o.put("phones", JSONObject().put("paired", RemoteServer.paired).put("assistant", Assistant.ready)
            .put("vpn", JSONObject().put("name", f.vpnApp?.label ?: "WireGuard").put("id", f.vpnApp?.packageName.orEmpty()).put("on", f.vpn)))
        return o
    }

    /** Every plain choice, the name and the town. */
    fun plain(choices: Choices): JSONObject = JSONObject()
        .put("choices", array(choices.all.map { c ->
            JSONObject().put("id", c.id).put("title", c.title).put("detail", c.detail).put("now", c.now).put("label", c.label)
                .put("options", array(c.options.map { JSONObject().put("id", it.id).put("label", it.label) }))
        }))
        .put("name", choices.name)
        .put("town", choices.town?.let { JSONObject().put("name", it.name).put("region", it.region) } ?: JSONObject.NULL)

    /** The towns the TV found last. A phone picks one of them by its number, so it cannot send the TV anywhere else. */
    @Volatile private var towns: List<Place> = emptyList()

    private fun search(text: String): JSONObject {
        val query = text.trim().take(60)
        val found = if (query.length < 2) emptyList() else runCatching { runBlocking { Weather.search(query) } }.getOrElse {
            Log.w(TAG, "town search failed: ${it.message}")
            return JSONObject().put("towns", array(emptyList<Any>())).put("problem", "The TV could not look that up. Is it online?")
        }
        return offer(found)
    }

    fun offer(found: List<Place>): JSONObject {
        towns = found
        return JSONObject().put("towns", array(found.mapIndexed { i, p -> JSONObject().put("n", i).put("name", p.name).put("region", p.region) })).put("problem", "")
    }

    private fun settings(context: Context, choices: Choices, o: JSONObject): String? = when (o.optString("do")) {
        "ads" -> when {
            !Trackers.allowed(context) -> LINK
            Trackers.busy -> Desk.BUSY
            else -> if (Trackers.choose(context, o.optString("value"))) null else PhoneCleanup.UNKNOWN
        }
        else -> set(choices, o)
    }

    /** One of the plain choices, by its name and one of its own values. */
    fun set(choices: Choices, o: JSONObject): String? = when (o.optString("do")) {
        "set" -> if (choices.of(o.optString("id"))?.set(o.optString("value")) == true) null else PhoneCleanup.UNKNOWN
        "name" -> { choices.rename(o.optString("value")); null }
        "town" -> towns.getOrNull(o.optInt("n", -1)).let { if (it == null) Desk.CHANGED else { choices.moveTo(it); null } }
        "noTown" -> { choices.moveTo(null); null }
        else -> PhoneCleanup.UNKNOWN
    }

    // Apps

    private var uses: Map<String, AppUse> = emptyMap()
    private var usesAt = 0L
    private var usesOf: List<String> = emptyList()

    @Synchronized
    private fun uses(context: Context, pkgs: List<String>): Map<String, AppUse> {
        val now = SystemClock.elapsedRealtime()
        if (usesAt == 0L || now - usesAt > 30_000 || pkgs != usesOf) {
            uses = runCatching { runBlocking { TvCare.use(context, pkgs) } }.getOrDefault(emptyMap())
            usesAt = now
            usesOf = pkgs
        }
        return uses
    }

    private fun apps(context: Context, shelf: Shelf): JSONObject {
        val prefs = Prefs.of(context)
        val all = shelf.all
        val by = all.associateBy { it.packageName }
        val hidden = prefs.hidden
        val favorites = prefs.favorites.filter { it in by && it !in hidden }
        val rest = org.tvfreedom.core.home.HomeOrder.rest(all.map { it.packageName }.filter { it !in hidden }, favorites, prefs.order)
        val use = uses(context, all.map { it.packageName })
        fun write(pkg: String) = by.getValue(pkg).let { JSONObject().put("id", pkg).put("name", it.label).put("about", TvCare.about(use[pkg])).put("mine", shelf.removable(pkg)) }
        return JSONObject().put("favorites", array(favorites.map(::write))).put("rest", array(rest.map(::write)))
            .put("hidden", array(all.map { it.packageName }.filter { it in hidden }.map(::write)))
    }

    private fun apps(context: Context, o: JSONObject, shelf: Shelf): String? {
        val prefs = Prefs.of(context)
        val id = o.optString("id")
        fun known() = shelf.all.any { it.packageName == id }
        when (o.optString("do")) {
            "favorite" -> if (!known() || id in prefs.hidden) return Desk.CHANGED else if ((id in prefs.favorites) != o.optBoolean("on")) prefs.toggleFavorite(id)
            "hide" -> if (!known()) return Desk.CHANGED else if ((id in prefs.hidden) != o.optBoolean("on")) prefs.toggleHidden(id)
            "check" -> Updates.refresh(context, force = true)
            "update" -> update(context, Updates.available[id] ?: return Desk.CHANGED)
            "updateAll" -> Updates.available.values.toList().forEach { update(context, it) }
            else -> return PhoneCleanup.UNKNOWN
        }
        return null
    }

    private fun update(context: Context, u: org.tvfreedom.core.store.Update) {
        // This app cannot wait for its own replacement, and without the link Android asks on the TV.
        if (u.app.pkg == context.packageName || TvShell.state != TvShell.State.Ready) Installer.install(context, u.app) else Installer.installQuietly(context, u.app)
    }

    private fun state(pkg: String) = when (val s = Installer.states[pkg]) {
        is InstallState.Downloading -> s.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting"
        is InstallState.Checking -> "Checking it is genuine"
        is InstallState.Installing -> "Installing"
        is InstallState.Failed -> s.reason
        null -> ""
    }

    // Cut off apps

    @Volatile private var lists: Triple<Long, List<Candidate>, List<Candidate>>? = null

    private fun lists(context: Context, shelf: Shelf) = lists?.takeIf { SystemClock.elapsedRealtime() - it.first < 10_000 } ?: run {
        val (found, own) = CutOff.list(context, shelf.all.map { it.packageName to it.label })
        Triple(SystemClock.elapsedRealtime(), found, own).also { lists = it }
    }

    private fun cutOff(context: Context, shelf: Shelf): JSONObject {
        val (_, found, own) = lists(context, shelf)
        val chosen = Prefs.of(context).cutOff
        fun write(c: Candidate) = JSONObject().put("id", c.pkg).put("name", c.name).put("on", c.pkg in chosen).put("blocker", c.blocker.orEmpty())
            .put("about", listOfNotNull(c.reason, c.alsoCuts.takeIf { it.isNotEmpty() }?.let { "Also cuts off ${it.joinToString()}" }).joinToString(". "))
        return JSONObject().put("found", array(found.map(::write))).put("own", array(own.map(::write)))
            // Chosen is not yet cut off: that is only so while Android holds them back.
            .put("running", CutOff.running).put("chosen", chosen.size).put("vpn", CutOff.otherVpn(context))
    }

    private fun cutOff(context: Context, o: JSONObject, shelf: Shelf): String? {
        val (_, found, own) = lists(context, shelf)
        val c = (found + own).firstOrNull { it.pkg == o.optString("id") } ?: return Desk.CHANGED
        return CutOff.choose(context, c, o.optBoolean("on"), canAsk = false).takeIf { it != CutOff.Answer.Done }?.text
    }

    // This TV

    private var heard: Buttons.Pressed? = null
    private var hears: ((Buttons.Pressed) -> Unit)? = null

    private fun tv(context: Context, shelf: Shelf): JSONObject {
        Buttons.load(context)
        fun opens(what: String) = when (what) {
            Buttons.SETTINGS -> "TV settings"
            Buttons.TV -> "Left to the TV"
            else -> shelf.all.firstOrNull { it.packageName == what }?.label ?: "An app that is gone"
        }
        val f = facts(context, shelf)
        return JSONObject()
            .put("speed", JSONObject().put("running", SpeedTest.running).put("progress", (SpeedTest.progress * 100).toInt()).put("live", SpeedTest.live.toInt())
                .put("phase", when (SpeedTest.phase) { Phase.Ping -> "Response time"; Phase.Download -> "Download"; Phase.Upload -> "Upload"; else -> "" })
                .put("ping", SpeedTest.pingMs ?: JSONObject.NULL).put("down", SpeedTest.down?.toInt() ?: JSONObject.NULL).put("up", SpeedTest.up?.toInt() ?: JSONObject.NULL)
                .put("problem", (SpeedTest.phase as? Phase.Failed)?.reason.orEmpty()))
            .put("buttons", JSONObject().put("can", HomeKeyService.enabled(context)).put("waiting", hears != null && Buttons.waiting === hears)
                .put("heard", heard?.let { JSONObject().put("id", it.id).put("name", it.name).put("opens", Buttons.chosen[it.id]?.second.orEmpty()) } ?: JSONObject.NULL)
                .put("list", array(Buttons.chosen.entries.sortedBy { it.value.first }.map { (id, v) -> JSONObject().put("id", id).put("name", v.first).put("opens", v.second).put("label", opens(v.second)) })))
            .put("control", PhoneSetup.control(context).put("says", controlSummary(f.status))
                .put("list", array(listOf("Home button" to f.status.isHome, "Microphone button" to (f.status.isAssistant && f.status.micGranted), "Installing apps" to f.status.canInstall)
                    .map { JSONObject().put("title", it.first).put("on", it.second) })))
    }

    private fun tv(context: Context, o: JSONObject, shelf: Shelf): String? {
        when (o.optString("do")) {
            "restart" -> return TvCare.restart(context)
            "clear" -> return TvCare.clear(context)
            "speed" -> if (!SpeedTest.running) SpeedTest.start()
            "stopSpeed" -> SpeedTest.cancel()
            "hear" -> return hear(context)
            "deaf" -> deaf()
            "button" -> {
                val id = o.optString("id")
                val button = heard?.takeIf { it.id == id } ?: Buttons.chosen[id]?.let { Buttons.Pressed(id, it.first) } ?: return Desk.CHANGED
                val opens = o.optString("opens")
                if (opens.isNotEmpty() && opens != Buttons.SETTINGS && opens != Buttons.TV && shelf.all.none { it.packageName == opens }) return Desk.CHANGED
                Buttons.choose(context, button, opens.ifEmpty { null })
                heard = null
            }
            // Android's question comes up on the TV, and only the TV can answer it.
            "allow" -> TvControl.take(context)
            "askAgain" -> scope.launch {
                delay(400) // the phone gets its answer first
                TvControl.startOver(context)
            }
            "open" -> return open(context, o.optString("page"))
            else -> return PhoneCleanup.UNKNOWN
        }
        return null
    }

    /** The next button pressed on the TV's own remote comes here, for a minute. */
    private fun hear(context: Context): String? {
        if (!HomeKeyService.enabled(context)) return LINK
        if (Buttons.waiting != null && Buttons.waiting !== hears) return "The TV itself is waiting for a button now"
        heard = null
        val mine: (Buttons.Pressed) -> Unit = { heard = it; deaf() }
        hears = mine
        Buttons.waiting = mine
        scope.launch {
            delay(60_000)
            if (hears === mine) deaf()
        }
        return null
    }

    private fun deaf() {
        if (Buttons.waiting === hears) Buttons.waiting = null
        hears = null
    }

    /** Pages a phone may bring up on the TV, each only after a press that says so. */
    private fun open(context: Context, page: String): String? = when (page) {
        "android" -> show(context, settingsIntent())
        "setup" -> {
            // Setup itself then talks to the phone. Nothing that was chosen is lost.
            Prefs.of(context).updateOnboarded(false)
            show(context, Intent(context, HomeActivity::class.java))
        }
        else -> if (Open.entries.none { it.name == page }) PhoneCleanup.UNKNOWN else show(context, Intent(context, HomeActivity::class.java).putExtra(HomeActivity.AT_PAGE, page))
    }

    /** A page of the brand or of Google that a row of Lock down leads to. */
    private suspend fun openRow(context: Context, key: String): String? {
        val page = LockWork.pageOf(context, key) ?: return PHONES_AWAY
        return show(context, page)
    }

    private val NAME = Regex("""[\w.$]+(/[\w.$]+)?""")

    /** Over the link when there is one: Android lets an app that is not in front open nothing by itself. */
    private fun show(context: Context, page: Intent): String? {
        RemoteInput.key(224) // wakes a sleeping TV, does nothing to one that is on
        val to = page.component?.flattenToShortString()
        val what = to?.let { "-n '$it'" } ?: "-a '${page.action}'"
        val safe = NAME.matches(to ?: page.action.orEmpty())
        val extra = page.getStringExtra(HomeActivity.AT_PAGE)?.let { " --es ${HomeActivity.AT_PAGE} $it" }.orEmpty()
        if (RemoteInput.ready && safe) {
            scope.launch(Dispatchers.IO) { RemoteInput.shell(context, "am start $what$extra") }
            return null
        }
        return runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.fold({ null }, { "The TV did not open it" })
    }

    private const val LINK = "One step is left on the TV: open Control of this TV"

    private fun report(context: Context): JSONObject = runCatching { buildReport(context) }.getOrNull()?.let {
        JSONObject().put("text", it.text).put("figures", array(listOf(it.preinstalled to "came with the TV", it.off to "are off", it.known to "are in the catalog", it.unknown to "the catalog has not seen")
            .map { (n, what) -> JSONObject().put("n", n).put("what", what) }))
    } ?: JSONObject().put("text", "").put("figures", array(emptyList<Any>()))
}
