package org.tvfreedom.core.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupPlan
import org.tvfreedom.core.tv.CleanupScreen
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.style

private fun apps(n: Int) = if (n == 1) "1 app" else "$n apps"

/** Whole minutes left of a trial, never less than one. */
fun minutesLeft(deadline: Long, now: Long = System.currentTimeMillis()) = ((deadline - now).coerceAtLeast(0) / 60_000) + 1

/** The preinstalled apps nobody asked for, turned off as a trial. The full page in Settings has every choice. */
@Composable
fun PrivacyPage(progress: Progress, onControl: () -> Unit, onNext: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<CleanupPlan?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var list by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val ready = TvShell.state == TvShell.State.Ready
    val trial = Cleanup.trial

    suspend fun look() { plan = withContext(Dispatchers.Default) { Cleanup.look(context) } }

    LaunchedEffect(list) {
        look()
        // Allowed before: connecting again asks nothing on most TVs.
        if (!ready && TvShell.allowedBefore(context) && TvShell.listening()) TvShell.connect(context)
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            now = System.currentTimeMillis()
            // Time ran out: the TV has put everything back by itself.
            if (Cleanup.trial?.let { now >= it.deadline } == true) look()
        }
    }
    if (list) {
        CleanupScreen { list = false }
        return
    }

    fun act(block: suspend () -> String?) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                problem = block()
                look()
            } finally {
                busy = false
            }
        }
    }

    val steps = plan?.steps.orEmpty()
    val canBlock = Trackers.allowed(context)
    val blocking = Trackers.current(context).host.isNotEmpty()
    val next = Action("Continue", onNext)
    val skip = Action("Not now", onNext)
    val back = Action("Back", onBack)
    val all = Action("Choose myself") { list = true }
    SetupPage(
        progress,
        title = "Stop the TV from watching you",
        body = when {
            trial != null -> "Try the TV for a few minutes. If you do not keep the change, the TV undoes it by itself."
            else -> "Many TVs come with apps that advertise and report what you watch. This turns them off. Nothing is deleted, and it can all be undone."
        },
        actions = when {
            busy -> listOf(Action("One moment") {})
            trial != null -> listOf(
                next,
                Action("Keep it now") { act { Cleanup.keep(context); null } },
                Action("Put them back") { act { Cleanup.undo(context, trial.packages) } },
            )
            plan != null && steps.isEmpty() && canBlock && !blocking && !Trackers.busy ->
                listOf(Action("Block ads and trackers") { Trackers.next(context) }, next, back)
            plan == null || steps.isEmpty() -> listOf(next, back)
            lockDownPage != null -> listOf(Action("Lock down this TV") { lockDownPage.invoke(context) }, all, skip, back)
            !ready -> listOf(Action(if (TvShell.allowedBefore(context)) "Connect" else "Take control first", onControl), skip, back)
            else -> listOf(
                Action("Turn off ${apps(steps.size)}") { act { Cleanup.apply(context, CleanupPlan(steps, plan?.off.orEmpty(), plan?.returned.orEmpty())) } },
                all, skip, back,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            val off = plan?.off.orEmpty().size
            when {
                problem != null -> StateLine(false, "That did not work", problem.orEmpty())
                trial != null -> StateLine(
                    true, "${apps(trial.packages.size)} off, on trial",
                    "${minutesLeft(trial.deadline, now)} min left. Keep it here, on the last page, or in Settings, Privacy.",
                    strong = true,
                )
                plan == null -> StateLine(false, "Looking at what came with this TV", "")
                steps.isEmpty() -> StateLine(true, "Nothing left to turn off", if (off > 0) "${apps(off)} already off" else "This TV has none of the apps on our list")
                else -> {
                    StateLine(
                        false, "${apps(steps.size)} can go",
                        steps.take(NAMED).joinToString(", ") { it.label } + if (steps.size > NAMED) " and ${steps.size - NAMED} more" else "",
                        strong = true,
                    )
                    if (!ready && TvShell.allowedBefore(context)) StateLine(false, "Connect first", "The link to this TV is closed. Android may ask you to allow it again")
                    else if (!ready) StateLine(false, "One step comes first", "Android lets nobody turn these off until you have done \u201CTake control of this TV\u201D")
                    else StateLine(false, "It is a ten minute trial", "The apps come back by themselves unless you keep the change")
                }
            }
            if (canBlock && !busy) {
                FocusSurface(
                    onClick = { Trackers.next(context) },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    color = Tokens.Colors.FillSubtle,
                    activeColor = Tokens.Colors.Label,
                    activeScale = 1.02f,
                    ring = false,
                ) { active ->
                    val ink = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
                    val quiet = if (active) Tokens.Colors.Bg.copy(alpha = 0.7f) else Tokens.Colors.LabelSecondary
                    Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalAlignment = Alignment.CenterVertically) {
                        Tick(!Trackers.busy && blocking, dark = active)
                        Spacer(Modifier.width(Tokens.Space.M))
                        Column(Modifier.weight(1f)) {
                            Text("Block ads and trackers", style = Tokens.Type.Headline.style(ink), maxLines = 1)
                            Text("In every app. Known ad and tracking addresses stop working", style = Tokens.Type.Callout.style(quiet), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(Trackers.summary(context).removeSuffix(" DNS"), style = Tokens.Type.Callout.style(quiet), maxLines = 1)
                    }
                }
            }
        }
    }
}

private const val NAMED = 5
