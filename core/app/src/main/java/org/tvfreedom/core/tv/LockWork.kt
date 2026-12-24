package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Where a press on a row leads. */
enum class Leads { Nowhere, Act, Cleanup, CutOff, /** To a page that only the TV can show. */ OnTv }

class LockRow(
    val key: String,
    val title: String,
    val detail: String = "",
    val status: String = "",
    val found: Found = Found.None,
    val leads: Leads = Leads.Nowhere,
    /** What the owner reads before a second press, for something they may regret. */
    val ask: String? = null,
    /** False for what a phone must not do, because it would cut the phone off. */
    val byPhone: Boolean = true,
    internal val act: suspend (Context) -> String? = { null },
)

/** Rows under one heading, with a line that says what they can and cannot do. */
class LockPart(val id: String, val title: String, val about: String, val rows: List<LockRow>)

/** The page as it is now: what can be done with all of it, then every part. */
class LockPage(val top: List<LockRow>, val parts: List<LockPart>) {
    private val all = top + parts.flatMap { it.rows }
    fun row(key: String): LockRow? = all.firstOrNull { it.key == key }
    private fun count(f: Found) = parts.sumOf { p -> p.rows.count { it.found == f } }
    val summary: String
        get() = "${count(Found.Closed)} closed, ${count(Found.Open)} open"
}

/**
 * Lock down this TV, for its page on the TV and on a phone. One thing at a
 * time, and it goes on when the page is gone. Every state is read from the TV.
 */
object LockWork {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var state by mutableStateOf<LockState?>(null)
        private set

    /** The row that is being worked on. */
    var busy by mutableStateOf<String?>(null)
        private set

    /** How the last change went, when there is something to say. */
    var note by mutableStateOf<String?>(null)

    suspend fun look(context: Context) {
        val desk = CleanupWork.desk(context)
        desk.look()
        state = Lockdown.look(context, desk.plan)
    }

    /** Looks at everything once more, because the owner asked. */
    fun again(context: Context) = run(context, SCAN, link = false) { null }

    /** Runs one thing at a time, says how it went, and reads the TV again. */
    private fun run(context: Context, key: String, link: Boolean, block: suspend () -> String?): String? {
        if (busy != null || CleanupWork.desk(context).busy) return Desk.BUSY
        busy = key
        note = null
        scope.launch {
            try {
                note = if (link && TvShell.connect(context) != TvShell.State.Ready) "Not connected to this TV, so nothing was changed" else block()
                look(context)
            } finally {
                busy = null
            }
        }
        return null
    }

    /** Does what the row [key] stands for on the page as it is now. [sure] is the second press. Says why not, or null when it is under way. */
    fun press(context: Context, key: String, sure: Boolean, phone: Boolean = false): String? {
        val row = page(context)?.row(key) ?: return Desk.CHANGED
        if (phone && (!row.byPhone || row.leads == Leads.OnTv)) return ON_TV
        if (row.leads != Leads.Act && !(row.leads == Leads.OnTv && !phone)) return null
        if (row.ask != null && !sure) return "Press again"
        return run(context, key, link = row.key !in LINKLESS) { row.act(context) }
    }

    /** What [Lockdown.closeAll] will do, and what may stop working, before anything is changed. */
    fun review(s: LockState): Pair<List<String>, List<String>> {
        val filter = Lockdown.canFilter(s)
        val does = listOfNotNull(
            "Turns off what watches or reports: ${named(s.trackers.map { it.label })}. If you do not keep them off, the TV turns them on again after ten minutes".takeIf { s.trackers.isNotEmpty() },
            "Stops known ads and trackers in every app, with ${Trackers.first.name} (Private DNS)".takeIf { filter },
            "Has Google\u2019s updater ask before it installs".takeIf { !s.updatesAsk },
            s.takeable.takeIf { it.isNotEmpty() }?.let { list ->
                "Takes rights back from apps the TV came with: " + named(list.groupBy { it.label }.map { (app, h) -> app + " (" + h.joinToString { it.right.short } + ")" })
            },
        )
        val risks = listOfNotNull(
            "Names that only your home network knows, such as nas.home. Numbers like 192.168.1.20 keep working. If your assistant is no longer found, the filter goes off again".takeIf { filter },
            "A site or app that needs a blocked address".takeIf { filter },
            "Speaking to other apps, such as voice search".takeIf { s.takeable.any { it.right == Right.Mic } },
            "Security fixes wait until you say yes to an update".takeIf { !s.updatesAsk },
        )
        return does to risks.ifEmpty { listOf("Nothing that is known") }
    }

