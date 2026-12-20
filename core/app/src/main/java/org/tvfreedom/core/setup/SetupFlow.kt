package org.tvfreedom.core.setup

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.AppTile
import org.tvfreedom.core.home.CheckBadge
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.clockText
import org.tvfreedom.core.home.greeting
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Look
import org.tvfreedom.core.ui.LookImage
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.pointerInUse
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What is true on this TV right now. Read by the activity, shown on the last step. */
data class SetupStatus(
    val isHome: Boolean = false,
    val isAssistant: Boolean = false,
    val micGranted: Boolean = false,
)

private const val STEPS = 6

/**
 * First-run setup: who you are, how the clock reads, which apps come first,
 * and an honest readout of what is and is not switched on yet. Every step can
 * be skipped, and the whole flow can be run again from the home menu.
 */
@Composable
fun SetupFlow(
    prefs: Prefs,
    apps: List<TvApp>,
    status: SetupStatus,
    resumes: Int,
    onRequestMic: () -> Unit,
    onTimeZone: () -> Unit,
    onSwitchedOn: () -> Unit,
    onDone: () -> Unit,
) {
    var step by remember { mutableStateOf(prefs.setupStep.coerceIn(0, STEPS - 1)) }
    var forward by remember { mutableStateOf(true) }
    val go = { to: Int -> step = to.coerceIn(0, STEPS - 1); prefs.setupStep = step }
    val next = { forward = true; go(step + 1) }
    val back = { forward = false; go(step - 1) }
    BackHandler(enabled = step > 0, onBack = back)

    Backdrop(Looks.byId(prefs.look)) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val dir = if (forward) 1 else -1
                (fadeIn(ease(Tokens.Motion.StandardMs)) + slideInHorizontally(ease(Tokens.Motion.StandardMs)) { dir * it / 12 }) togetherWith
                    fadeOut(ease(Tokens.Motion.FastMs))
            },
            label = "setup",
        ) { s ->
            when (s) {
                0 -> Welcome(next)
                1 -> NameStep(prefs, next, back)
                2 -> LookStep(prefs, next, back)
                3 -> ClockStep(prefs, resumes, onTimeZone, next, back)
                4 -> FavoritesStep(prefs, apps, next, back)
                else -> FinishStep(status, onRequestMic, onSwitchedOn, onDone, back)
            }
        }
    }
}

@Composable
private fun Welcome(next: () -> Unit) {
    val first = rememberInitialFocus()
    Step(
        index = 0,
        title = "Welcome home",
        body = "This is your TV's new home screen. Setting it up takes about a minute.",
        actions = { TvfButton("Get started", next, Modifier.focusRequester(first)) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Promise("No ads", "No sponsored rows and no recommendations you did not ask for.")
            Promise("All your apps", "Phone apps show up next to TV apps, with no workarounds.")
            Promise("Voice on your terms", "It listens only after you press the button, and stops when you stop talking. It answers through an assistant you choose.")
        }
    }
}

@Composable
private fun Promise(title: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(Tokens.Colors.Fill),
            contentAlignment = Alignment.Center,
        ) {
            TvfIcon(Icons.Rounded.Check, Tokens.Colors.Label, 16.dp)
        }
        Spacer(Modifier.width(Tokens.Space.M))
        Column {
            Text(title, style = Tokens.Type.Headline.style())
            Text(detail, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
        }
    }
}

@Composable
private fun NameStep(prefs: Prefs, next: () -> Unit, back: () -> Unit) {
    val first = rememberInitialFocus(textField = true)
    var text by remember { mutableStateOf(prefs.name) }
    val now by rememberNow()
    val save = { prefs.updateName(text); next() }
    Step(
        index = 1,
        title = "What should we call you?",
        body = "Used for the greeting on your home screen. It stays on this TV.",
        actions = {
            TvfButton("Back", back)
            TvfButton(if (text.isBlank()) "Skip" else "Continue", save)
        },
    ) {
        NameField(text, { text = it.take(Prefs.MAX_NAME) }, onDone = save, Modifier.focusRequester(first))
        Spacer(Modifier.height(Tokens.Space.L))
        Text(greeting(now, text.trim()), style = Tokens.Type.Title2.style(Tokens.Colors.LabelSecondary))
    }
}

