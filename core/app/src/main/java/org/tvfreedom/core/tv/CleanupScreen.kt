package org.tvfreedom.core.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Lines
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.pointerInUse
import org.tvfreedom.core.ui.reads
import org.tvfreedom.core.ui.oneLine
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What Settings says next to "Clean up this TV". */
internal fun cleanupSummary(desk: Desk): String {
    val trial = Cleanup.trial
    val can = desk.picked.size
    return when {
        trial != null -> timeLeft(trial.left).let { if (trial.left > 0) "$it left" else it }
        Cleanup.returnedCount > 0 -> "${Cleanup.returnedCount} came back"
        can > 0 -> "$can can go"
        else -> ""
    }
}

/** The pages of the clean-up. [Start] stands for whichever of them fits how things are. */
private enum class Step { Start, Found, Allow, Choose, Review, Trial, Off, Fault, Returned, Notice }

/**
 * Turns the preinstalled apps nobody asked for off, from the sofa. What is
 * found, what may stop, the trial and the way back are worked out in
 * [CleanupView] and done by [Desk]. These pages only show it.
 */
@Composable
fun CleanupScreen(
    onDone: () -> Unit,
    /** Off to Home, to try the TV. */
    onHome: () -> Unit = onDone,
    /** To the page with the three steps that make the TV allow this. */
    onControl: () -> Unit = onDone,
    /** Opens on what is off. */
    off: Boolean = false,
) {
    val context = LocalContext.current
    val desk = remember { CleanupWork.desk(context) }
    val prefs = remember { Prefs.of(context) }
    // The pages the owner went to, one on top of the other.
    val trail = remember { mutableStateListOf<Step>().apply { if (off) add(Step.Off) } }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    var looked by rememberSaveable { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { TvShell.questionClosed() } }
    LaunchedEffect(Unit) {
        desk.look()
        // Allowed before: connecting again asks nothing, so do it straight away.
        if (TvShell.state != TvShell.State.Ready && TvShell.allowedBefore(context) && TvShell.listening()) {
            TvShell.connect(context)
            desk.look()
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    // Told by whoever saw them on again, which can be long before this page looks.
    val ranOut = Cleanup.ranOut
    val before = remember { ranOut }
    LaunchedEffect(ranOut) { if (ranOut != before) desk.look() }

    val plan = desk.plan
    val trial = Cleanup.trial
    val ended = remember(now) { desk.ended }
    val picked = desk.picked
    val offNow = desk.off
    val ready = TvShell.state == TvShell.State.Ready
    // A trial that starts or ends takes over, wherever it was started or ended. So does something in the way.
    LaunchedEffect(trial?.id) { if (trial != null) trail.clear() }
    LaunchedEffect(ended != null) { if (ended != null) trail.clear() }

    val start = when {
        trial != null -> Step.Trial
        ended != null -> Step.Notice
        plan == null -> Step.Found
        plan.returned.isNotEmpty() -> Step.Returned
        picked.isEmpty() -> Step.Notice
        !ready && !looked && !TvShell.allowedBefore(context) -> Step.Allow
        else -> Step.Found
    }
    val asking = TvShell.state == TvShell.State.Asking
    val step = if (desk.notice != null || asking) Step.Notice else trail.lastOrNull() ?: start

    fun back() {
        when {
            desk.notice != null -> desk.seen()
            trail.isNotEmpty() -> trail.removeAt(trail.lastIndex).let { if (off && trail.isEmpty()) onDone() }
            else -> {
                if (ended != null) desk.seen()
                onDone()
            }
        }
    }
    BackHandler { back() }
    fun go(to: Step) {
        if (trail.lastOrNull() != to) trail.add(to)
    }
    fun choose() {
        chosen = chosen ?: picked.map { it.pkg }.toSet()
        go(Step.Choose)
    }

    PageSwitch(step, Modifier.fillMaxSize(), back = { from, to -> to < from }) { shown ->
        when (shown) {
            Step.Found, Step.Start -> Found(plan, picked, desk.said, offNow.isNotEmpty(), ::back, { chosen = null; go(Step.Review) }, ::choose, { go(Step.Off) })
            Step.Allow -> NoticePage(
                Notice("allow", "${apps(picked.size)} can go", "You can look at everything first. Turning apps off needs one step.", "This TV has to allow it, once",
                    "Android lets no app turn others off without your yes. The next page shows the three steps, one at a time.", Way.Steps, Way.Look, Way.NotNow),
                Lines.Link, { if (it == Way.Look) "Look at the ${apps(picked.size)}" else it.label }, ::back,
            ) { way ->
                when (way) {
                    Way.Steps -> onControl()
                    Way.Look -> looked = true
                    else -> onDone()
                }
            }
            Step.Choose -> Choose(plan, chosen.orEmpty(), Cleanup.homeFirst(context).second, { chosen = it }, { go(Step.Review) }, ::back)
            Step.Review -> {
                val ids = chosen ?: picked.map { it.pkg }.toSet()
                val streaming = remember { Cleanup.streamingNames(context) }
                if (plan != null) ReviewPage(review(plan, ids, streaming), desk, { desk.turnOff(chosen) }, ::back)
            }
            Step.Trial -> TrialPage(
                now.let { trial }, plan, prefs.clock24, desk, onHome,
                onKeep = { desk.keep(); trail.clear(); trail.add(Step.Off) },
                onEnd = { desk.endTrial() },
                onDone = ::back,
            )
            Step.Off -> OffPage(desk, trial == null, { go(Step.Fault) }, { trail.clear(); if (off) trail.add(Step.Found); desk.again() }, ::back)
            Step.Fault -> Fault(desk, now, ::back)
            Step.Returned -> Returned(plan?.returned.orEmpty(), desk, now, ::back)
            Step.Notice -> {
                val found = checked(desk.scannedAt, now, prefs.clock24)
                val live = when {
                    asking -> Notice("asking", "Android is asking on this screen", "Only the TV\u2019s own question can allow it.", "Tick \u201CAlways allow from this computer\u201D",
                        "Then choose Allow. The computer it means is this app.", Way.Done)
                    else -> desk.notice ?: ended?.notice(prefs.clock24) ?: nothingLeft(found, offNow.size)
                }
                // The page stays as it was while it leaves.
                val notice = remember { arrayOf(live) }.also { if (step == Step.Notice) it[0] = live }[0]
                val extra = plan?.let { it.optional.isNotEmpty() || it.later.isNotEmpty() } == true
                val ways = if (notice.id != "nothing") notice.ways.toList() else notice.ways.toList() + Way.Scan + (if (extra) listOf(Way.Choose) else emptyList())
                NoticePage(Notice(notice.id, notice.title, notice.line, notice.head, notice.body, *ways.toTypedArray()), sign(notice.id), { it.label }, ::back) { way ->
                    when (way) {
                        Way.Steps -> { desk.seen(); onControl() }
                        Way.Connect, Way.Ask, Way.Reconnect -> desk.notice?.let(desk::again)
                        Way.Again -> if (desk.notice != null) desk.notice?.let(desk::again) else desk.seen()
                        Way.Home -> { desk.seen(); onHome() }
                        Way.WhatIsOff -> go(Step.Off)
                        Way.Scan -> desk.again()
                        Way.Choose -> choose()
                        else -> if (asking) onDone() else back()
                    }
                }
            }
        }
    }
}

private fun sign(id: String) = when (id) {
    "nothing" -> Lines.Check
    "timeup", "restart" -> Lines.Back
    "lost", "notkept" -> Lines.NoWifi
    "stuck", "stopped", "notimer" -> Lines.Question
    else -> Lines.Link
}

private fun sign(kind: Kind) = when (kind) {
    Kind.Recognition -> Lines.Eye
    Kind.Reporting -> Lines.Bars
    Kind.Ads -> Lines.Loud
    Kind.Demos -> Lines.Shop
}

internal fun sign(area: Area) = when (area) {
    Area.Buttons -> Lines.Remote
    Area.Cast -> Lines.Cast
    Area.Voice -> Lines.Mic
    Area.Usb -> Lines.Usb
    Area.Network -> Lines.Wifi
    Area.Picture -> Lines.Tv
    Area.Screensaver -> Lines.Moon
    Area.Home -> Lines.House
    Area.Apps, Area.Other -> Lines.Question
}

private val SIDE = 250.dp

/** Title, a line under it, and the page. [onDone] shows as a button only for a mouse or a finger, which have no Back button. */
@Composable
private fun Frame(title: String, line: String, onDone: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.SafeY, bottom = Tokens.Space.Xl)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Tokens.Type.LargeTitle.style(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (pointerInUse()) TvfButton("Done", onDone)
        }
        Swap(line) { Text(it, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.height(Tokens.Space.M))
        content()
    }
}

/** A card on the left and buttons in a column on the right. */
@Composable
private fun ColumnScope.Sides(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S), content = left)
        Column(Modifier.width(SIDE), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S), content = right)
    }
}

