package org.tvfreedom.core.tv

import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What a row found on the TV. */
private enum class Found {
    /** Closed, as read from the TV. */
    Closed,
    Open,
    /** The app cannot tell. */
    Unknown,
    /** Not a finding: an action, a choice or a way to another page. */
    None,
}

private class LockRow(
    val key: String,
    val title: String,
    val detail: String = "",
    val status: String = "",
    val found: Found = Found.None,
    val onClick: () -> Unit = {},
)

/** Rows under one heading, with a line that says what they can and cannot do. */
private class Part(val title: String, val about: String, val rows: List<LockRow>)

private const val MINUTE = 60_000L

/**
 * What is closed on this TV, what is still open, and a way to close it.
 * Every state on the page is read from the TV, never remembered.
 */
@Composable
fun LockdownScreen(resumes: Int, onCleanup: () -> Unit, onCutOff: () -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var state by remember { mutableStateOf<LockState?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    // A row that asks for a second press before it does something the owner may regret.
    var armed by remember { mutableStateOf<String?>(null) }
    // The main action first shows what it will do.
    var review by remember { mutableStateOf(false) }
    BackHandler(review) { review = false }
    val shell = TvShell.state
    val ready = shell == TvShell.State.Ready
    val trial = Cleanup.trial

    suspend fun reload() {
        state = Lockdown.look(context)
    }

    /** Runs one thing at a time, says how it went, and reads the TV again. */
    fun act(key: String, link: Boolean = true, block: suspend () -> String?) {
        if (busy != null) return
        busy = key
        armed = null
        note = null
        scope.launch {
            try {
                note = if (link && TvShell.connect(context) != TvShell.State.Ready) "Not connected to this TV, so nothing was changed" else block()
                reload()
            } finally {
                busy = null
            }
        }
    }

    fun confirm(key: String, block: () -> Unit) {
        if (armed == key) block() else armed = key
    }

    LaunchedEffect(resumes) { TvShell.questionClosed() }
    // Once a visit. Answering Android's question brings the page back to the front, and a no must not ask again.
    var tried by remember { mutableStateOf(false) }
    LaunchedEffect(resumes) {
        reload()
        if (!tried && state?.debugOn == true && TvShell.listening() && TvShell.allowedBefore(context)) {
            tried = true
            TvShell.connect(context)
            reload()
        }
    }
    LaunchedEffect(state != null, review) { if (state != null) first.requestWhenReady() }
    LaunchedEffect(armed) {
        if (armed != null) {
            delay(8_000)
            armed = null
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    LaunchedEffect(trial != null && now >= trial.deadline) {
        if (trial != null && now >= trial.deadline) {
            delay(6_000) // the TV's own timer goes first
            reload()
            note = if (Cleanup.trial == null) "Time ran out, so the TV put the apps back on" else null
        }
    }

    val s = state
    val top = ArrayList<LockRow>()
    val parts = ArrayList<Part>()
    if (s != null) {
        if (!ready) top += linkRow(s, shell) {
            when {
                s.debugOn || shell == TvShell.State.Refused -> act("link") { null }
                Trackers.allowed(context) -> act("link", link = false) { Lockdown.openDebugging(context) ?: run { TvShell.connect(context); null } }
                else -> onCleanup()
            }
        }
        if (trial != null) {
            val minutes = (trial.deadline - now).coerceAtLeast(0) / MINUTE + 1
            val apps = if (trial.packages.size == 1) "1 app is" else "${trial.packages.size} apps are"
            // Past the end and still here: a restart took the TV's own timer with it.
            val late = now > trial.deadline + 6_000
            val about = if (late) "$apps still off: the TV restarted during the trial. They go back on once this page is connected, unless you keep them"
            else "$apps off on trial. If everything still works, keep it. Otherwise the TV turns them on again by itself"
            top += LockRow("keep", "Keep it this way", about, if (late) "Time is up" else "$minutes min left") {
                act("keep") { Cleanup.keep(context); null }
            }
            top += LockRow("back", "Put these apps back", "Turns only them on again, now") { act("back") { Cleanup.undo(context, trial.packages) } }
        }
        val closable = s.trackers.isNotEmpty() || Lockdown.canFilter(s) || !s.updatesAsk || s.takeable.isNotEmpty()
        if (ready && trial == null && closable) {
            top += LockRow("all", "Stop this TV watching and reporting", "Recommended. Shows first what changes, and one press puts it all back", "See what it does") { review = true }
        }
        val changes = s.changed.size + (s.packagesOff ?: 0)
        if (changes > 0 && (trial == null || changes > trial.packages.size)) {
            top += LockRow("undo", "Put everything back", "Every change made here, and every app tv-freedom turned off. Apps you cut off stay cut off", if (changes == 1) "1 change" else "$changes changes") {
                act("undo", link = false) {
                    val opened = if (Lockdown.DEBUGGING in s.changed) Lockdown.openDebugging(context) else null
                    if (opened != null) opened
                    else if (TvShell.connect(context) != TvShell.State.Ready) "Not connected to this TV, so nothing was changed"
                    else listOfNotNull(Lockdown.putBack(context), Cleanup.undo(context)).joinToString(". ").ifEmpty { "Everything is back to what it was" }
                }
            }
        }

        // What is on the screen.
        val rec = s.recognition
        val seeing = ArrayList<LockRow>()
        Lockdown.recognitionPage(context)?.let { page ->
            seeing += LockRow("acr.switch", "The TV's own switch", "Press, then look for viewing data, content recognition or Samba Interactive TV, and turn it off", "Look there", Found.Unknown) {
                runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { note = "This TV did not open the page" }
            }
        }
        seeing += when {
            rec.on.isNotEmpty() -> LockRow("acr.app", "The app that does it", "${names(rec.on.map { it.label })}: recognises what you watch and reports it", "On", Found.Open) {
                if (trial == null) act("acr.app") { Cleanup.apply(context, CleanupPlan(rec.on, s.plan.off, s.plan.returned)) }
                else note = "A change is still on trial. Keep it or put it back first"
            }
            rec.off.isNotEmpty() -> LockRow("acr.app", "The app that does it", "${names(rec.off.map { it.label })} is off, so it runs no code. An update of the TV can switch it on again", "Off", Found.Closed, onCleanup)
            else -> LockRow("acr.app", "The app that does it", "No app known for it was recognised. The TV can still do it in a part of its own", "None recognised", Found.Unknown)
        }
        rec.builtin.forEach { b ->
            seeing += LockRow("acr.in:" + b.pkg, "Built into this TV", "${b.pkg} can hold it. The TV needs that part for other things, so it stays on", "Stays on", Found.Open)
        }
        seeing += when {
            s.dns.isEmpty() && !s.networkFilters -> LockRow("acr.dns", "Where it sends to", "Nothing keeps it from its servers. Press to turn on the filter, which stops some of them", "Not blocked", Found.Open) {
                if (Build.VERSION.SDK_INT >= 28) act("acr.dns") { Lockdown.filterDns(context) } else note = "The filter needs Android 9 or newer"
            }
            rec.servers == null -> LockRow("acr.dns", "Where it sends to", "The filter could not be tried just now", "Not checked", Found.Unknown)
            else -> {
                val stopped = rec.servers.filterValues { it }.keys
                val through = rec.servers.filterValues { !it }.keys
                LockRow(
                    "acr.dns", "Where it sends to",
                    listOfNotNull(
                        "Tried now. Stopped: ${stopped.joinToString()}".takeIf { stopped.isNotEmpty() },
                        "Not stopped: ${through.joinToString()}".takeIf { through.isNotEmpty() },
                    ).joinToString(". ") + ". There may be others" +
                        if (through.isNotEmpty() && s.dns != Trackers.first.host && Trackers.offered(s.dns)) ". Press to try ${Trackers.first.name}" else "",
                    "${stopped.size} of ${rec.servers.size} blocked",
                    if (through.isEmpty()) Found.Unknown else Found.Open,
                ) {
                    if (through.isEmpty() || s.dns == Trackers.first.host || !Trackers.offered(s.dns)) note = "Nothing more can be done about this from the TV"
                    else act("acr.dns") { Lockdown.filterDns(context) }
                }
            }
        }
        parts += Part(
            "What you watch",
            "Many TVs take samples of the picture or sound and send them away to be recognised, whatever you play. This is called content recognition (ACR). " +
                "It is often built into the TV, so this page can never promise that it is gone.",
            seeing,
        )

        // Reporting.
        val reporting = ArrayList<LockRow>()
        reporting += when {
            s.trackers.isNotEmpty() -> LockRow("trackers", "Apps that report on you", names(s.trackers.map { it.label }), "${s.trackers.size} on", Found.Open) {
                if (trial == null) act("trackers") { Cleanup.apply(context, CleanupPlan(s.trackers, s.plan.off, s.plan.returned)) }
            }
            s.trackersOff > 0 -> LockRow("trackers", "Apps that report on you", "Off, so they run no code. An update of the TV can switch them on again", "${s.trackersOff} off", Found.Closed, onCleanup)
            else -> LockRow("trackers", "Apps that report on you", "None that tv-freedom knows is on this TV. There may be others", "None recognised", Found.Unknown, onCleanup)
        }
        val known = s.dns == Trackers.first.host || Trackers.current(context).let { it.host.isNotEmpty() && it.name != it.host }
        reporting += when {
            Build.VERSION.SDK_INT < 28 -> LockRow("dns", "Ad and tracker filter", "Needs Android 9 or newer", "Not possible", Found.Open)
            s.networkFilters -> LockRow("dns", "Ad and tracker filter", "Your network stops known ads and trackers already, so the TV needs no filter of its own", "On your network", Found.Closed) {
                note = "Taking the TV elsewhere? Then turn one on in Settings, Privacy, Block ads and trackers"
            }
            s.dns.isEmpty() -> LockRow("dns", "Ad and tracker filter", "Stops known ads and trackers in every app (Private DNS). $HOME_NAMES", "Off", Found.Open) { act("dns") { Lockdown.filterDns(context) } }
            else -> LockRow(
                "dns", "Ad and tracker filter",
                when {
                    !known -> "Your own server. This page cannot tell what it blocks"
                    !s.dnsWorking -> "Set, but not in use on the present connection"
                    else -> "Stops known ads and trackers only, and an app can find a way around it. $HOME_NAMES"
                },
                if (known) Trackers.current(context).name else s.dns,
                if (!known) Found.Unknown else if (s.dnsWorking) Found.Closed else Found.Open,
            ) {
                if (Lockdown.DNS in s.changed) act("dns") { Lockdown.putBack(context, Lockdown.DNS) }
                else note = "This was set before. Change it in Settings, Privacy, Block ads and trackers"
            }
        }
        reporting += LockRow(
            "cutoff", "Cut off apps",
            when {
                s.vpn -> "A VPN holds Android's only VPN slot. Turning apps off and the filter still work next to it"
                s.cutOffRunning -> "They reach no server while this runs. Starting a VPN such as WireGuard ends it"
                s.cutOff > 0 -> "Chosen, but not running. Open the page to start it"
                else -> "For a tracker that must stay on. Uses Android's only VPN slot, so not next to WireGuard"
            },
            when {
                s.vpn -> "VPN in use"
                s.cutOffRunning -> "${s.cutOff} cut off"
                s.cutOff > 0 -> "Not running"
                else -> "None"
            },
            if (s.cutOff == 0) Found.None else if (s.cutOffRunning) Found.Closed else Found.Open,
            onCutOff,
        )
        Lockdown.diagnosticsPage(context)?.let { page ->
            reporting += LockRow("diagnostics", "Google usage and diagnostics", "Only Google's own page shows this switch. Press to open it, and turn it off there", "Look there", Found.Unknown) {
                runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { note = "This TV did not open the page" }
            }
        }
        val more = s.plan.steps.size - s.trackers.size
        reporting += LockRow("cleanup", "Clean up this TV", "Ads, sponsored rows and other apps nobody asked for", if (more > 0) "$more more" else "", onClick = onCleanup)
        parts += Part("Reporting", "Apps and system parts that tell their makers how you use this TV.", reporting)

        // Updates.
        val updates = ArrayList<LockRow>()
        updates += LockRow(
            "google", "Google's updater",
            when {
                armed == "google" -> "Security fixes wait too, until you install them yourself"
                s.updatesAsk -> "Set to show a notice first. This delays updates, it does not block them"
                else -> "Can install by itself. Press to have it show a notice first"
            },
            when {
                armed == "google" -> "Press again"
                s.updatesAsk -> "Asks first"
                s.updatesCameBack -> "Came back"
                else -> "Automatic"
            },
        ) {
            if (!s.updatesAsk) confirm("google") { act("google") { Lockdown.askBeforeUpdates(context) } }
            else if (Lockdown.UPDATES in s.changed) act("google") { Lockdown.putBack(context, Lockdown.UPDATES) }
            else note = "This was set before, in the TV's developer options"
        }
        s.plan.updaters.forEach { u ->
            val key = "u:" + u.pkg
            updates += LockRow(
                key, u.label,
                when {
                    armed == key -> "Security fixes stop too, and holes found later stay open. On trial for ten minutes"
                    !u.enabled -> "Off, so it installs nothing. Press to turn it on, for example to get a security fix"
                    else -> "${u.note}. Off on ${u.reports} ${if (u.reports == 1) "owner's TV" else "owners' TVs"}"
                },
                when {
                    armed == key -> "Press again"
                    !u.enabled -> "Off"
                    else -> "On"
                },
            ) {
                if (!u.enabled) act(key) { Cleanup.undo(context, listOf(u.pkg)) }
                else if (trial != null) note = "A change is still on trial. Keep it or put it back first"
                else confirm(key) { act(key) { Cleanup.apply(context, CleanupPlan(listOf(u), s.plan.off, s.plan.returned)) } }
            }
        }
        if (s.plan.updaters.isEmpty()) {
            updates += LockRow("u:none", "The maker's updater", "The catalog knows no separate one on this TV, so there is nothing here to turn off", "None found")
        }
        parts += Part(
            "System updates",
            "Your choice, and off the list above on purpose: without updates, security fixes stop too. " +
                "Nothing here is a guarantee. A TV can also update through Play Services, which stays on. " +
                "Security fixes on this TV are from ${Build.VERSION.SECURITY_PATCH}.",
            updates,
        )

        // Ways in.
        val ways = ArrayList<LockRow>()
        ways += when {
            s.debugOpen -> LockRow(
                "debugging", "Network debugging",
                when {
                    armed == "debugging" -> "The phone remote and the clean-up stop until you open it here again"
                    s.debugAsks == false -> "Any device on your network can control this TV without asking"
                    s.debugAsks == true -> "Port 5555 answers your whole network. New computers need your OK here. The phone remote uses it"
                    else -> "Port 5555 answers your whole network. The phone remote uses it"
                },
                if (armed == "debugging") "Press again" else "Open", Found.Open,
            ) { confirm("debugging") { act("debugging", link = false) { Lockdown.closeDebugging(context) } } }
            s.debugOn -> LockRow("debugging", "Network debugging", "Switched on, but port 5555 does not answer on your network", "Closed", Found.Closed)
            else -> LockRow("debugging", "Network debugging", "Port 5555 does not answer. Press to open it for the phone remote and the clean-up", "Closed", Found.Closed) {
                act("debugging", link = false) { Lockdown.openDebugging(context) ?: run { TvShell.connect(context); null } }
            }
        }
        if (s.wirelessDebug || Lockdown.WIRELESS in s.changed) {
            ways += LockRow("wireless", "Wireless debugging", "The newer, paired kind. tv-freedom does not use it", if (s.wirelessDebug) "Open" else "Closed", if (s.wirelessDebug) Found.Open else Found.Closed) {
                act("wireless") { if (s.wirelessDebug) Lockdown.closeWireless(context) else Lockdown.putBack(context, Lockdown.WIRELESS) }
            }
        }
        parts += Part("Ways in", "tv-freedom reaches the TV's own controls through network debugging. Without root, that port is open to your network or closed.", ways)

        // Rights.
        val rights = s.holders.map { h ->
            val unread = h.right in s.unread
            LockRow(
                h.item, h.label, if (h.taken || h.note == null) h.right.means.let { if (h.taken) "Taken back: " + it.replaceFirstChar { c -> c.lowercase() } else it } else h.note,
                when {
                    unread -> "Not read"
                    h.taken -> "Taken back"
                    h.cameBack -> "Came back"
                    else -> "Allowed"
                },
                if (unread) Found.Unknown else if (h.taken) Found.Closed else Found.Open,
            ) { act(h.item) { if (h.taken) Lockdown.putBack(context, h.item) else Lockdown.take(context, h) } }
        }
        val skipped = if (s.unread.isEmpty()) "" else " Connect first to see which apps may install apps and which see what you use."
        parts += Part(
            "What apps may do",
            (if (rights.isEmpty()) "No other app holds one of these rights." else "Press an app to take the right back. Press again to return it.") +
                " ${s.fixed} more belong to parts the TV needs, or to tv-freedom, and stay." + skipped,
            rights,
        )
    }

    if (s != null) {
        parts += Part(
            "What stays open",
            "Only root, which most TVs do not allow, could close these.",
            listOf(
                LockRow("open.google", "Google Play Services", "Stays on because paid apps need it. It reports to Google, and the TV cannot stop all of that", "Stays on", Found.Open),
                LockRow("open.system", "Parts built into the system", "What the maker built in cannot all be seen, or turned off. An update can also bring reporting back", "Cannot check", Found.Unknown),
            ),
        )
    }

    val all = parts.flatMap { it.rows }
    fun count(f: Found) = all.count { it.found == f }
    val summary = when {
        s == null -> "Reading this TV"
        busy != null -> "Working"
        note != null -> note!!
        else -> listOfNotNull(
            "${count(Found.Closed)} closed",
            "${count(Found.Open)} open",
            count(Found.Unknown).takeIf { it > 0 }?.let { "$it this page cannot check" },
        ).joinToString(", ") + ". Read from this TV just now."
    }

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(title = "Lock down this TV", detail = summary, action = "Done", onAction = onDone)
        Spacer(Modifier.height(Tokens.Space.M))
        if (review && s != null) Review(
            s, first,
            onGo = {
                review = false
                act("all") { Lockdown.closeAll(context, s) }
            },
            onBack = { review = false },
        )
        else LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.L, bottom = Tokens.Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            // The actions sit in one fixed block, so the list below never jumps when they change.
            item("top") {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) { top.forEachIndexed { i, row -> Line(row, busy == row.key, if (i == 0) Modifier.focusRequester(first) else Modifier) } }
            }
            parts.forEach { part ->
                item("h:" + part.title) {
                    Column(Modifier.padding(top = Tokens.Space.L, bottom = Tokens.Space.Xxs)) {
                        Text(part.title, style = Tokens.Type.Title3.style())
                        Text(part.about, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary))
                    }
                }
                items(part.rows, key = { it.key }) { row ->
                    Line(row, busy == row.key, if (top.isEmpty() && row == parts.first().rows.first()) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
    }
}

private const val HOME_NAMES = "Names that only your home network knows stop working, numbers like 192.168.1.20 keep working"

/** A few names, and how many more. */
private fun names(all: List<String>) = all.distinct().let { if (it.size <= 3) it.joinToString() else it.take(3).joinToString() + " and ${it.size - 3} more" }

/** What the main action will do, and what may stop working, before anything is changed. */
@Composable
private fun Review(s: LockState, first: FocusRequester, onGo: () -> Unit, onBack: () -> Unit) {
    val filter = Lockdown.canFilter(s)
    val mic = s.takeable.any { it.right == Right.Mic }
    val does = listOfNotNull(
        "Turns off what watches or reports: ${names(s.trackers.map { it.label })}. If you do not press Keep, the TV turns them on again after ten minutes".takeIf { s.trackers.isNotEmpty() },
        "Stops known ads and trackers in every app, with ${Trackers.first.name} (Private DNS)".takeIf { filter },
        "Has Google's updater ask before it installs".takeIf { !s.updatesAsk },
        s.takeable.takeIf { it.isNotEmpty() }?.let { list ->
            "Takes rights back from apps the TV came with: " + names(list.groupBy { it.label }.map { (app, h) -> app + " (" + h.joinToString { it.right.short } + ")" })
        },
    )
    val risks = listOfNotNull(
        "Names that only your home network knows, such as nas.home. Numbers like 192.168.1.20 keep working. If your assistant is no longer found, the filter goes off again".takeIf { filter },
        "A site or app that needs a blocked address".takeIf { filter },
        "Speaking to other apps, such as voice search".takeIf { mic },
        "Security fixes wait until you say yes to an update".takeIf { !s.updatesAsk },
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
        Line(LockRow("go", "Do it", "Your apps, the phone remote and the Home and mic buttons stay as they are", onClick = onGo), false, Modifier.focusRequester(first))
        Line(LockRow("no", "Not now", "Changes nothing. You can also choose one by one", onClick = onBack), false)
        Row(Modifier.padding(top = Tokens.Space.L), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xl)) {
            for ((title, lines) in listOf("What it does" to does, "What may stop working" to risks)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                    Text(title, style = Tokens.Type.Title3.style())
                    (lines.ifEmpty { listOf("Nothing that is known") }).forEach { Text(it, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary)) }
                }
            }
        }
    }
}