    /** Null until the TV was read. */
    fun page(context: Context): LockPage? {
        val s = state ?: return null
        val desk = CleanupWork.desk(context)
        val trial = Cleanup.trial
        val shell = TvShell.state
        val ready = shell == TvShell.State.Ready
        val top = ArrayList<LockRow>()
        val parts = ArrayList<LockPart>()
        val clock24 = org.tvfreedom.core.data.Prefs.of(context).clock24

        if (!ready) top += link(context, s, shell)
        // Keeping and ending the trial have one page, wherever the trial began.
        if (trial != null) top += LockRow(TRIAL, "Does everything still work?", onTrial(trial.packages.size), timeLeft(trial.left), leads = Leads.Cleanup)
        val closable = s.trackers.isNotEmpty() || Lockdown.canFilter(s) || !s.updatesAsk || s.takeable.isNotEmpty()
        if (ready && trial == null && closable) {
            top += LockRow(ALL, "Stop this TV watching and reporting", "Recommended. Shows first what changes, and one press puts it all back", "See what it does", leads = Leads.Act, ask = "review") {
                state?.let { Lockdown.closeAll(context, it, desk) }
            }
        }
        val changes = s.changed.size + (s.packagesOff ?: 0)
        if (changes > 0 && (trial == null || changes > trial.packages.size)) {
            top += LockRow(
                UNDO, "Put everything back",
                if (desk.care) "Do this before you uninstall tv-freedom. Right now the apps would not come back by themselves"
                else "Every change made here, and every app tv-freedom turned off. Apps you cut off stay cut off",
                if (changes == 1) "1 change" else "$changes changes", leads = Leads.Act,
            ) {
                val opened = if (Lockdown.DEBUGGING in s.changed) Lockdown.openDebugging(context) else null
                if (opened != null) opened
                else if (TvShell.connect(context) != TvShell.State.Ready) "Not connected to this TV, so nothing was changed"
                else listOfNotNull(Lockdown.putBack(context), if ((s.packagesOff ?: 0) > 0) desk.finished(desk.back()) else null).joinToString(". ").ifEmpty { "Everything is back to what it was" }
            }
        }
        top += LockRow(SCAN, "Scan again", "Looks at every app and right on this TV once more", checked(desk.scannedAt, System.currentTimeMillis(), clock24), leads = Leads.Act)

        parts += watching(context, s, trial, desk)
        parts += reporting(context, s, trial, desk)
        parts += updates(s, trial, desk)
        parts += waysIn(context, s, desk)
        val skipped = if (s.unread.isEmpty()) "" else " Connect first to see which apps may install apps and which see what you use."
        parts += LockPart(
            RIGHTS, "What apps may do",
            (if (s.holders.isEmpty()) "No other app holds one of these rights." else "Press an app to take the right back. Press again to return it.") +
                " ${s.fixed} more belong to parts the TV needs, or to tv-freedom, and stay." + skipped,
            s.holders.filter { it.right !in s.unread }.map { right(it) },
        )
        parts += LockPart(
            STAYS, "What stays open",
            "Only root, which most TVs do not allow, could close this.",
            listOf(LockRow("open.google", "Google Play Services", "Stays on because paid apps need it. It reports to Google, and the TV cannot stop all of that", "Stays on", Found.Open)),
        )
        return LockPage(top, parts)
    }

