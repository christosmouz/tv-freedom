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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupScreen
import org.tvfreedom.core.tv.CleanupWork
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.tv.apps
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.style

/** Whole minutes left of a trial, see [Cleanup.minutes]. */
fun minutesLeft(deadline: Long, now: Long = System.currentTimeMillis()) = Cleanup.minutes(deadline - now)

/** The preinstalled apps nobody asked for, turned off as a trial. The full page in Settings has every choice. */
@Composable
fun PrivacyPage(progress: Progress, onControl: () -> Unit, onNext: () -> Unit, onBack: () -> Unit, more: List<Action>) {
    val context = LocalContext.current
    // Shared with a phone that is setting the TV up.
    val desk = remember { CleanupWork.desk(context) }
    val plan = desk.plan
    val busy = desk.busy
    val problem = desk.notice
    var list by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val ready = TvShell.state == TvShell.State.Ready
    val trial = Cleanup.trial

    LaunchedEffect(list) {
        desk.look()
        // Allowed before: connecting again asks nothing on most TVs.
        if (!ready && TvShell.allowedBefore(context) && TvShell.listening()) {
            TvShell.connect(context)
            // How the TV answered can decide what may go.
            desk.look()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            now = System.currentTimeMillis()
            // Time ran out: the TV has put everything back by itself.
            if (Cleanup.trial?.let { it.left <= 0 } == true) desk.look()
        }
    }
    if (list) {
        CleanupScreen(onDone = { list = false }, onControl = onControl)
        return
    }

    val steps = desk.picked
    val canBlock = Trackers.allowed(context)
    val blocking = Trackers.blocking(context)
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
                Action("Keep it now") { desk.keep() },
                Action("Put them back") { desk.endTrial() },
            )
            plan != null && steps.isEmpty() && canBlock && !blocking && !Trackers.busy ->
                listOf(Action("Block ads and trackers") { Trackers.next(context) }, next, back)
            plan == null -> listOf(next, back)
            steps.isEmpty() -> listOf(next, Action("Scan again") { desk.again() }, back)
            lockDownPage != null -> listOf(Action("Lock down this TV") { lockDownPage.invoke(context) }, all, skip, back)
            !ready -> listOf(Action(if (TvShell.allowedBefore(context)) "Connect" else "Take control first", onControl), skip, back)
            else -> listOf(
                Action("Turn off ${apps(steps.size)}") { desk.turnOff() },
                all, skip, back,
            )
        } + (if (trial == null && !busy) more else emptyList()),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            val off = desk.off.size
            val homeLater = remember(plan) { Cleanup.homeLater(context, plan) }
            when {
                problem != null -> StateLine(false, problem.title, problem.body)
                trial != null -> StateLine(
                    true, "${apps(trial.packages.size)} off, on trial",
                    // Read each time [now] moves on.
                    listOfNotNull(
                        now.let { Cleanup.minutes(trial.left) }.let { if (it > 0) "$it min left. Keep it here, on the last page, or in Settings, What watches you" else "Time is up. The apps are going back on" },
                        Cleanup.last?.refusal,
                    ).joinToString(". "),
                    strong = true,
                )
                plan == null -> StateLine(false, "Looking at what came with this TV", "")
                steps.isEmpty() -> StateLine(true, "Nothing left to turn off", listOfNotNull(if (off > 0) "${apps(off)} already off" else "Every app on this TV was checked", homeLater).joinToString(". "))
                else -> {
                    StateLine(
                        false, "${apps(steps.size)} can go",
                        steps.take(NAMED).joinToString(", ") { it.label } + if (steps.size > NAMED) " and ${steps.size - NAMED} more" else "",
                        strong = true,
                    )
                    if (!ready && TvShell.allowedBefore(context)) StateLine(false, "Connect first", "The link to this TV is closed. Android may ask you to allow it again")
                    else if (!ready) StateLine(false, "One step comes first", "Android lets nobody turn these off until you have done \u201CTake control of this TV\u201D")
                    else StateLine(false, "It is a ten minute trial", listOfNotNull("The apps come back by themselves unless you keep the change", homeLater).joinToString(". "))
                }
            }
            if (canBlock && !busy) {
                FocusSurface(
                    onClick = { Trackers.next(context) },
                    modifier = Modifier.fillMaxWidth().height(64.dp.forText),
                    color = Tokens.Colors.FillSubtle,
                    activeColor = Tokens.Colors.Highlight,
                    activeScale = 1.02f,
                    ring = false,
                ) { active ->
                    val ink = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
                    val quiet = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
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
