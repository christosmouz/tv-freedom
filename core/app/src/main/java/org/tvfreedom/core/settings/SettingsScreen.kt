package org.tvfreedom.core.settings

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.BuildConfig
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.remote.remoteSummary
import org.tvfreedom.core.setup.controlSummary
import org.tvfreedom.core.setup.readSetupStatus
import org.tvfreedom.core.shield.CutOff
import org.tvfreedom.core.speed.SpeedTest
import org.tvfreedom.core.store.updatesSummary
import org.tvfreedom.core.tv.TvCare
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupWork
import org.tvfreedom.core.tv.Lockdown
import org.tvfreedom.core.tv.LockdownActivity
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.cleanupSummary
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.LookImage
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.Opens
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.voice.Assistant
import org.tvfreedom.core.weather.Weather
import org.tvfreedom.core.weather.degrees

/** The few headings on the left of Settings, the same five as on a phone. [first] is the option Right leads to. */
enum class Section(val title: String, internal val first: String) {
    Appearance("Appearance", "look"), Apps("Your apps", "store"), Watching("What watches you", "cleanup"), Tv("This TV", "restart"), Phones("Phones and server", "remote")
}

/** The full screens a settings row can open. */
enum class Open(val section: Section, val row: String) {
    Store(Section.Apps, "store"), YourApps(Section.Apps, "yours"), Updates(Section.Apps, "updates"),
    CutOff(Section.Watching, "cutoff"), Cleanup(Section.Watching, "cleanup"), Off(Section.Watching, "off"),
    Weather(Section.Appearance, "weather"), Screensaver(Section.Appearance, "screensaver"),
    Speed(Section.Tv, "speed"), Buttons(Section.Tv, "buttons"), Control(Section.Tv, "control"), Report(Section.Tv, "report"),
    Remote(Section.Phones, "remote"), Assistant(Section.Phones, "assistant"), Services(Section.Phones, "services"), Server(Section.Phones, "server"),
}

/** Where the owner was in Settings, so coming back from a page lands on the same row. */
@Stable
class SettingsPlace {
    var section by mutableStateOf(Section.Appearance)
    var row by mutableStateOf<String?>(null)
}

/** VPN apps that Settings offers to open, in order of preference. */
internal val VPN_APPS = listOf("com.wireguard.android", "com.zaneschepke.wireguardautotunnel")

private val RAIL_WIDTH = 248.dp
private val RAIL_ROW = 44.dp
private val ROW_HEIGHT = 64.dp

/**
 * Every setting on one screen. The headings on the left never change; the
 * right side shows the options under the highlighted heading. A row either
 * changes its value on the spot or opens the one page that belongs to it.
 */