    private fun watching(context: Context, s: LockState, trial: Trial?, desk: Desk): LockPart {
        val rec = s.recognition
        val rows = ArrayList<LockRow>()
        // With the app that does it off, there is no switch left to look for.
        if (rec.on.isNotEmpty() || rec.off.isEmpty()) Lockdown.recognitionPage(context)?.let { page ->
            rows += LockRow(SWITCH, "The TV\u2019s own switch", "Press, then look for viewing data, content recognition or Samba Interactive TV, and turn it off", "Look there", leads = Leads.OnTv) { open(it, page) }
        }
        when {
            rec.on.isNotEmpty() -> rows += LockRow("acr.app", "The app that does it", "${named(rec.on.map { it.label })}: recognizes what you watch and reports it", "On", Found.Open, Leads.Act) {
                if (trial != null) ON_TRIAL else desk.finished(desk.turnOff(rec.on.map { it.pkg }.toSet(), remember = false))
            }
            rec.off.isNotEmpty() -> rows += LockRow("acr.app", "The app that does it", "${named(rec.off.map { it.label })} is off, so it runs no code. An update of the TV can switch it on again", "Off", Found.Closed, Leads.Cleanup)
        }
        rec.builtin.forEach { b ->
            rows += LockRow("acr.in:" + b.pkg, "Built into this TV", "${b.label} can hold it. The TV needs that part for other things, so it stays on", "Stays on", Found.Open)
        }
        when {
            s.dns.isEmpty() && !s.networkFilters -> rows += LockRow("acr.dns", "Where it sends to", "Nothing keeps it from its servers. Press to turn on the filter, which stops some of them", "Not blocked", Found.Open, Leads.Act) {
                if (Build.VERSION.SDK_INT >= 28) Lockdown.filterDns(context) else "The filter needs Android 9 or newer"
            }
            rec.servers != null -> {
                val stopped = rec.servers.filterValues { it }.keys
                val through = rec.servers.filterValues { !it }.keys
                val better = through.isNotEmpty() && s.dns != Trackers.first.host && Trackers.offered(s.dns)
                rows += LockRow(
                    "acr.dns", "Where it sends to",
                    listOfNotNull(
                        "Tried now. Stopped: ${stopped.joinToString()}".takeIf { stopped.isNotEmpty() },
                        "Not stopped: ${through.joinToString()}".takeIf { through.isNotEmpty() },
                    ).joinToString(". ") + ". There may be others" + if (better) ". Press to try ${Trackers.first.name}" else "",
                    "${stopped.size} of ${rec.servers.size} blocked",
                    if (through.isEmpty()) Found.None else Found.Open,
                    if (better) Leads.Act else Leads.Nowhere,
                ) { Lockdown.filterDns(context) }
            }
        }
        return LockPart(
            WATCHING, "What you watch",
            "Many TVs take samples of the picture or sound and send them away to be recognized, whatever you play. This is called content recognition (ACR). " +
                "It is often built into the TV, so this page can never promise that it is gone.",
            rows,
        )
    }

    private fun reporting(context: Context, s: LockState, trial: Trial?, desk: Desk): LockPart {
        val rows = ArrayList<LockRow>()
        when {
            s.trackers.isNotEmpty() -> rows += LockRow("trackers", "Apps that report on you", named(s.trackers.map { it.label }), "${s.trackers.size} on", Found.Open, Leads.Act) {
                if (trial != null) ON_TRIAL else desk.finished(desk.turnOff(s.trackers.map { it.pkg }.toSet(), remember = false))
            }
            s.trackersOff > 0 -> rows += LockRow("trackers", "Apps that report on you", "Off, so they run no code. An update of the TV can switch them on again", "${s.trackersOff} off", Found.Closed, Leads.Cleanup)
        }
        val known = s.dns == Trackers.first.host || Trackers.current(context).let { it.host.isNotEmpty() && it.name != it.host }
        rows += when {
            Build.VERSION.SDK_INT < 28 -> LockRow("dns", "Ad and tracker filter", "Needs Android 9 or newer", "Not possible", Found.Open)
            s.networkFilters -> LockRow("dns", "Ad and tracker filter", "Your network stops known ads and trackers already, so the TV needs no filter of its own", "On your network", Found.Closed)
            s.dns.isEmpty() -> LockRow("dns", "Ad and tracker filter", "Stops known ads and trackers in every app (Private DNS). $HOME_NAMES", "Off", Found.Open, Leads.Act) { Lockdown.filterDns(context) }
            else -> {
                val mine = Lockdown.DNS in s.changed
                LockRow(
                    "dns", "Ad and tracker filter",
                    when {
                        !known -> "Your own server, so what it stops is up to you"
                        !s.dnsWorking -> "Set, but not in use on the present connection"
                        else -> "Stops known ads and trackers only, and an app can find a way around it. $HOME_NAMES"
                    },
                    // The address of the owner\u2019s own server is nobody else\u2019s business.
                    if (known) Trackers.current(context).name else "Your own",
                    if (!known) Found.None else if (s.dnsWorking) Found.Closed else Found.Open,
                    if (mine) Leads.Act else Leads.Nowhere,
                ) { Lockdown.putBack(context, Lockdown.DNS) }
            }
        }
        rows += LockRow(
            "cutoff", "Cut off apps",
            when {
                s.vpn -> "A VPN holds Android\u2019s only VPN slot. Turning apps off and the filter still work next to it"
                s.cutOffRunning -> "They reach no server while this runs. Starting a VPN such as WireGuard ends it"
                s.cutOff > 0 -> "Chosen, but not running. Open the page to start it"
                else -> "For a tracker that must stay on. Uses Android\u2019s only VPN slot, so not next to WireGuard"
            },
            when {
                s.vpn -> "VPN in use"
                s.cutOffRunning -> "${s.cutOff} cut off"
                s.cutOff > 0 -> "Not running"
                else -> "None"
            },
            if (s.cutOff == 0) Found.None else if (s.cutOffRunning) Found.Closed else Found.Open,
            Leads.CutOff,
        )
        Lockdown.diagnosticsPage(context)?.let { page ->
            rows += LockRow(DIAGNOSTICS, "Google usage and diagnostics", "Only Google\u2019s own page shows this switch. Press to open it, and turn it off there", "Look there", leads = Leads.OnTv) { open(it, page) }
        }
        val more = s.plan.steps.size - s.trackers.size
        rows += LockRow("cleanup", "Clean up this TV", "Ads, sponsored rows and other apps nobody asked for", if (more > 0) "$more more" else "", leads = Leads.Cleanup)
        return LockPart(REPORTING, "Reporting", "Apps and system parts that tell their makers how you use this TV.", rows)
    }