/** A surface for reading. */
@Composable
private fun Card(modifier: Modifier = Modifier, padding: Dp = Tokens.Space.L, center: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.Card)
    Box(modifier.clip(shape).background(Tokens.Colors.FillSubtle), contentAlignment = if (center) Alignment.CenterStart else Alignment.TopStart) {
        Column(Modifier.fillMaxWidth().reads(shape).padding(padding), content = content)
    }
}

/** A sign on a round plate. */
@Composable
private fun Sign(icon: ImageVector, size: Dp = 40.dp) = Box(Modifier.size(size).clip(CircleShape).background(Tokens.Colors.Fill), contentAlignment = Alignment.Center) {
    TvfIcon(icon, Tokens.Colors.Label, size * 0.5f)
}

/** One of the page's own buttons: wide, with the words in the middle. */
@Composable
private fun Press(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(Tokens.Radius.Pill),
        color = Tokens.Colors.Fill,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.04f,
        ring = false,
    ) { active ->
        Box(Modifier.align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S), contentAlignment = Alignment.Center) {
            Text(text, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label).copy(textAlign = TextAlign.Center), maxLines = 2)
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(horizontal = Tokens.Space.Xs, vertical = Tokens.Space.Xxs))

@Composable
private fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Tokens.Colors.Separator))

