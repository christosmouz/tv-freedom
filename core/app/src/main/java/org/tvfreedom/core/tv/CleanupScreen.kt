package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What Settings says next to "Clean up this TV". */
fun cleanupSummary(): String = when {
    Cleanup.trial != null -> "On trial"
    Cleanup.returnedCount > 0 -> "${Cleanup.returnedCount} came back"
    else -> ""
}

private class Item(
    val key: String,
    val title: String,
    val detail: String = "",
    val status: String = "",
    val warn: Boolean = false,
    /** Null for a heading. */
    val onClick: (() -> Unit)? = null,
)

/**
 * Turns the preinstalled apps nobody asked for off, from the sofa. What a
 * computer and `tvf apply` did, for people who have neither at hand.
 */
@Composable
fun CleanupScreen(onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var plan by remember { mutableStateOf<CleanupPlan?>(null) }
    var left by remember { mutableStateOf(setOf<String>()) }
    var extra by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf<Boolean?>(null) }
    var listed by remember { mutableStateOf(0) }
    val shell = TvShell.state
    val trial = Cleanup.trial

    suspend fun reload() {
        Cleanup.settle(context)
        plan = withContext(Dispatchers.Default) { Cleanup.look(context) }
        if (TvShell.state == TvShell.State.Ready) {
            val off = plan?.run { off + updaters.filter { !it.enabled } }.orEmpty().map { it.pkg }.toSet()
            listed = Cleanup.listed().count { it in off }
        }
    }

    /** Runs one thing at a time and says how it went. */
    fun act(what: String, block: suspend () -> String?) {
        if (busy != null) return
        busy = what
        note = null
        scope.launch {
            try {
                if (TvShell.connect(context) != TvShell.State.Ready) return@launch
                val problem = block()
                warn = problem != null && problem.startsWith("!")
                note = problem?.removePrefix("!")
            } finally {
                busy = null
                reload()
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { TvShell.questionClosed() } }
    LaunchedEffect(Unit) {
        reload()
        listening = TvShell.listening()
        // Allowed before: connecting again asks nothing, so do it straight away.
        if (listening == true && TvShell.allowedBefore(context)) TvShell.connect(context)
        reload()
        first.requestWhenReady()
    }
    // Until there is a link, keep looking whether debugging has been switched on.
    LaunchedEffect(shell) {
        while (TvShell.state != TvShell.State.Ready) {
            listening = TvShell.listening()
            delay(2_000)
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    // The trial ran out: the TV has put everything back by itself.
    LaunchedEffect(trial != null && now >= trial.deadline) {
        if (trial != null && now >= trial.deadline) {
            delay(6_000) // the TV's own timer goes first
            reload()
            note = "Time ran out, so the TV put everything back"
        }
    }

    val steps = plan?.steps.orEmpty()
    val optional = plan?.optional.orEmpty()
    val chosen = steps.filter { it.pkg !in left } + optional.filter { it.pkg in extra }
    val returned = plan?.returned.orEmpty()
    val off = plan?.off.orEmpty()
    val ready = shell == TvShell.State.Ready

    val items = ArrayList<Item>()
    when {
        ready -> Unit
        shell == TvShell.State.Asking -> items += Item(
            "link", "Waiting for your answer",
            "Android is asking whether to allow debugging. Tick Always allow, then choose Allow",
        )
        listening == false -> {
            val dev = Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
            items += if (dev) {
                Item("link", "Switch on debugging", "In developer options, turn on USB debugging, then come back here", "Open") {
                    open(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                }
            } else {
                Item("link", "Switch on developer options", "In About, press the build number seven times. Then turn on USB debugging and come back", "Open") {
                    open(context, Settings.ACTION_DEVICE_INFO_SETTINGS)
                }
            }
        }
        else -> items += Item(
            "link", "Connect to this TV",
            if (shell == TvShell.State.Refused) "It was not allowed. Try again, tick Always allow and choose Allow"
            else "Android asks once whether to allow it. Tick Always allow, then choose Allow",
            "Connect",
        ) {
            scope.launch {
                TvShell.connect(context)
                reload()
            }
        }
    }
    busy?.let { items += Item("busy", it, "This takes a moment") }
    note?.let { items += Item("note", it, warn = warn) }
    if (ready && busy == null) {
        if (trial != null) {
            val minutes = ((trial.deadline - now).coerceAtLeast(0) / 60_000) + 1
            items += Item(
                "keep", "Keep it this way",
                "Does everything still work? Then keep it. Otherwise the TV puts it all back by itself",
                "$minutes min left",
            ) { act("Keeping it") { Cleanup.keep(context); if (trial.packages.size == 1) "1 app stays off" else "${trial.packages.size} apps stay off" } }
            items += Item("back", "Put them back", if (trial.packages.size == 1) "Turns the app on again now" else "Turns the ${trial.packages.size} apps on again now") {
                act("Putting them back") { Cleanup.undo(context, trial.packages)?.let { "!$it" } ?: "Everything is back on" }
            }
        } else if (chosen.isNotEmpty()) {
            items += Item(
                "apply", if (chosen.size == 1) "Turn off 1 app" else "Turn off ${chosen.size} apps",
                "On trial for 10 minutes. Nothing is deleted, and the TV puts them back by itself unless you keep it",
            ) {
                val run = CleanupPlan(chosen, off, returned)
                act("Turning them off") { Cleanup.apply(context, run)?.let { "!$it" } }
            }
        }
        if (trial == null && returned.isNotEmpty()) {
            items += Item(
                "accept", "Leave the returned apps on",
                (if (returned.size == 1) "1 app that was off is on again" else "${returned.size} apps that were off are on again") + ". An update of the TV does that",
            ) {
                plan?.let { Cleanup.acceptReturned(context, it) }
                scope.launch { reload() }
            }
        }
        items += Item(
            "grants", "Finish setup",
            "The mic button, installing apps, the screensaver and tracker blocking",
        ) {
            act("Finishing setup") {
                val (held, of) = Cleanup.grants(context)
                if (held == of) "Setup is complete" else "!$held of $of steps worked. The rest is not possible on this TV"
            }
        }
    }
    if (ready && busy == null && trial == null && listed > 0) {
        items += Item("undo", "Put everything back", "Turns on again every app tv-freedom has turned off", "$listed off") {
            act("Putting everything back") { Cleanup.undo(context)?.let { "!$it" } ?: "Everything tv-freedom turned off is back on" }
        }
    }
    val top = items.toList()
    items.clear()
    if (trial == null && steps.isNotEmpty()) {
        items += Item("h-steps", "Would be turned off")
        steps.forEach { b ->
            val skip = b.pkg in left
            items += Item(
                "p:" + b.pkg, b.label, b.detail(),
                when {
                    skip -> "Leave on"
                    returned.any { it.pkg == b.pkg } -> "Came back"
                    else -> "Turn off"
                },
            ) { left = if (skip) left - b.pkg else left + b.pkg }
        }
    }
    if (trial == null && optional.isNotEmpty()) {
        items += Item("h-more", "More you can turn off")
        optional.forEach { b ->
            val picked = b.pkg in extra
            items += Item("x:" + b.pkg, b.label, b.detail(), if (picked) "Turn off" else "Leave on") {
                extra = if (picked) extra - b.pkg else extra + b.pkg
            }
        }
    }
    if (off.isNotEmpty() && trial == null) {
        items += Item("h-off", "Already off")
        off.forEach { b ->
            items += Item("o:" + b.pkg, b.label, b.note.ifEmpty { b.pkg }, "Off") {
                if (ready) act("Turning ${b.label} on") { Cleanup.undo(context, listOf(b.pkg))?.let { "!$it" } ?: "${b.label} is on again" }
            }
        }
    }
    if (plan != null && steps.isEmpty() && off.isEmpty() && optional.isEmpty()) {
        items += Item("clean", "Nothing to turn off", "None of the apps the catalog lists are on this TV")
    }

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Clean up this TV",
            detail = "Turns off the preinstalled apps that only watch, advertise or get in the way. Nothing is deleted, and every one of them can be put back.",
            action = "Done",
            onAction = onDone,
        )
        Spacer(Modifier.height(Tokens.Space.M))
        val firstKey = (top + items).firstOrNull { it.onClick != null }?.key
        @Composable
        fun Line(item: Item, modifier: Modifier = Modifier) = ListRow(
            title = item.title,
            detail = item.detail,
            status = item.status,
            warn = item.warn,
            modifier = if (item.key == firstKey) modifier.focusRequester(first) else modifier,
            onClick = item.onClick ?: {},
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.L, bottom = Tokens.Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            // The actions sit in one fixed block, so the list below never jumps when they change.
            item("top") {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) { top.forEach { Line(it) } }
            }
            items(items, key = { it.key }) { item ->
                if (item.onClick == null && item.key.startsWith("h-")) {
                    Text(
                        item.title,
                        style = Tokens.Type.Subhead.style(Tokens.Colors.LabelTertiary),
                        modifier = Modifier.animateItem().padding(top = Tokens.Space.L, bottom = Tokens.Space.Xxs),
                    )
                } else {
                    Line(item, Modifier.animateItem())
                }
            }
        }
    }
}

/** What a package is, and how well tried turning it off is. */
private fun Bloat.detail(): String {
    val what = note.ifEmpty { pkg }
    return if (reports > 0) "$what. Off on $reports owners' TVs" else what
}

private fun open(context: Context, action: String) {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    runCatching { context.startActivity(Intent(action).addFlags(flags)) }
        .recoverCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(flags)) }
}