@Composable
fun SettingsScreen(
    place: SettingsPlace,
    apps: List<TvApp>,
    prefs: Prefs,
    onOpen: (Open) -> Unit,
    onLaunch: (TvApp) -> Unit,
    onSystemSettings: () -> Unit,
    onRunSetup: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val rail = remember { Section.entries.associateWith { FocusRequester() } }
    val rows = remember { HashMap<String, FocusRequester>() }
    var inPane by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Back steps out of the options first, then out of Settings.
    BackHandler {
        if (inPane) scope.launch { rail.getValue(place.section).requestWhenReady() } else onDone()
    }
    // Arriving: the heading, or the row a page was opened from.
    LaunchedEffect(Unit) {
        (place.row?.let { rows[it] } ?: rail.getValue(place.section)).requestWhenReady()
    }

    // True while some other app is the TV's VPN.
    val vpnOn by produceState(false) {
        while (true) {
            value = CutOff.otherVpn(context)
            delay(3_000)
        }
    }

    val assistant = remember {
        Assistant.load(context)
        Assistant.ready
    }
    val status = remember { readSetupStatus(context) }
    val choices = remember { Choices.of(context) }
    val desk = remember { CleanupWork.desk(context) }
    LaunchedEffect(Unit) { if (desk.plan == null) desk.look() }
    var refusedClear by remember { mutableStateOf("") }
    // For the time left of a trial.
    val now by rememberNow()

    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        Column(
            Modifier.width(RAIL_WIDTH + Tokens.Space.SafeX).fillMaxHeight().padding(start = Tokens.Space.SafeX),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("Settings", style = Tokens.Type.LargeTitle.style(), maxLines = 1)
            Spacer(Modifier.height(Tokens.Space.L))
            Section.entries.forEach { s ->
                RailRow(
                    title = s.title,
                    current = s == place.section,
                    // Right goes to the first option, not to the one that happens to stand beside the heading.
                    modifier = Modifier.focusRequester(rail.getValue(s)).focusProperties {
                        if (s == place.section) right = rows[s.first] ?: FocusRequester.Default
                    },
                    onActive = { place.section = s },
                    // A click or a tap shows the section by itself: with a pointer nothing
                    // holds the highlight, so there is no highlight to move.
                    onClick = {
                        place.section = s
                        scope.launch { rows[s.first]?.requestWhenReady() }
                    },
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                "tv-freedom ${BuildConfig.VERSION_NAME}",
                style = Tokens.Type.Footnote.style(Tokens.Colors.LabelTertiary),
                modifier = Modifier.padding(bottom = Tokens.Space.L),
            )
        }
        Spacer(Modifier.width(Tokens.Space.M))
        PageSwitch(
            place.section,
            Modifier.weight(1f).fillMaxHeight().onFocusChanged { inPane = it.hasFocus },
            back = { from, to -> to < from },
        ) { section ->
            // Left always returns to this section's heading, never to a neighbour's.
            val back = rail.getValue(section)
            @Composable
            fun Line(key: String, title: String, value: String = "", detail: String = "", opens: Boolean = false, warn: Boolean = false, onClick: () -> Unit) {
                SettingRow(
                    title = title,
                    value = value,
                    detail = detail,
                    opens = opens,
                    warn = warn,
                    modifier = Modifier
                        .focusRequester(rows.getOrPut(key) { FocusRequester() })
                        .focusProperties { left = back },
                    onActive = { place.row = key },
                    onClick = onClick,
                )
            }
            Column(
                Modifier
                    .fillMaxSize()
                    // Rows scroll away below Done, not behind it.
                    .padding(top = Tokens.Space.Xxl.forText)
                    .fadeEdges(top = Tokens.Space.S)
                    .verticalScroll(rememberScrollState())
                    // Room on the left for the highlighted row to grow into.
                    .padding(start = Tokens.Space.M, top = Tokens.Space.S, end = Tokens.Space.SafeX, bottom = Tokens.Space.Xxl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                /** A choice whose values fit on the row: a press goes on to the next one. */
                @Composable
                fun Pick(choice: Choice, detail: String = choice.detail) = Line(choice.id, choice.title, value = choice.label, detail = detail, onClick = choice::next)
                when (section) {
                    Section.Appearance -> {
                        LookRow(
                            choices.look,
                            Modifier.focusRequester(rows.getOrPut("look") { FocusRequester() }).focusProperties { left = back },
                            onActive = { place.row = "look" },
                        )
                        Pick(choices.pages)
                        Pick(choices.text)
                        Pick(choices.columns)
                        Pick(choices.clock)
                        Pick(choices.glow)
                        Pick(choices.greeting)
                        NameLine(prefs, rows.getOrPut("name") { FocusRequester() }, back) { place.row = "name" }
                        val town = choices.town
                        val report = Weather.report
                        Line(
                            "weather", "Weather",
                            value = when {
                                town == null -> "Off"
                                report != null -> "${town.name}, ${degrees(report.temp, prefs.fahrenheit)}"
                                else -> town.name
                            },
                            opens = true,
                        ) { onOpen(Open.Weather) }
                        if (town != null) Pick(choices.units)
                        Line("screensaver", choices.screensaver.title, value = choices.screensaver.label, opens = true) { onOpen(Open.Screensaver) }
                    }
                    Section.Apps -> {
                        val favorites = apps.count { it.packageName in prefs.favorites }
                        val hidden = apps.count { it.packageName in prefs.hidden }
                        Line("store", "Get apps", detail = "One press installs. Search every app made for a TV", opens = true) { onOpen(Open.Store) }
                        Line(
                            "yours", "Your apps",
                            value = listOfNotNull(
                                favorites.takeIf { it > 0 }?.let { if (it == 1) "1 favorite" else "$it favorites" },
                                hidden.takeIf { it > 0 }?.let { "$it hidden" },
                            ).joinToString(", "),
                            detail = "Pick favorites, hide or uninstall", opens = true,
                        ) { onOpen(Open.YourApps) }
                        Line("updates", "Updates", value = updatesSummary(), detail = "For the apps you got here", opens = true) { onOpen(Open.Updates) }
                    }
                    Section.Watching -> {
                        Line("cleanup", "Clean up this TV", value = now.let { cleanupSummary(desk) }, detail = "Turn off apps that report on you or show ads", opens = true) { onOpen(Open.Cleanup) }
                        val off = desk.off.size
                        Line("off", "What is off", value = if (desk.plan == null) "" else if (off == 0) "None" else "$off off", detail = "Turn one on again, or find a fault", opens = true) { onOpen(Open.Off) }
                        val canBlock = Trackers.allowed(context)
                        Line(
                            "trackers", "Block ads and trackers", value = Trackers.summary(context),
                            detail = "Known ad and tracking addresses", opens = !canBlock,
                        ) { if (canBlock) Trackers.next(context) else onOpen(Open.Control) }
                        val recognition = remember { Lockdown.recognitionPage(context) }
                        if (recognition != null) Line("watch", "What you watch", value = "Look there", detail = "The TV\u2019s own switch for viewing data", opens = true, warn = true) {
                            runCatching { context.startActivity(recognition.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        Line(
                            "cutoff", "Cut off apps",
                            value = if (prefs.cutOff.isEmpty()) "None" else "${prefs.cutOff.size} cut off",
                            detail = "No internet at all for the apps you pick", opens = true,
                        ) { onOpen(Open.CutOff) }
                        Line("lockdown", "Lock down this TV", detail = "See everything that watches and reports, and close it", opens = true) { LockdownActivity.open(context) }
                    }
                    Section.Tv -> {
                        var sure by remember { mutableStateOf(false) }
                        var refused by remember { mutableStateOf("") }
                        Line(
                            "restart", "Restart the TV", value = if (TvCare.restarting) "Restarting" else "",
                            detail = when {
                                refused.isNotEmpty() -> refused
                                sure -> "Press again. Whatever is playing stops" + if (Cleanup.trial != null) ". The trial ends too, and the apps turn on again" else ""
                                else -> TvCare.sinceStart()
                            },
                        ) {
                            if (sure) refused = TvCare.restart(context).orEmpty()
                            sure = !sure
                        }
                        Line(
                            "clear", "Clear temporary files", value = if (TvCare.clearing) "Clearing" else TvCare.cleared,
                            detail = refusedClear.ifEmpty { "Your apps and sign-ins stay" },
                        ) { refusedClear = TvCare.clear(context).orEmpty() }
                        Line(
                            "speed", "Speed test",
                            value = SpeedTest.down?.let { "%.0f Mbps down".format(it) }.orEmpty(),
                            detail = "How fast the TV\u2019s internet is", opens = true,
                        ) { onOpen(Open.Speed) }
                        Line("buttons", "Buttons on the remote", detail = "Choose what the extra buttons open", opens = true) { onOpen(Open.Buttons) }
                        Line("control", "Control of this TV", value = controlSummary(status), detail = "Lets tv-freedom use the Home button and turn apps off", opens = true) { onOpen(Open.Control) }
                        Line("system", "Android\u2019s own settings", detail = "Network, sound, picture and everything else", opens = true, onClick = onSystemSettings)
                        Line("report", "What\u2019s on this TV", detail = "A list of what came with it, for a phone or computer", opens = true) { onOpen(Open.Report) }
                        Line("setup", "Run setup again", detail = "Starts from what you have chosen. Nothing is lost", opens = true, onClick = onRunSetup)
                    }
                    // Says what is set up, never where: no names or addresses of the owner's servers.
                    Section.Phones -> {
                        Line("remote", "Phone remote", value = remoteSummary(), detail = "Buttons, a keyboard and your apps on a phone", opens = true) { onOpen(Open.Remote) }
                        Line(
                            "assistant", "Your assistant", value = if (assistant) "Connected" else "Not connected",
                            detail = "An AI agent behind the mic button", opens = true,
                        ) { onOpen(Open.Assistant) }
                        Line("services", "Your services", detail = "Open things you host yourself", opens = true) { onOpen(Open.Services) }
                        Line("server", "Apps for your server", detail = "Jellyfin, Plex, Immich, Home Assistant and more", opens = true) { onOpen(Open.Server) }
                        val vpn = VPN_APPS.firstNotNullOfOrNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
                        Line(
                            "vpn", vpn?.label ?: "WireGuard",
                            value = when {
                                vpnOn -> "Connected"
                                vpn != null -> "Not connected"
                                else -> "Get it"
                            },
                            detail = "A private line to your home", opens = true,
                        ) { if (vpn != null) onLaunch(vpn) else onOpen(Open.Server) }
                    }
                }
            }
        }
    }
        // The way back for a mouse or touch, which has no Back button. Same place as on every other page.
        TvfButton("Done", onDone, Modifier.align(Alignment.TopEnd).padding(top = Tokens.Space.SafeY + Tokens.Space.Xs, end = Tokens.Space.SafeX))
    }
}

/** A heading on the left. It stays marked while the highlight is among its options. */
@Composable
private fun RailRow(title: String, current: Boolean, modifier: Modifier, onActive: () -> Unit, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.width(RAIL_WIDTH).heightIn(min = RAIL_ROW.forText),
        shape = RoundedCornerShape(Tokens.Radius.Button),
        color = if (current) Tokens.Colors.Fill else Color.Transparent,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.03f,
        ring = false,
        onActive = onActive,
    ) { active ->
        Box(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.M, vertical = Tokens.Space.Xs), contentAlignment = Alignment.CenterStart) {
            Text(title, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label), maxLines = 1)
        }
    }
}