/** Puts the highlight on the page's first control when the page opens, and again when what had it is gone. */
@Composable
private fun firstOf(vararg again: Any?): FocusRequester {
    val first = remember { FocusRequester() }
    LaunchedEffect(*again) { first.requestWhenReady() }
    return first
}

@Composable
private fun Found(plan: CleanupPlan?, picked: List<Bloat>, said: String?, anyOff: Boolean, onDone: () -> Unit, onReview: () -> Unit, onChoose: () -> Unit, onOff: () -> Unit) {
    val first = firstOf(plan == null)
    if (plan == null) return Frame("Clean up this TV", "Looking at what came with this TV", onDone) { Box(Modifier.size(1.dp).focusRequester(first).focusable()) }
    Frame("${apps(picked.size)} can go", said ?: "${if (picked.size == 1) "It" else "They"} came with this TV. No side effect is known for ${if (picked.size == 1) "it" else "any of them"}.", onDone) {
        Sides({
            Card(Modifier.fillMaxWidth().weight(1f, fill = false), padding = Tokens.Space.M) {
                Kind.entries.map { k -> k to picked.filter { Kind.of(it) == k } }.filter { it.second.isNotEmpty() }.forEachIndexed { i, (kind, list) ->
                    if (i > 0) Rule()
                    Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.Xs, vertical = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
                        Sign(sign(kind))
                        Spacer(Modifier.width(Tokens.Space.M))
                        Column(Modifier.weight(1f)) {
                            Text(kind.does, style = Tokens.Type.Headline.style())
                            Text(named(list.map { it.label }), style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(Tokens.Space.M))
                        Text("${list.size}", style = Tokens.Type.Title2.style())
                    }
                }
            }
            val more = mayStop(plan)
            if (more > 0) Card(Modifier.fillMaxWidth(), padding = Tokens.Space.M) {
                Column(Modifier.padding(horizontal = Tokens.Space.Xs)) {
                    Text("$more more ${if (more == 1) "does" else "do"} something you may use", style = Tokens.Type.Headline.style())
                    Text(if (more == 1) "It stays on, unless you choose it yourself" else "They stay on, unless you choose them yourself", style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary))
                }
            }
        }) {
            Press("See what changes", Modifier.fillMaxWidth().focusRequester(first), onReview)
            Press("Choose myself", Modifier.fillMaxWidth(), onChoose)
            if (anyOff) Press("See what is off", Modifier.fillMaxWidth(), onOff)
            Hint("Nothing is deleted. The TV turns them on again after ten minutes, unless you keep them off.")
        }
    }
}

