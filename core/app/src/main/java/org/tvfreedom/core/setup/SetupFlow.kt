package org.tvfreedom.core.setup

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.BigClock
import org.tvfreedom.core.home.CheckBadge
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.greeting
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.remote.PairingCode
import org.tvfreedom.core.remote.RemoteServer
import org.tvfreedom.core.settings.NameLine
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.DisplayStyle
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Look
import org.tvfreedom.core.ui.LookImage
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageColors
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Pages
import org.tvfreedom.core.ui.QrCode
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.ui.veilOf

/**
 * First-run setup, one question a page, from the TV's remote or from a phone.
 * Every page can be passed with one press or left with Back, and each choice
 * is saved as it is made. It can be run again from Settings, where it starts
 * from what is already chosen.
 */
@Composable
fun SetupFlow(prefs: Prefs, apps: List<TvApp>, onDone: () -> Unit) {
    val context = LocalContext.current
    val done by rememberUpdatedState(onDone)
    val way = remember { SetupWay(readSetupStatus(context).all, prefs.setupStep, { prefs.setupStep = it }, { done() }) }
    DisposableEffect(way) {
        val host = SetupSession.Host(context, prefs, way)
        SetupSession.open(host)
        onDispose { SetupSession.close(host) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) SetupSession.inFront = true else if (event == Lifecycle.Event.ON_STOP) SetupSession.inFront = false
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }
    val step = way.step
    LaunchedEffect(step) { SetupSession.asked = null }

    fun next() = way.next(Lead.Tv)
    fun back() = way.back(Lead.Tv)
    BackHandler(enabled = step != SetupStep.Welcome, onBack = ::back)
    // Run again from Settings, Back on the first page leaves everything as it was.
    BackHandler(enabled = step == SetupStep.Welcome && prefs.setUpBefore, onBack = onDone)
    // A phone that is here already needs no square to scan.
    val scan = if (rememberPhoneIsHere()) emptyList() else listOf(Action("Use your phone") { way.trip(SetupStep.Phone) })

    // Whoever presses a button on the TV's own remote gets the TV's own controls back.
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { way.lead = Lead.Tv; false }) {
        // While a phone picks the look, the TV shows Home as it will be: nothing lies over it then.
        val home = step == SetupStep.Look && way.lead == Lead.Phone
        Backdrop(Looks.byId(prefs.look), veil = veilOf(if (home) null else Pages.Color)) {
            PageColors(if (home) null else Pages.Color) {
                PageSwitch(step, Modifier.fillMaxSize(), back = { from, to -> to < from }) { s ->
                    val at = way.questions.indexOf(s)
                    val progress = Progress(if (at < 0) way.questions.size else at, way.questions.size)
                    when (s) {
                        SetupStep.Welcome -> Welcome(prefs.setUpBefore, ::next, onDone)
                        SetupStep.Phone -> PhonePage(::back)
                        SetupStep.Look -> LookPage(progress, prefs, apps, way.lead == Lead.Phone, ::next, ::back, scan)
                        SetupStep.Control -> ControlPage(progress, ::next, ::back, connect = way.returnTo == SetupStep.Privacy, more = scan)
                        SetupStep.Apps -> AppsPage(progress, apps, ::next, ::back, scan)
                        SetupStep.Privacy -> PrivacyPage(progress, { way.trip(SetupStep.Control) }, ::next, ::back, scan)
                        SetupStep.Done -> DonePage(progress, prefs, apps, way::trip, onDone, ::back)
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberPhoneIsHere(): Boolean {
    var here by remember { mutableStateOf(SetupSession.phoneIsHere(System.currentTimeMillis())) }
    LaunchedEffect(Unit) {
        while (true) {
            here = SetupSession.phoneIsHere(System.currentTimeMillis())
            delay(1_000)
        }
    }
    return here
}

/** Two ways in: the square for a phone, and one press for the TV's own remote. */
@Composable
private fun Welcome(again: Boolean, next: () -> Unit, leave: () -> Unit) {
    val context = LocalContext.current
    val url = rememberRemoteAddress()
    var on by remember { mutableStateOf(RemoteServer.enabled(context)) }
    // Right after a start the network takes a moment. Nothing is said about it until it is clear that there is none.
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(5_000); late = true }
    PairingCode(on)
    val primary = remember { FocusRequester() }
    LaunchedEffect(Unit) { primary.requestWhenReady() }
    val ready = on && url != null && RemoteServer.running
    val sentence = when {
        !on -> "Set up this TV from your phone, or here."
        !ready && late -> "Connect the TV to your Wi-Fi to set it up from your phone."
        else -> "Point your phone's camera at the square and set up this TV from there."
    }
    Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Tokens.Space.Xxl)) {
            Text("Hello", style = DisplayStyle.copy(fontSize = 84.sp, letterSpacing = (-3.6).sp), maxLines = 1)
            Spacer(Modifier.height(Tokens.Space.M))
            Text(sentence, style = Tokens.Type.Title3.style().copy(fontSize = 23.sp, lineHeight = 33.sp, fontWeight = FontWeight.Normal))
            Spacer(Modifier.height(Tokens.Space.L))
            TvfButton("Use the TV's remote instead", next, Modifier.focusRequester(primary))
            if (!on || (!ready && late)) {
                Spacer(Modifier.height(Tokens.Space.S))
                if (!on) TvfButton("Use your phone", { turnOnRemote(context); on = true })
                else TvfButton("Connect to Wi-Fi", { runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } })
            }
            if (again) {
                Spacer(Modifier.height(Tokens.Space.S))
                TvfButton("Leave setup", leave)
            }
        }
        Box(Modifier.size(340.dp)) {
            if (ready) QrCode(RemoteServer.scanLink(url.orEmpty()), Modifier.fillMaxSize(), radius = 34.dp)
        }
    }
}