/** One option: what it is on the left, what it is set to on the right. */
@Composable
private fun SettingRow(title: String, value: String, detail: String, opens: Boolean, modifier: Modifier, onActive: () -> Unit, warn: Boolean = false, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT.forText),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
        onActive = onActive,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
        val quiet = if (warn && !active) Tokens.Colors.Warning else secondary
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail.isNotEmpty()) {
                    Text(detail, style = Tokens.Type.Callout.style(secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(Tokens.Space.L))
            // The value fades over to its new self when a press changes it.
            Swap(value, contentAlignment = Alignment.CenterEnd) { Text(it, style = Tokens.Type.Callout.style(quiet), maxLines = 1) }
            if (opens) {
                Spacer(Modifier.width(Tokens.Space.Xs))
                Opens(quiet)
            }
        }
    }
}

/** The backgrounds, each as a small picture of itself, with a line around the chosen one. A press goes on to the next. */
@Composable
private fun LookRow(choice: Choice, modifier: Modifier, onActive: () -> Unit) {
    FocusSurface(
        onClick = choice::next,
        modifier = modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT.forText),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
        onActive = onActive,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(choice.title, style = Tokens.Type.Headline.style(primary), maxLines = 1)
                Swap(choice.label) { Text(it, style = Tokens.Type.Callout.style(secondary), maxLines = 1) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                choice.options.forEach { o ->
                    val shape = RoundedCornerShape(SWATCH_RADIUS + 3.dp)
                    Box(Modifier.border(2.dp, if (o.id == choice.now) primary else Color.Transparent, shape).padding(4.dp)) {
                        LookImage(Looks.byId(o.id), Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(SWATCH_RADIUS)))
                    }
                }
            }
        }
    }
}