    private fun updates(s: LockState, trial: Trial?, desk: Desk): LockPart {
        val rows = ArrayList<LockRow>()
        val mine = Lockdown.UPDATES in s.changed
        rows += LockRow(
            "google", "Google\u2019s updater",
            when {
                !s.updatesAsk -> "Can install by itself. Press to have it show a notice first"
                mine -> "Set to show a notice first. This delays updates, it does not block them"
                else -> "Shows a notice first. That was set before, in the TV\u2019s developer options"
            },
            if (s.updatesAsk) "Asks first" else if (s.updatesCameBack) "Came back" else "Automatic",
            leads = if (!s.updatesAsk || mine) Leads.Act else Leads.Nowhere,
            ask = if (s.updatesAsk) null else "Security fixes wait too, until you install them yourself",
        ) { if (s.updatesAsk) Lockdown.putBack(it, Lockdown.UPDATES) else Lockdown.askBeforeUpdates(it) }
        s.plan.updaters.forEach { u ->
            rows += LockRow(
                "u:" + u.pkg, u.label,
                if (u.enabled) "${u.note}. Off on ${u.reports} ${if (u.reports == 1) "owner\u2019s TV" else "owners\u2019 TVs"}" else "Off, so it installs nothing. Press to turn it on, for example to get a security fix",
                if (u.enabled) "On" else "Off",
                leads = Leads.Act,
                ask = if (u.enabled) "Security fixes stop too, and holes found later stay open. On trial for ten minutes" else null,
            ) { if (trial != null && u.enabled) ON_TRIAL else desk.finished(if (u.enabled) desk.turnOffUpdater(u.pkg) else desk.back(setOf(u.pkg))) }
        }
        if (s.plan.updaters.isEmpty()) {
            rows += LockRow("u:none", "The maker\u2019s updater", "The catalog knows no separate one on this TV, so there is nothing here to turn off", "None found")
        }
        return LockPart(
            UPDATES, "System updates",
            "Your choice, and off the list above on purpose: without updates, security fixes stop too. " +
                "Nothing here is a guarantee. A TV can also update through Play Services, which stays on. " +
                "Security fixes on this TV are from ${Build.VERSION.SECURITY_PATCH}.",
            rows,
        )
    }

