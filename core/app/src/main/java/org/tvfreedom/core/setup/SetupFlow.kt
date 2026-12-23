package org.tvfreedom.core.setup

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.BigClock
import org.tvfreedom.core.home.CheckBadge
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.clockText
import org.tvfreedom.core.home.greeting
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.remote.RemoteServer
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.DisplayStyle
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Look
import org.tvfreedom.core.ui.LookImage
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/**
 * First-run setup, one question a page. Every page can be passed with one
 * press or left with Back, each choice is saved as it is made, and the last
 * page says what is on and what was left for later. It can be run again from
 * Settings, where it starts from what is already chosen.
 */
@Composable
fun SetupFlow(prefs: Prefs, apps: List<TvApp>, onDone: () -> Unit) {
    val steps = setupSteps(prefs.uses)
    var step by remember { mutableStateOf(prefs.setupStep.takeIf { it in steps } ?: SetupStep.Uses) }
    // Set while the owner took a side trip to an earlier or later page: where it ends.
    var returnTo by remember { mutableStateOf<SetupStep?>(null) }

    fun go(to: SetupStep) {
        step = to
        prefs.setupStep = to
    }
    fun trip(to: SetupStep) {
        returnTo = step
        go(to)
    }
    fun next() {
        val end = returnTo
        returnTo = null
        go(end ?: setupSteps(prefs.uses).first { it > step })
    }
    fun back() {
        val end = returnTo
        returnTo = null
        go(end ?: steps.lastOrNull { it < step } ?: SetupStep.Welcome)
    }
    BackHandler(enabled = step != SetupStep.Welcome, onBack = ::back)
    // Run again from Settings, Back on the first page leaves everything as it was.
    BackHandler(enabled = step == SetupStep.Welcome && prefs.setUpBefore, onBack = onDone)

    Backdrop(Looks.byId(prefs.look)) {
        PageSwitch(step, Modifier.fillMaxSize(), back = { from, to -> to < from }) { s ->
            val progress = Progress(steps.indexOf(s).coerceAtLeast(0), steps.size)
            when (s) {
                SetupStep.Welcome -> Welcome(progress, prefs.setUpBefore, ::next, { go(SetupStep.Done) }, onDone)
                SetupStep.You -> YouPage(progress, prefs, apps, ::next, ::back)
                SetupStep.Control -> ControlPage(progress, ::next, ::back, connect = returnTo == SetupStep.Privacy)
                SetupStep.Phone -> PhonePage(progress, ::next, ::back)
                SetupStep.Uses -> UsesPage(progress, prefs, ::next, ::back)
                SetupStep.Apps -> AppsPage(progress, prefs, apps, ::next, ::back)
                SetupStep.Server -> ServerPage(progress, apps, ::next, ::back)
                SetupStep.Privacy -> PrivacyPage(progress, { trip(SetupStep.Control) }, ::next, ::back)
                SetupStep.Done -> DonePage(progress, prefs, apps, ::trip, onDone, ::back)
            }
        }
    }
}

@Composable
private fun Welcome(progress: Progress, again: Boolean, next: () -> Unit, skip: () -> Unit, leave: () -> Unit) {
    SetupPage(
        progress,
        title = if (again) "Set up again" else "Make this TV yours",
        body = if (again) "Everything you chose is still here. Change what you like and pass the rest."
        else "Your apps on the home screen, no ads, and you decide what this TV does.",
        actions = listOf(
            Action("Start", next),
            if (again) Action("Leave setup", leave) else Action("Skip setup", skip),
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            StateLine(true, "Only what you chose", "Your apps, the time and the weather. No sponsored rows")
            StateLine(true, "It stays on this TV", "No account and no tracking")
            StateLine(true, "Every page can be skipped", "Nothing has to be decided now. All of it is in Settings later")
        }
    }
}