/** What stands between the page and the TV's own controls, and what a press does about it. */
private fun linkRow(s: LockState, shell: TvShell.State, onClick: () -> Unit) = when {
    shell == TvShell.State.Asking -> LockRow("link", "Waiting for your answer", "Android is asking whether to allow debugging. Tick Always allow, then choose Allow")
    !s.debugOn -> LockRow("link", "Debugging is off", "The page can look, but not change anything. Press to switch it on", "Switch on", onClick = onClick)
    shell == TvShell.State.Refused -> LockRow("link", "Connect to this TV", "No answer came. Try again, tick Always allow and choose Allow. If no question shows up, restart the TV first", "Connect", onClick = onClick)
    else -> LockRow("link", "Connect to this TV", "Needed to change anything. Android asks once: tick Always allow, then choose Allow", "Connect", onClick = onClick)
}

@Composable
private fun Line(row: LockRow, working: Boolean, modifier: Modifier = Modifier) {
    FocusSurface(
        onClick = row.onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.Bg.copy(alpha = 0.62f) else Tokens.Colors.LabelSecondary
        Row(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.title, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (row.detail.isNotEmpty()) Text(row.detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.L))
            Swap((if (working) "Working" else row.status) to (if (working) Found.None else row.found), contentAlignment = Alignment.CenterEnd) { (text, found) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (found == Found.Closed) {
                        TvfIcon(Icons.Rounded.Check, if (active) Tokens.Colors.Bg else Tokens.Colors.Protected, 18.dp)
                        Spacer(Modifier.width(Tokens.Space.Xs))
                    }
                    val color = when {
                        active -> primary
                        found == Found.Open -> Tokens.Colors.Warning
                        found == Found.Closed -> primary
                        else -> secondary
                    }
                    Text(text, style = Tokens.Type.Callout.style(color), maxLines = 1)
                }
            }
        }
    }
}