@Composable
private fun Choose(plan: CleanupPlan?, chosen: Set<String>, whyLater: String, onChange: (Set<String>) -> Unit, onReview: () -> Unit, onBack: () -> Unit) {
    val shelves = remember(plan) { plan?.let(::shelves).orEmpty() }
    var at by remember { mutableStateOf(shelves.firstOrNull()?.id) }
    val shelf = shelves.firstOrNull { it.id == at } ?: shelves.firstOrNull()
    val first = firstOf()
    val list = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val later = plan?.later.orEmpty()
    Frame("Choose what goes off", if (chosen.isEmpty()) "Choose at least one app first" else "Pick a group on the left. Press an app to change it.", onBack) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Column(
                Modifier.width(SIDE).fillMaxHeight().clip(RoundedCornerShape(Tokens.Radius.Card)).background(Tokens.Colors.FillSubtle)
                    .fadeEdges(top = Tokens.Space.Xs, bottom = Tokens.Space.Xs).verticalScroll(rememberScrollState()).padding(Tokens.Space.S),
            ) {
                for (loud in listOf(false, true)) {
                    val part = shelves.filter { it.mayStop == loud }
                    if (part.isEmpty()) continue
                    Text(
                        if (loud) "Something may stop" else "No known side effect", style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary),
                        modifier = Modifier.padding(start = Tokens.Space.S, top = if (loud && part.size < shelves.size) Tokens.Space.S else Tokens.Space.Xxs, bottom = Tokens.Space.Xxs),
                    )
                    part.forEach { s ->
                        FocusSurface(
                            onClick = { at = s.id; scope.launch { list.requestWhenReady() } },
                            modifier = Modifier.fillMaxWidth().then(if (s == shelf) Modifier.focusRequester(first) else Modifier).focusProperties { if (s == shelf) right = list },
                            shape = RoundedCornerShape(Tokens.Radius.Button),
                            color = if (s == shelf) Tokens.Colors.Fill else Color.Transparent,
                            activeColor = Tokens.Colors.Highlight,
                            activeScale = 1.02f,
                            ring = false,
                            onActive = { at = s.id },
                        ) { active ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.S, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(s.title, style = Tokens.Type.Callout.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label), maxLines = 1)
                                Text("${s.apps.size}", style = Tokens.Type.Callout.style(if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary))
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).focusProperties { left = first },
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
                ) {
                    val apps = shelf?.apps.orEmpty()
                    items(apps, key = { it.pkg }) { b ->
                        val waits = b in later
                        val goes = b.pkg in chosen
                        AppRow(b, if (waits) whyLater else b.effect, if (goes) "Goes off" else "Stays on", goes, if (b == apps.first()) Modifier.focusRequester(list) else Modifier) {
                            if (!waits) onChange(if (goes) chosen - b.pkg else chosen + b.pkg)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                    Press("See what changes", Modifier.weight(1f)) { if (chosen.isNotEmpty()) onReview() }
                    Press("Back", Modifier.width(150.dp), onBack)
                }
            }
        }
    }
}

/** One app with a line about it, what may stop, and what a press does or what it is set to. */
@Composable
private fun AppRow(app: Bloat, effect: String, state: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.01f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.M, vertical = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(app.label, style = Tokens.Type.Headline.style(primary), maxLines = oneLine(), overflow = TextOverflow.Ellipsis)
                if (app.note.isNotEmpty()) Text(app.note, style = Tokens.Type.Footnote.style(secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (effect.isNotEmpty()) Text(effect, style = Tokens.Type.Footnote.style(primary), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.M))
            // What goes off is told by the plate as well as by the words.
            val plate = when {
                on && active -> Tokens.Colors.OnHighlight
                on -> Tokens.Colors.Highlight
                else -> Color.Transparent
            }
            val ink = when {
                on && active -> Tokens.Colors.Highlight
                on -> Tokens.Colors.OnHighlight
                else -> primary
            }
            Box(
                Modifier.clip(CircleShape).background(plate).border(1.5.dp, if (on) Color.Transparent else secondary, CircleShape).padding(horizontal = Tokens.Space.M, vertical = 6.dp),
            ) { Text(state, style = Tokens.Type.Subhead.style(ink), maxLines = 1) }
        }
    }
}