/** The owner's name, the look and the clock, with a small live Home beside them. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun YouPage(progress: Progress, prefs: Prefs, apps: List<TvApp>, next: () -> Unit, back: () -> Unit) {
    var name by remember { mutableStateOf(prefs.name) }
    val keyboard = LocalSoftwareKeyboardController.current
    val look = remember { FocusRequester() }
    val clock = remember { FocusRequester() }
    var choosing by remember { mutableStateOf(0) }
    LaunchedEffect(choosing) { if (choosing > 0) look.requestWhenReady() }
    val now by rememberNow()
    SetupPage(
        progress,
        title = "How should it look?",
        body = "This is your home screen. Keep it like this, or change it.",
        actions = listOf(Action("Keep this look", next), Action("Change it") { choosing++ }, Action("Back", back)),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xxl)) {
            Column(Modifier.width(400.dp)) {
                TvfTextField(
                    name,
                    {
                        name = it.take(Prefs.MAX_NAME)
                        prefs.updateName(name)
                    },
                    "Your name, if you like",
                    onDone = {
                        keyboard?.hide()
                        choosing++
                    },
                    Modifier.width(400.dp),
                )
                Spacer(Modifier.height(Tokens.Space.M))
                // Coming in from above or below lands on the look in use, so passing by changes nothing.
                Row(
                    Modifier.fillMaxWidth().focusProperties { enter = { look } }.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S),
                ) {
                    Looks.all.forEach { l ->
                        LookOption(l, prefs.look == l.id, { prefs.updateLook(l.id) }, Modifier.weight(1f), if (l.id == prefs.look) look else null)
                    }
                }
                Spacer(Modifier.height(Tokens.Space.M))
                Row(
                    Modifier.focusProperties { enter = { clock } }.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S),
                ) {
                    listOf(false, true).forEach { h24 ->
                        val on = prefs.clock24 == h24
                        ClockOption(clockText(now, h24), on, { prefs.updateClock24(h24) }, if (on) Modifier.weight(1f).focusRequester(clock) else Modifier.weight(1f))
                    }
                }
            }
            Preview(prefs, name.trim(), apps, Modifier.weight(1f))
        }
    }
}

/** A look, applied as soon as the highlight is on it. */
@Composable
private fun LookOption(look: Look, selected: Boolean, onPick: () -> Unit, modifier: Modifier, requester: FocusRequester?) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FocusSurface(
            onClick = onPick,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 11f).then(if (requester != null) Modifier.focusRequester(requester) else Modifier),
            shape = RoundedCornerShape(Tokens.Radius.Tile),
            color = look.base,
            lift = true,
            activeScale = 1.08f,
            onActive = onPick,
        ) {
            LookImage(look, Modifier.fillMaxSize())
            if (selected) CheckBadge()
        }
        Text(
            look.name,
            style = Tokens.Type.Subhead.style(if (selected) Tokens.Colors.Label else Tokens.Colors.LabelSecondary),
            maxLines = 1,
            modifier = Modifier.padding(top = Tokens.Space.Xs),
        )
    }
}

@Composable
private fun ClockOption(sample: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    FocusSurface(onClick = onClick, modifier = modifier.height(56.dp), activeScale = 1.04f) {
        Text(sample, style = Tokens.Type.Title3.style(), modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = Tokens.Space.L))
        if (selected) CheckBadge()
    }
}