@Composable
private fun NameField(value: String, onChange: (String) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    TvfTextField(value, onChange, "Your name", onDone, modifier)
}

@Composable
private fun LookStep(prefs: Prefs, next: () -> Unit, back: () -> Unit) {
    val first = rememberInitialFocus()
    Step(
        index = 2,
        title = "Choose a look",
        body = "Move across to try each one. The whole screen changes as you go.",
        actions = {
            TvfButton("Back", back)
            TvfButton("Continue", next)
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Looks.all.forEach { look ->
                LookOption(
                    look = look,
                    selected = prefs.look == look.id,
                    onPick = { prefs.updateLook(look.id) },
                    modifier = if (look.id == prefs.look) Modifier.weight(1f).focusRequester(first) else Modifier.weight(1f),
                )
            }
        }
    }
}

/** A small, exact preview of a look. Focusing it applies it; no extra press needed. */
@Composable
private fun LookOption(look: Look, selected: Boolean, onPick: () -> Unit, modifier: Modifier) {
    Column(modifier) {
        FocusSurface(
            onClick = onPick,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f),
            color = look.base,
            lift = true,
            activeScale = 1.06f,
            onActive = onPick,
        ) {
            LookImage(look, Modifier.fillMaxSize())
            if (selected) CheckBadge()
        }
        Text(
            look.name,
            style = Tokens.Type.Subhead.style(if (selected) Tokens.Colors.Label else Tokens.Colors.LabelSecondary),
            modifier = Modifier.padding(top = Tokens.Space.S, start = Tokens.Space.Xxs),
        )
    }
}

@Composable
private fun ClockStep(prefs: Prefs, resumes: Int, onTimeZone: () -> Unit, next: () -> Unit, back: () -> Unit) {
    val first = rememberInitialFocus()
    val now by rememberNow()
    // The zone can change while the owner is in TV settings; read it again on return.
    val zone = remember(resumes) { TimeZone.getDefault() }
    Step(
        index = 3,
        title = "How should the clock read?",
        body = "Pick a style. The time itself comes from your TV's time zone.",
        actions = {
            TvfButton("Back", back)
            TvfButton("Continue", next)
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.L)) {
            ClockOption("12-hour", clockText(now, false), !prefs.clock24, { prefs.updateClock24(false) }, Modifier.focusRequester(first))
            ClockOption("24-hour", clockText(now, true), prefs.clock24, { prefs.updateClock24(true) })
        }
        Spacer(Modifier.height(Tokens.Space.Xl))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Time zone", style = Tokens.Type.Caption.style(Tokens.Colors.LabelTertiary))
                Text(zoneLabel(zone, now), style = Tokens.Type.Headline.style())
            }
            Spacer(Modifier.width(Tokens.Space.L))
            TvfButton("Change", onTimeZone)
        }
    }
}

@Composable
private fun ClockOption(label: String, sample: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.size(width = 220.dp, height = 116.dp),
        activeScale = 1.06f,
    ) {
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = Tokens.Space.L)) {
            Text(sample, style = Tokens.Type.Title1.style())
            Text(label, style = Tokens.Type.Subhead.style(Tokens.Colors.LabelSecondary))
        }
        if (selected) CheckBadge()
    }
}

private fun zoneLabel(zone: TimeZone, now: Date): String {
    val city = zone.id.substringAfterLast('/').replace('_', ' ')
    val offset = zone.getDisplayName(zone.inDaylightTime(now), TimeZone.SHORT)
    return "$city ($offset)"
}