private val SWATCH_RADIUS = 6.dp

/** Which of the two the owner's name is shown in. Both are there while the highlight goes from one to the other. */
private enum class NameIs { Row, Opening, Field, Closing }

/**
 * The owner's name. A press swaps the row for a text field; the keyboard's Done saves it.
 *
 * The one that has the highlight only goes once the other one has it. Otherwise
 * the highlight is lost, Android puts it on the first thing on the screen, and
 * that is another section of Settings.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NameLine(prefs: Prefs, requester: FocusRequester, back: FocusRequester = FocusRequester.Default, empty: String = "Not set", onActive: () -> Unit = {}) {
    var shows by remember { mutableStateOf(NameIs.Row) }
    var draft by remember { mutableStateOf(prefs.name) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    fun save(stay: Boolean = true) {
        if (shows != NameIs.Field && shows != NameIs.Opening) return
        prefs.updateName(draft)
        keyboard?.hide()
        shows = if (stay) NameIs.Closing else NameIs.Row
    }
    LaunchedEffect(shows) {
        when (shows) {
            NameIs.Opening -> field.requestWhenReady()
            NameIs.Closing -> {
                requester.requestWhenReady()
                shows = NameIs.Row
            }
            else -> {}
        }
    }
    Box(contentAlignment = Alignment.CenterStart) {
        if (shows != NameIs.Field) SettingRow(
            title = "Name",
            value = prefs.name.ifBlank { empty },
            detail = "",
            opens = false,
            modifier = Modifier.focusRequester(requester).focusProperties { left = back }.graphicsLayer { alpha = if (shows == NameIs.Opening) 0f else 1f },
            onActive = onActive,
            onClick = {
                draft = prefs.name
                shows = NameIs.Opening
            },
        )
        if (shows != NameIs.Row) {
            BackHandler { save() }
            Box(Modifier.heightIn(min = ROW_HEIGHT.forText).graphicsLayer { alpha = if (shows == NameIs.Closing) 0f else 1f }, contentAlignment = Alignment.CenterStart) {
                TvfTextField(
                    value = draft,
                    onChange = { draft = it.take(Prefs.MAX_NAME) },
                    placeholder = "Your name",
                    onDone = { save() },
                    // Putting the TV's keyboard away is being done with it: one press of Back, not two. The keyboard would keep it for itself.
                    modifier = Modifier.focusRequester(field).onPreInterceptKeyBeforeSoftKeyboard {
                        if (it.key != Key.Back) false else {
                            if (it.type == KeyEventType.KeyUp) save()
                            true
                        }
                    }.onFocusChanged {
                        if (it.hasFocus && shows == NameIs.Opening) shows = NameIs.Field
                        // Moving on to another row keeps what was typed as well.
                        else if (!it.hasFocus && shows == NameIs.Field) save(stay = false)
                    },
                )
            }
        }
    }
}