    private fun waysIn(context: Context, s: LockState, desk: Desk): LockPart {
        val rows = ArrayList<LockRow>()
        rows += when {
            s.debugOpen -> LockRow(
                "debugging", "Network debugging",
                if (desk.off.isNotEmpty()) "Port 5555 answers your whole network. Once it is closed, your apps no longer come back by themselves when tv-freedom is uninstalled"
                else when (s.debugAsks) {
                    false -> "Any device on your network can control this TV without asking"
                    true -> "Port 5555 answers your whole network. New computers need your OK here. The phone remote uses it"
                    null -> "Port 5555 answers your whole network. The phone remote uses it"
                },
                "Open", Found.Open, Leads.Act, ask = "The phone remote and the clean-up stop until you open it here again", byPhone = false,
            ) { Lockdown.closeDebugging(context) }
            s.debugOn -> LockRow("debugging", "Network debugging", "Switched on, but port 5555 does not answer on your network", "Closed", Found.Closed)
            else -> LockRow("debugging", "Network debugging", "Port 5555 does not answer. Press to open it for the phone remote and the clean-up", "Closed", Found.Closed, Leads.Act, byPhone = false) { openLink(context) }
        }
        if (s.wirelessDebug || Lockdown.WIRELESS in s.changed) {
            rows += LockRow("wireless", "Wireless debugging", "The newer, paired kind. tv-freedom does not use it", if (s.wirelessDebug) "Open" else "Closed", if (s.wirelessDebug) Found.Open else Found.Closed, Leads.Act) {
                if (s.wirelessDebug) Lockdown.closeWireless(context) else Lockdown.putBack(context, Lockdown.WIRELESS)
            }
        }
        return LockPart(WAYS, "Ways in", "tv-freedom reaches the TV\u2019s own controls through network debugging. Without root, that port is open to your network or closed.", rows)
    }

    private fun right(h: Holder) = LockRow(
        h.item, h.label,
        if (h.taken || h.note == null) h.right.means.let { if (h.taken) "Taken back: " + it.replaceFirstChar { c -> c.lowercase() } else it } else h.note,
        when {
            h.taken -> "Taken back"
            h.cameBack -> "Came back"
            else -> "Allowed"
        },
        if (h.taken) Found.Closed else Found.Open,
        Leads.Act,
    ) { if (h.taken) Lockdown.putBack(it, h.item) else Lockdown.take(it, h) }

    /** What stands between the page and the TV's own controls, and what a press does about it. */
    private fun link(context: Context, s: LockState, shell: TvShell.State): LockRow {
        val connect: suspend (Context) -> String? = { if (s.debugOn || shell == TvShell.State.Refused) { TvShell.connect(it); null } else openLink(it) }
        return when {
            shell == TvShell.State.Asking -> LockRow(LINK, "Waiting for your answer", "Android is asking whether to allow debugging. Tick Always allow, then choose Allow")
            !s.debugOn && !Trackers.allowed(context) -> LockRow(LINK, "Debugging is off", "The page can look, but not change anything. Press to see how to switch it on", "Switch on", leads = Leads.Cleanup)
            !s.debugOn -> LockRow(LINK, "Debugging is off", "The page can look, but not change anything. Press to switch it on", "Switch on", leads = Leads.Act, act = connect)
            shell == TvShell.State.Refused -> LockRow(LINK, "Connect to this TV", "No answer came. Try again, tick Always allow and choose Allow. If no question shows up, restart the TV first", "Connect", leads = Leads.Act, act = connect)
            else -> LockRow(LINK, "Connect to this TV", "Needed to change anything. Android asks once: tick Always allow, then choose Allow", "Connect", leads = Leads.Act, act = connect)
        }
    }

    private suspend fun openLink(context: Context): String? = Lockdown.openDebugging(context) ?: run { TvShell.connect(context); null }

    private fun open(context: Context, page: Intent): String? =
        runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.fold({ null }, { "This TV did not open the page" })

    /** The parts, for a page that shows only one of them. */
    const val WATCHING = "watching"
    const val REPORTING = "reporting"
    const val UPDATES = "updates"
    const val WAYS = "ways"
    const val RIGHTS = "rights"
    const val STAYS = "stays"

    const val ALL = "all"
    const val SCAN = "scan"
    const val TRIAL = "trial"
    const val LINK = "link"
    private const val UNDO = "undo"
    const val SWITCH = "acr.switch"
    const val DIAGNOSTICS = "diagnostics"
    /** The page of the brand or of Google that the row [key] stands for. Null when there is none on this TV. */
    fun pageOf(context: Context, key: String): Intent? = when (key) {
        SWITCH -> Lockdown.recognitionPage(context)
        DIAGNOSTICS -> Lockdown.diagnosticsPage(context)
        else -> null
    }

    const val ON_TV = "This can only be done on the TV"
    private const val ON_TRIAL = "A change is still on trial. Keep it off or turn it on again first"
    private val LINKLESS = setOf(LINK, UNDO, SCAN, SWITCH, DIAGNOSTICS, "debugging")
    private const val HOME_NAMES = "Names that only your home network knows stop working, numbers like 192.168.1.20 keep working"
}