@Composable
private fun FavoritesStep(prefs: Prefs, apps: List<TvApp>, next: () -> Unit, back: () -> Unit) {
    // First visit: suggest the TV apps. After that, show what was saved.
    var selected by remember(apps.isNotEmpty()) {
        mutableStateOf(
            if (prefs.favoritesChosen) prefs.favorites
            else apps.filter { it.isTvApp && it.input == null }.take(6).map { it.packageName },
        )
    }
    Step(
        index = 4,
        title = "Pick your favorites",
        body = "These sit in the top row of your home screen. Everything else stays one row below.",
        padContent = false,
        actions = {
            TvfButton("Back", back)
            TvfButton("Continue", { prefs.updateFavorites(selected); next() })
        },
    ) {
        FavoritesPicker(
            apps = apps,
            selected = selected,
            onToggle = { app ->
                selected = if (app.packageName in selected) selected - app.packageName else selected + app.packageName
            },
            modifier = Modifier.weight(1f),
            focusFirst = true,
        )
    }
}

/** Grid of every app; pressing one adds it to or removes it from the favorites. */
@Composable
fun FavoritesPicker(
    apps: List<TvApp>,
    selected: List<String>,
    onToggle: (TvApp) -> Unit,
    modifier: Modifier = Modifier,
    focusFirst: Boolean = true,
) {
    val first = remember { FocusRequester() }
    LazyVerticalGrid(
        columns = GridCells.Fixed(5),
        modifier = modifier.fillMaxWidth().fadeEdges(top = Tokens.Space.M, bottom = Tokens.Space.L),
        contentPadding = PaddingValues(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
    ) {
        itemsIndexed(apps, key = { _, a -> a.packageName }) { i, app ->
            AppTile(
                app = app,
                focusRequester = if (i == 0) first else null,
                onClick = { onToggle(app) },
                badge = { if (app.packageName in selected) CheckBadge() },
            )
        }
    }
    LaunchedEffect(apps.isNotEmpty()) {
        if (focusFirst && apps.isNotEmpty()) first.requestWhenReady()
    }
}

@Composable
private fun FinishStep(status: SetupStatus, onRequestMic: () -> Unit, onSwitchedOn: () -> Unit, onDone: () -> Unit, back: () -> Unit) {
    val first = rememberInitialFocus()
    // Decided once, so the row stays to say how it went.
    val offerSwitchOn = remember { !(status.isHome && status.isAssistant) }
    Step(
        index = 5,
        title = "Almost there",
        body = "Here is what is switched on right now.",
        actions = {
            TvfButton("Back", back)
            TvfButton("Go to home screen", onDone, Modifier.focusRequester(first))
        },
    ) {
        Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            Check(
                ok = status.isHome,
                title = "Home screen",
                detail = if (status.isHome) "The Home button on your remote opens this screen."
                else "Another home screen is still in charge.",
            )
            Check(
                ok = status.isAssistant,
                title = "Mic button",
                detail = if (status.isAssistant) "The mic button on your remote opens the voice panel."
                else "Still wired to the TV's built-in assistant.",
            )
            Check(
                ok = status.micGranted,
                title = "Microphone",
                detail = if (status.micGranted) "Allowed. Only used after you press the mic button."
                else "Needed for voice. Only used after you press the mic button.",
                action = if (status.micGranted) null else ("Allow" to onRequestMic),
            )
            if (offerSwitchOn) SwitchOn(onSwitchedOn)
        }
    }
}

/**
 * Does from the TV what `tvf setup` does from a computer: links to the TV's own
 * debugging service, which the owner switches on and allows once, and hands
 * the Home button and the mic button to this app.
 */