@Composable
private fun ReviewPage(r: Review, desk: Desk, onGo: () -> Unit, onBack: () -> Unit) {
    val first = firstOf()
    Frame("Turn off ${apps(r.count)}?", "For ten minutes, to try. Keeping ${if (r.count == 1) "it" else "them"} off is a separate step.", onBack) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Card(Modifier.weight(1f).fillMaxHeight()) {
                Text("Goes off", style = Tokens.Type.Title3.style())
                r.goes.forEach { (group, names) ->
                    Text(group, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.S))
                    Text(names.joinToString(", "), style = Tokens.Type.Callout.style())
                }
            }
            Card(Modifier.weight(1f).fillMaxHeight()) {
                Text("May stop working", style = Tokens.Type.Title3.style())
                r.stops.forEach { s ->
                    Row(Modifier.padding(top = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
                        TvfIcon(sign(s.area), Tokens.Colors.Label, 24.dp)
                        Spacer(Modifier.width(Tokens.Space.S))
                        Column {
                            Text(s.what, style = Tokens.Type.Headline.style())
                            Text("Because of ${listing(s.because)}", style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary))
                        }
                    }
                }
                Text(r.rest, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.S))
                Text("Stays on", style = Tokens.Type.Title3.style(), modifier = Modifier.padding(top = Tokens.Space.L))
                Text(r.stays, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary))
            }
        }
        Spacer(Modifier.height(Tokens.Space.M))
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            Press(if (desk.busy) working(desk) else "Turn off for ten minutes", Modifier.focusRequester(first)) { if (!desk.busy) onGo() }
            if (!desk.busy) Press("Back", onClick = onBack)
        }
    }
}

/** "Turning off 4 of 11". */
internal fun working(desk: Desk): String = desk.doing?.let { if (it == Doing.Keep) it.now else "${it.now} ${desk.done} of ${desk.of}" } ?: "One moment"

@Composable
private fun TrialPage(trial: Trial?, plan: CleanupPlan?, clock24: Boolean, desk: Desk, onTry: () -> Unit, onKeep: () -> Unit, onEnd: () -> Unit, onDone: () -> Unit) {
    val first = firstOf()
    // The page keeps its last numbers while it leaves.
    val kept = remember { arrayOf(trial) }.also { if (trial != null) it[0] = trial }[0] ?: return
    val n = kept.packages.size
    Frame("Does everything still work?", listOfNotNull("${apps(n)} ${if (n == 1) "is" else "are"} off, on trial. Use the TV as you always do.", Cleanup.last?.takeIf { it.refused.isNotEmpty() }?.let { said(it, desk::name) }).last(), onDone) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Card(Modifier.width(SIDE + 30.dp).fillMaxHeight(), center = true) {
                Text("Time left", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                Text(timeLeft(kept.left), style = (if (kept.left < 60_000) Tokens.Type.Title2 else Tokens.Type.LargeTitle).style(), maxLines = 2)
                Spacer(Modifier.height(Tokens.Space.M))
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Tokens.Colors.Fill)) {
                    Box(Modifier.fillMaxWidth((kept.left.toFloat() / CleanupEngine.TRIAL_MS).coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Tokens.Colors.Highlight))
                }
                Spacer(Modifier.height(Tokens.Space.M))
                Text(
                    "At ${hour(kept.deadline, clock24)} the TV turns them on again by itself, unless you keep them off. If the TV restarts, the trial ends too.",
                    style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary),
                )
            }
            Card(Modifier.weight(1f).fillMaxHeight(), center = true) {
                CHECKS.forEachIndexed { i, (icon, text) ->
                    if (i > 0) Rule()
                    Row(Modifier.padding(vertical = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
                        Sign(icon, 36.dp)
                        Spacer(Modifier.width(Tokens.Space.M))
                        Text(text, style = Tokens.Type.Body.style())
                    }
                }
                val stops = remember(plan, kept.id) { expected(plan, kept.packages) }
                if (stops.isNotEmpty()) Text("Expected: ${stops.joinToString(". ")}", style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.S))
            }
        }
        Spacer(Modifier.height(Tokens.Space.M))
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            val busy = desk.busy
            Press(if (busy) working(desk) else "Go and try the TV", Modifier.weight(1f).focusRequester(first)) { if (!busy) onTry() }
            Press("Keep them off", Modifier.weight(1f)) { if (!busy) onKeep() }
            Press("Turn them on again", Modifier.weight(1f)) { if (!busy) onEnd() }
        }
    }
}