/** The look, one press each. While a phone does the choosing the TV shows what it will be like instead: Home, full size. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LookPage(progress: Progress, prefs: Prefs, apps: List<TvApp>, phone: Boolean, next: () -> Unit, back: () -> Unit, more: List<Action>) {
    Swap(phone, Modifier.fillMaxSize()) { watching ->
        if (watching) {
            // Something has to be there for the TV's remote to press on. The page takes over at the first press.
            val here = remember { FocusRequester() }
            LaunchedEffect(Unit) { here.requestWhenReady() }
            HomeToCome(prefs, apps, Modifier.fillMaxSize().focusRequester(here).focusable())
            return@Swap
        }
        val look = remember { FocusRequester() }
        val name = remember { FocusRequester() }
        SetupPage(
            progress,
            title = "Pick a look",
            body = "The TV changes as you go along.",
            actions = listOf(Action("Continue", next), Action("Back", back)) + more,
        ) {
            Spacer(Modifier.weight(1f))
            // Coming in from above or below lands on the look in use, so passing by changes nothing.
            Row(
                Modifier.fillMaxWidth().focusProperties { enter = { look } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
            ) {
                Looks.all.forEach { l ->
                    LookOption(l, prefs.look == l.id, { prefs.updateLook(l.id) }, Modifier.weight(1f), if (l.id == prefs.look) look else null)
                }
            }
            Spacer(Modifier.weight(1f))
            // For the greeting on Home. Nobody has to give one.
            Box(Modifier.width(440.dp)) { NameLine(prefs, name, empty = "If you like") }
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
            style = Tokens.Type.Headline.style(if (selected) Tokens.Colors.Label else Tokens.Colors.LabelSecondary),
            maxLines = 1,
            modifier = Modifier.padding(top = Tokens.Space.S),
        )
    }
}

/** Home as it will be, with the owner's own apps. */
@Composable
private fun HomeToCome(prefs: Prefs, apps: List<TvApp>, modifier: Modifier) {
    val now by rememberNow()
    val shown = remember(apps, prefs.favorites) {
        val picked = prefs.favorites.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        (picked + firstFavorites(SetupApps.got, tvApps(apps)).mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }).distinct().take(4)
    }
    Column(modifier.padding(horizontal = Tokens.Space.SafeX).padding(top = 84.dp, bottom = 64.dp)) {
        Text(greeting(now, prefs.name), style = Tokens.Type.Title3.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BigClock(now, prefs.clock24, DisplayStyle.copy(fontSize = 104.sp, letterSpacing = (-4).sp))
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            shown.forEach { app ->
                Box(Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(Tokens.Radius.Card))) { SmallTile(app) }
            }
            repeat(4 - shown.size) { Spacer(Modifier.weight(1f)) }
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
            TvfIcon(brand.mark, brand.markColor, 44.dp)
        }
        banner != null -> Image(banner, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else -> Box(Modifier.fillMaxSize().background(lerp(app.tint, Color.Black, 0.5f)), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.fillMaxHeight(0.55f).aspectRatio(1f))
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
        value = withContext(Dispatchers.Default) { Cleanup.anyOff(context) }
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
                DoneLine(it, status.isHome, "Home button", if (status.isHome) "Opens this screen" else "Later: This TV, Control of this TV") { open(SetupStep.Control) }
            },
            {
                val on = status.isAssistant && status.micGranted
                DoneLine(it, on, "Microphone button", if (on) "Opens the voice panel" else if (status.isAssistant) "Press to allow the microphone" else "Later: This TV, Control of this TV") {
                    if (status.isAssistant && !on) askMic.launch(Manifest.permission.RECORD_AUDIO) else open(SetupStep.Control)
                }
            },
            {
                DoneLine(it, paired > 0, "Phone remote", if (paired > 0) (if (paired == 1) "1 phone paired" else "$paired phones paired") else "Press to scan the square") { open(SetupStep.Phone) }
            },
            {
                DoneLine(it, real > 0, "Apps", if (coming > 0) "$coming still installing. That goes on by itself" else "$real here. More in Your apps, Get apps") {
                    open(SetupStep.Apps)
                }
            },
            {
                DoneLine(
                    it, trial != null || anyOff, "Privacy",
                    if (trial != null) "On trial, ${minutesLeft(trial.deadline, now)} min left. Press to keep it" else if (anyOff) "Some apps are off" else "Later: What watches you, Clean up",
                ) { open(SetupStep.Privacy) }
            },
            {
                DoneLine(it, true, "Look and clock", "${Looks.byId(prefs.look).name}, ${if (prefs.clock24) "24-hour" else "12-hour"} clock") { open(SetupStep.Look) }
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
        modifier = modifier.height(76.dp.forText),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.03f,
        ring = false,
    ) { active ->
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
            Tick(on, dark = active)
            Spacer(Modifier.width(Tokens.Space.M))
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label), maxLines = 1)
                Text(
                    detail,
                    style = Tokens.Type.Callout.style(if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