/** Home in small: the owner's look, name, clock and own apps. */
@Composable
private fun Preview(prefs: Prefs, name: String, apps: List<TvApp>, modifier: Modifier) {
    val now by rememberNow()
    val shown = remember(apps, prefs.favorites) {
        val picked = prefs.favorites.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        (picked + firstFavorites(SetupApps.got, tvApps(apps)).mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }).distinct().take(4)
    }
    val shape = RoundedCornerShape(Tokens.Radius.Card)
    Box(modifier.aspectRatio(16f / 9f).clip(shape).border(2.dp, Tokens.Colors.LabelTertiary, shape)) {
        LookImage(Looks.byId(prefs.look), Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp)) {
            Text(greeting(now, name), style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BigClock(now, prefs.clock24, DisplayStyle.copy(fontSize = 42.sp, letterSpacing = (-1.2).sp))
            Text(SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now), style = Tokens.Type.Caption.style(Tokens.Colors.LabelSecondary), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                shown.forEach { app ->
                    Box(Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))) { SmallTile(app) }
                }
                repeat(4 - shown.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** An app's own artwork, as on Home, with no words of its own. */
@Composable
private fun SmallTile(app: TvApp) {
    val brand = app.brand
    val banner = app.banner
    val icon = app.icon
    when {
        brand != null -> Box(Modifier.fillMaxSize().background(brand.background), contentAlignment = Alignment.Center) {
            TvfIcon(brand.mark, brand.markColor, 16.dp)
        }
        banner != null -> Image(banner, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else -> Box(Modifier.fillMaxSize().background(lerp(app.tint, Color.Black, 0.5f)), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.fillMaxHeight(0.55f).aspectRatio(1f))
        }
    }
}

@Composable
private fun UsesPage(progress: Progress, prefs: Prefs, next: () -> Unit, back: () -> Unit) {
    val first = remember { FocusRequester() }
    var choosing by remember { mutableStateOf(0) }
    LaunchedEffect(choosing) { if (choosing > 0) first.requestWhenReady() }
    SetupPage(
        progress,
        title = "What do you watch and use?",
        body = "This only decides which apps the next page suggests. Nothing else changes.",
        actions = listOf(Action("Continue", next), Action("Choose myself") { choosing++ }, Action("Back", back)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Use.entries.chunked(4).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
                    row.forEachIndexed { c, use ->
                        FocusSurface(
                            onClick = { prefs.updateUses(if (use in prefs.uses) prefs.uses - use else prefs.uses + use) },
                            modifier = Modifier.weight(1f).height(124.dp).then(if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier),
                            color = if (use in prefs.uses) Tokens.Colors.Fill else Tokens.Colors.FillSubtle,
                            activeColor = Tokens.Colors.Label,
                            activeScale = 1.05f,
                            ring = false,
                        ) { active ->
                            Column(Modifier.fillMaxSize().padding(Tokens.Space.M)) {
                                Row {
                                    Text(
                                        use.title,
                                        style = Tokens.Type.Headline.style(if (active) Tokens.Colors.Bg else Tokens.Colors.Label),
                                        maxLines = 2,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Tick(use in prefs.uses, dark = active)
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    use.detail,
                                    style = Tokens.Type.Subhead.style(if (active) Tokens.Colors.Bg.copy(alpha = 0.7f) else Tokens.Colors.LabelSecondary),
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What is on, what was left, and where to find it later. A press on a line goes to its page. */
@Composable
private fun DonePage(progress: Progress, prefs: Prefs, apps: List<TvApp>, open: (SetupStep) -> Unit, done: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(readSetupStatus(context)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            status = readSetupStatus(context)
            now = System.currentTimeMillis()
            delay(1_500)
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { status = readSetupStatus(context) }
    val trial = Cleanup.trial
    val anyOff by produceState(false, trial) {
        value = withContext(Dispatchers.Default) { Cleanup.look(context)?.off.orEmpty().isNotEmpty() }
    }
    SetupPage(
        progress,
        title = if (prefs.name.isBlank()) "Your TV is ready" else "Ready, ${prefs.name}",
        body = "Anything not ticked can wait. All of it is in Settings, behind the gear on your home screen.",
        actions = listOf(Action("Go to my home screen", done), Action("Back", back)),
    ) {
        val paired = RemoteServer.paired
        val coming = SetupApps.queue.size
        val real = apps.count { it.input == null }
        val lines = listOf<@Composable (Modifier) -> Unit>(
            {
                DoneLine(it, status.isHome, "Home button", if (status.isHome) "Opens this screen" else "Later: Tools, Control of this TV") { open(SetupStep.Control) }
            },
            {
                val on = status.isAssistant && status.micGranted
                DoneLine(it, on, "Microphone button", if (on) "Opens the voice panel" else if (status.isAssistant) "Press to allow the microphone" else "Later: Tools, Control of this TV") {
                    if (status.isAssistant && !on) askMic.launch(Manifest.permission.RECORD_AUDIO) else open(SetupStep.Control)
                }
            },
            {
                DoneLine(it, paired > 0, "Phone remote", if (paired > 0) (if (paired == 1) "1 phone paired" else "$paired phones paired") else "Later: Tools, Phone remote") { open(SetupStep.Phone) }
            },
            {
                DoneLine(it, real > 0, "Apps", if (coming > 0) "$coming still installing. That goes on by itself" else "$real here. More in Apps, Get apps") {
                    open(if (SetupStep.Apps in setupSteps(prefs.uses)) SetupStep.Apps else SetupStep.Uses)
                }
            },
            {
                DoneLine(
                    it, trial != null || anyOff, "Privacy",
                    if (trial != null) "On trial, ${minutesLeft(trial.deadline, now)} min left. Press to keep it" else if (anyOff) "Some apps are off. More in Privacy" else "Later: Privacy, Clean up this TV",
                ) { open(SetupStep.Privacy) }
            },
            {
                DoneLine(it, true, "Look and clock", "${Looks.byId(prefs.look).name}, ${if (prefs.clock24) "24-hour" else "12-hour"} clock") { open(SetupStep.You) }
            },
        )
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            lines.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) { row.forEach { it(Modifier.weight(1f)) } }
            }
        }
    }
}

@Composable
private fun DoneLine(modifier: Modifier, on: Boolean, title: String, detail: String, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(76.dp),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.03f,
        ring = false,
    ) { active ->
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
            Tick(on, dark = active)
            Spacer(Modifier.width(Tokens.Space.M))
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.Bg else Tokens.Colors.Label), maxLines = 1)
                Text(
                    detail,
                    style = Tokens.Type.Callout.style(if (active) Tokens.Colors.Bg.copy(alpha = 0.7f) else Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