/** What to try while the apps are off. The phone shows them as well. */
private val CHECKS = listOf(
    Lines.Play to "Play something. Check the picture and the sound",
    Lines.Remote to "Press Home, Back, volume and the microphone",
    Lines.Plug to "Switch to a box or console, and back",
    Lines.Phone to "Send something from your phone, if you do that",
)

@Composable
private fun OffPage(desk: Desk, free: Boolean, onFault: () -> Unit, onMore: () -> Unit, onBack: () -> Unit) {
    val off = desk.plan?.off.orEmpty()
    val days = offDays(off, desk.since, desk.ours)
    val first = firstOf(off.size, desk.plan == null)
    val mine = desk.off
    val title = when {
        desk.plan == null -> "What is off"
        off.isEmpty() -> "Nothing is off"
        mine.isEmpty() -> NONE_OF_OURS
        else -> "${apps(mine.size)} ${if (mine.size == 1) "is" else "are"} off"
    }
    val line = when {
        desk.busy -> working(desk)
        desk.said != null -> desk.said.orEmpty()
        off.isEmpty() -> "Apps you turn off are listed here with the date"
        else -> "Nothing was deleted. Press an app to turn it on again."
    }
    Frame(title, line, onBack) {
        Sides({
            LazyColumn(Modifier.fillMaxSize().fadeEdges(top = 0.dp, bottom = Tokens.Space.M), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                days.forEach { day ->
                    item("d:" + day.title) { Text(day.title, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(start = Tokens.Space.M, top = Tokens.Space.Xs)) }
                    items(day.apps, key = { it.pkg }) { b ->
                        AppRow(b, "", "Turn on", false, if (b == days.first().apps.first()) Modifier.focusRequester(first) else Modifier) { if (free) desk.back(setOf(b.pkg)) }
                    }
                }
            }
        }) {
            val none = if (off.isEmpty()) Modifier.focusRequester(first) else Modifier
            // Only what tv-freedom turned off can be put back with one press.
            if (mine.isNotEmpty()) {
                Press("Something stopped working", Modifier.fillMaxWidth(), onFault)
                Press("Turn all of them on", Modifier.fillMaxWidth()) { if (free) desk.back() }
            }
            Press("Look for more", Modifier.fillMaxWidth().then(none), onMore)
            if (desk.care) Hint(Cleanup.BEFORE_UNINSTALL)
        }
    }
}