@Composable
private fun SwitchOn(onSwitchedOn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shell = TvShell.state
    var listening by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    // Until there is a link, keep looking whether debugging has been switched on.
    LaunchedEffect(shell) {
        while (TvShell.state != TvShell.State.Ready) {
            listening = TvShell.listening()
            delay(2_000)
        }
    }
    val go: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    if (TvShell.connect(context) == TvShell.State.Ready) {
                        val (held, of) = Cleanup.grants(context)
                        result = (held == of) to
                            if (held == of) "Done. Nothing else is needed" else "$held of $of steps worked. The rest is not possible on this TV"
                        onSwitchedOn()
                    }
                } finally {
                    busy = false
                }
            }
        }
    }
    val done = result
    val title = "Switch it on from this TV"
    when {
        done != null -> Check(done.first, "Switched on from this TV", done.second)
        shell == TvShell.State.Asking -> Check(false, "Waiting for your answer", "Android is asking whether to allow debugging. Tick Always allow, then choose Allow")
        busy -> Check(false, "Switching it on", "This takes a moment")
        listening == false -> {
            val dev = Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
            Check(
                false, title,
                if (dev) "In developer options, turn on USB debugging, then come back here"
                else "In About, press the build number seven times. Then turn on USB debugging and come back",
                "Open" to {
                    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    val action = if (dev) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS
                    runCatching { context.startActivity(Intent(action).addFlags(flags)) }
                        .recoverCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(flags)) }
                    Unit
                },
            )
        }
        else -> Check(
            false, title,
            if (shell == TvShell.State.Refused) "It was not allowed. Try again, tick Always allow and choose Allow"
            else "No computer needed. Android asks once whether to allow it. Tick Always allow, then choose Allow",
            "Switch on" to go,
        )
    }
}

@Composable
private fun Check(ok: Boolean, title: String, detail: String, action: Pair<String, () -> Unit>? = null) {
    val shape = RoundedCornerShape(Tokens.Radius.Card)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Tokens.Colors.FillSubtle)
            .padding(horizontal = Tokens.Space.M, vertical = Tokens.Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (ok) Tokens.Colors.Protected else Tokens.Colors.Warning.copy(alpha = 0.18f))
                .border(2.dp, if (ok) Tokens.Colors.Protected else Tokens.Colors.Warning, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (ok) TvfIcon(Icons.Rounded.Check, Tokens.Colors.Bg, 16.dp)
        }
        Spacer(Modifier.width(Tokens.Space.M))
        Column(Modifier.weight(1f)) {
            Text(title, style = Tokens.Type.Headline.style())
            Text(detail, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary))
        }
        if (action != null) {
            Spacer(Modifier.width(Tokens.Space.M))
            TvfButton(action.first, action.second)
        }
    }
}

/** Shared page layout: progress, title, explanation, the step's controls, then actions. */
@Composable
private fun Step(
    index: Int,
    title: String,
    body: String,
    padContent: Boolean = true,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val side = Modifier.padding(horizontal = Tokens.Space.SafeX)
    Column(Modifier.fillMaxSize().padding(vertical = Tokens.Space.SafeY)) {
        Dots(index, side)
        Spacer(Modifier.height(Tokens.Space.L))
        Text(title, style = Tokens.Type.LargeTitle.style(), modifier = side)
        Spacer(Modifier.height(Tokens.Space.Xs))
        Text(body, style = Tokens.Type.Body.style(Tokens.Colors.LabelSecondary), modifier = side.widthIn(max = 680.dp))
        Spacer(Modifier.height(Tokens.Space.L))
        Column(Modifier.weight(1f).then(if (padContent) side else Modifier), content = content)
        Spacer(Modifier.height(Tokens.Space.M))
        Row(side, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S), content = actions)
    }
}

@Composable
private fun Dots(index: Int, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xs), verticalAlignment = Alignment.CenterVertically) {
        repeat(STEPS) { i ->
            val width by animateDpAsState(if (i == index) 24.dp else 6.dp, ease(Tokens.Motion.StandardMs), label = "dot")
            Box(
                Modifier
                    .size(width = width, height = 6.dp)
                    .clip(CircleShape)
                    .background(if (i <= index) Tokens.Colors.Label else Tokens.Colors.LabelTertiary.copy(alpha = 0.5f)),
            )
        }
    }
}

/** Puts focus on a step's main control as soon as the step appears. */
@Composable
private fun rememberInitialFocus(textField: Boolean = false): FocusRequester {
    val requester = remember { FocusRequester() }
    // With a mouse, a text field waits to be clicked: see pointerInUse.
    val wait = textField && pointerInUse()
    LaunchedEffect(Unit) { if (!wait) requester.requestWhenReady() }
    return requester
}