@Composable
private fun Fault(desk: Desk, now: Long, onBack: () -> Unit) {
    val off = desk.off
    var symptom by remember { mutableStateOf(Symptom.entries.first()) }
    val first = firstOf()
    val act = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val likely = suspects(off, symptom)
    Frame("What stopped working?", if (desk.busy) working(desk) else desk.said ?: "A fault can show up days later. This finds the likely app.", onBack) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Column(Modifier.weight(1.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                Symptom.entries.chunked(2).forEach { pair ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                        pair.forEach { s ->
                            FocusSurface(
                                onClick = { symptom = s; scope.launch { act.requestWhenReady() } },
                                modifier = Modifier.weight(1f).fillMaxHeight().then(if (s == Symptom.entries.first()) Modifier.focusRequester(first) else Modifier),
                                shape = RoundedCornerShape(Tokens.Radius.Card),
                                color = if (s == symptom) Tokens.Colors.Fill else Tokens.Colors.FillSubtle,
                                activeColor = Tokens.Colors.Highlight,
                                activeScale = 1.02f,
                                ring = false,
                                onActive = { symptom = s },
                            ) { active ->
                                val ink = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
                                Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
                                    TvfIcon(sign(s.areas.first()), ink, 26.dp)
                                    Spacer(Modifier.width(Tokens.Space.S))
                                    Text(s.title, style = Tokens.Type.Headline.style(ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                Card(Modifier.fillMaxWidth().weight(1f), padding = Tokens.Space.M) {
                    if (likely.isEmpty()) {
                        Text("Nothing we turned off is known for this", style = Tokens.Type.Title3.style())
                        Text(
                            "It can still be one of them. Turn all of them on and try again. If the fault stays, the cause is probably something else.",
                            style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.Xs),
                        )
                    } else {
                        Text("Known for this", style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary))
                        likely.forEach { b ->
                            Text(b.label, style = Tokens.Type.Title3.style(), modifier = Modifier.padding(top = Tokens.Space.Xxs))
                            Text(
                                listOfNotNull(b.effect.takeIf { it.isNotEmpty() }, desk.since[b.pkg]?.let { "Off since ${shortDay(it, now)}" }).joinToString(". ") + ".",
                                style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary),
                            )
                        }
                        Text(
                            "Still not working after this? Turn all of them on and try once more.",
                            style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.M),
                        )
                    }
                }
                if (likely.isNotEmpty()) Press(if (likely.size == 1) "Turn it on again" else "Turn on these ${likely.size}", Modifier.fillMaxWidth().focusRequester(act)) { desk.back(likely.map { it.pkg }.toSet()) }
                Press("Turn all of them on", Modifier.fillMaxWidth().then(if (likely.isEmpty()) Modifier.focusRequester(act) else Modifier)) { desk.back() }
            }
        }
    }
}

@Composable
private fun Returned(list: List<Bloat>, desk: Desk, now: Long, onDone: () -> Unit) {
    val first = firstOf()
    val one = list.size == 1
    Frame("${apps(list.size)} ${if (one) "is" else "are"} on again", "You had turned ${if (one) "it" else "them"} off. An update of the TV can switch ${if (one) "it" else "them"} back on.", onDone) {
        Sides({
            Card(Modifier.fillMaxWidth().weight(1f, fill = false), padding = Tokens.Space.M) {
                list.forEachIndexed { i, b ->
                    if (i > 0) Rule()
                    Row(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.Xs, vertical = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
                        Sign(if (b.areas.isEmpty()) sign(Kind.of(b)) else sign(b.areas.first()))
                        Spacer(Modifier.width(Tokens.Space.M))
                        Column(Modifier.weight(1f)) {
                            Text(b.label, style = Tokens.Type.Headline.style(), maxLines = oneLine(), overflow = TextOverflow.Ellipsis)
                            if (b.note.isNotEmpty()) Text(b.note, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        desk.since[b.pkg]?.let {
                            Spacer(Modifier.width(Tokens.Space.M))
                            Text("Off since ${shortDay(it, now)}", style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary), maxLines = 1)
                        }
                    }
                }
            }
        }) {
            Press(if (desk.busy) working(desk) else "Turn off again", Modifier.fillMaxWidth().focusRequester(first)) { if (!desk.busy) desk.turnOff(list.map { it.pkg }.toSet(), remember = false) }
            Press(if (one) "Leave it on" else "Leave them on", Modifier.fillMaxWidth()) { if (!desk.busy) desk.accept() }
            Hint("Turning them off again is a new trial of ten minutes.")
        }
    }
}

/** For when something is in the way, or over. */
@Composable
private fun NoticePage(notice: Notice, icon: ImageVector, label: (Way) -> String, onDone: () -> Unit, onWay: (Way) -> Unit) {
    val first = firstOf(notice.id)
    Frame(notice.title, notice.line, onDone) {
        Sides({
            Card(Modifier.fillMaxWidth().weight(1f), padding = Tokens.Space.Xl, center = true) {
                Sign(icon, 72.dp)
                Spacer(Modifier.height(Tokens.Space.L))
                Text(notice.head, style = Tokens.Type.Title2.style())
                Text(notice.body, style = Tokens.Type.Body.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.Xs))
            }
        }) {
            notice.ways.forEachIndexed { i, way -> Press(label(way), Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { onWay(way) } }
        }
    }
}
