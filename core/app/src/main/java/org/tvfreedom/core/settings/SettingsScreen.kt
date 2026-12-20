package org.tvfreedom.core.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import org.tvfreedom.core.shield.CutOff
import org.tvfreedom.core.speed.SpeedTest
import org.tvfreedom.core.remote.remoteSummary
import org.tvfreedom.core.store.updatesSummary
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.cleanupSummary
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.weather.Weather
import org.tvfreedom.core.weather.degrees

/** The few headings on the left of Settings. */
enum class Section(val title: String) { Apps("Apps"), Privacy("Privacy"), Home("Home screen"), Tools("Tools") }

/** The full screens a settings row can open. */
enum class Open { Store, YourApps, Updates, CutOff, Weather, Speed, Cleanup, Report, Remote }

/** Where the owner was in Settings, so coming back from a page lands on the same row. */
@Stable
class SettingsPlace {
    var section by mutableStateOf(Section.Apps)
    var row by mutableStateOf<String?>(null)
}

/** VPN apps that Privacy offers to open, in order of preference. */
private val VPN_APPS = listOf("com.wireguard.android", "com.zaneschepke.wireguardautotunnel")

private val RAIL_WIDTH = 248.dp
private val RAIL_ROW = 48.dp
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
                    modifier = Modifier.focusRequester(rail.getValue(s)),
                    onActive = { place.section = s },
                    // A click or a tap shows the section by itself: with a pointer nothing
                    // holds the highlight, so there is no highlight to move.
                    onClick = {
                        place.section = s
                        scope.launch { rows[firstRow(s)]?.requestWhenReady() }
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
        AnimatedContent(
            targetState = place.section,
            transitionSpec = {
                (fadeIn(ease(Tokens.Motion.StandardMs, 40)) + slideInVertically(ease(Tokens.Motion.StandardMs)) { it / 24 }) togetherWith
                    fadeOut(ease(Tokens.Motion.FastMs))
            },
            modifier = Modifier.weight(1f).fillMaxHeight().onFocusChanged { inPane = it.hasFocus },
            label = "section",
        ) { section ->
            // Left always returns to this section's heading, never to a neighbour's.
            val back = rail.getValue(section)
            @Composable
            fun Line(key: String, title: String, value: String = "", detail: String = "", onClick: () -> Unit) {
                SettingRow(
                    title = title,
                    value = value,
                    detail = detail,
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
                    .fadeEdges(top = Tokens.Space.M)
                    .verticalScroll(rememberScrollState())
                    // Room on the left for the highlighted row to grow into.
                    .padding(start = Tokens.Space.M, top = Tokens.Space.Xxl + Tokens.Space.S, end = Tokens.Space.SafeX, bottom = Tokens.Space.Xxl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                when (section) {
                    Section.Apps -> {
                        Line("store", "Get apps", detail = "Install with one press, or search the apps made for a TV") { onOpen(Open.Store) }
                        Line(
                            "yours", "Your apps",
                            value = listOfNotNull(
                                prefs.favorites.size.takeIf { it > 0 }?.let { "$it favorites" },
                                prefs.hidden.size.takeIf { it > 0 }?.let { "$it hidden" },
                            ).joinToString(", "),
                            detail = "Pick favorites, hide or uninstall",
                        ) { onOpen(Open.YourApps) }
                        Line("updates", "Updates", value = updatesSummary(), detail = "Newer releases of the apps you got here") { onOpen(Open.Updates) }
                    }
                    Section.Privacy -> {
                        Line(
                            "cleanup", "Clean up this TV", value = cleanupSummary(),
                            detail = "Turn off the preinstalled apps nobody asked for, no computer needed",
                        ) { onOpen(Open.Cleanup) }
                        Line(
                            "trackers", "Block ads and trackers", value = Trackers.summary(context),
                            detail = "For every app, through the TV's Private DNS",
                        ) { if (Trackers.allowed(context)) Trackers.next(context) else onOpen(Open.Cleanup) }
                        Line(
                            "cutoff", "Cut off apps",
                            value = if (prefs.cutOff.isEmpty()) "None" else "${prefs.cutOff.size} cut off",
                            detail = "A cut-off app reaches no server at all",
                        ) { onOpen(Open.CutOff) }
                        val vpn = VPN_APPS.firstNotNullOfOrNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
                        Line(
                            "vpn", vpn?.label ?: "WireGuard",
                            value = when {
                                vpnOn -> "Connected"
                                vpn != null -> "Not connected"
                                else -> "Get it"
                            },
                            detail = "Your own VPN for the whole TV",
                        ) { if (vpn != null) onLaunch(vpn) else onOpen(Open.Store) }
                    }
                    Section.Home -> {
                        NameLine(prefs, rows.getOrPut("name") { FocusRequester() }, back) { place.row = "name" }
                        Line("look", "Background", value = Looks.byId(prefs.look).name) {
                            val all = Looks.all
                            prefs.updateLook(all[(all.indexOfFirst { it.id == prefs.look } + 1) % all.size].id)
                        }
                        Line("clock", "Clock", value = if (prefs.clock24) "24-hour" else "12-hour") { prefs.updateClock24(!prefs.clock24) }
                        Line("greeting", "Greeting", value = onOff(prefs.greeting)) { prefs.updateGreeting(!prefs.greeting) }
                        Line("wash", "Colour glow", value = onOff(prefs.wash), detail = "Home takes on the colour of the highlighted app") {
                            prefs.updateWash(!prefs.wash)
                        }
                        Line("columns", "Apps per row", value = "${prefs.columns}") {
                            prefs.updateColumns(if (prefs.columns >= Prefs.MAX_COLUMNS) Prefs.MIN_COLUMNS else prefs.columns + 1)
                        }
                        val town = prefs.weatherPlace
                        val report = Weather.report
                        Line(
                            "weather", "Weather",
                            value = when {
                                town == null -> "Off"
                                report != null -> "${town.name}, ${degrees(report.temp, prefs.fahrenheit)}"
                                else -> town.name
                            },
                        ) { onOpen(Open.Weather) }
                        if (town != null) {
                            Line("units", "Temperature", value = if (prefs.fahrenheit) "°F" else "°C") { prefs.updateFahrenheit(!prefs.fahrenheit) }
                        }
                    }
                    Section.Tools -> {
                        Line(
                            "speed", "Speed test",
                            value = SpeedTest.down?.let { "%.0f Mbps down".format(it) }.orEmpty(),
                            detail = "How fast the TV's connection is right now",
                        ) { onOpen(Open.Speed) }
                        Line("remote", "Phone remote", value = remoteSummary(), detail = "Buttons, a keyboard and your apps on a phone") { onOpen(Open.Remote) }
                        Line("report", "What's on this TV", detail = "A list of what came preinstalled, to read on a phone or computer") { onOpen(Open.Report) }
                        Line("system", "TV settings", detail = "Network, sound, picture and the rest of Android's settings", onClick = onSystemSettings)
                        Line("setup", "Run setup again", onClick = onRunSetup)
                    }
                }
            }
        }
    }
        // The way back for a mouse or touch, which has no Back button. Same place as on every other page.
        TvfButton("Done", onDone, Modifier.align(Alignment.TopEnd).padding(top = Tokens.Space.SafeY + Tokens.Space.Xs, end = Tokens.Space.SafeX))
    }
}

private fun firstRow(section: Section) = when (section) {
    Section.Apps -> "store"
    Section.Privacy -> "cleanup"
    Section.Home -> "name"
    Section.Tools -> "speed"
}

private fun onOff(value: Boolean) = if (value) "On" else "Off"

/** A heading on the left. It stays marked while the highlight is among its options. */
@Composable
private fun RailRow(title: String, current: Boolean, modifier: Modifier, onActive: () -> Unit, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.width(RAIL_WIDTH).height(RAIL_ROW),
        shape = RoundedCornerShape(Tokens.Radius.Button),
        color = if (current) Tokens.Colors.Fill else Color.Transparent,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.03f,
        ring = false,
        onActive = onActive,
    ) { active ->
        Box(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), contentAlignment = Alignment.CenterStart) {
            Text(title, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.Bg else Tokens.Colors.Label), maxLines = 1)
        }
    }
}

/** One option: what it is on the left, what it is set to on the right. */
@Composable
private fun SettingRow(title: String, value: String, detail: String, modifier: Modifier, onActive: () -> Unit, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.02f,
        ring = false,
        onActive = onActive,
    ) { active ->
        val primary = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.Bg.copy(alpha = 0.62f) else Tokens.Colors.LabelSecondary
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1)
                if (detail.isNotEmpty()) {
                    Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(Tokens.Space.L))
            // The value fades over to its new self when a press changes it.
            AnimatedContent(
                targetState = value,
                transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) },
                contentAlignment = Alignment.CenterEnd,
                label = "value",
            ) { Text(it, style = Tokens.Type.Callout.style(secondary), maxLines = 1) }
        }
    }
}

/** The owner's name. A press swaps the row for a text field; the keyboard's Done saves it. */
@Composable
private fun NameLine(prefs: Prefs, requester: FocusRequester, back: FocusRequester, onActive: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(prefs.name) }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    fun save() {
        prefs.updateName(draft)
        keyboard?.hide()
        editing = false
        scope.launch { requester.requestWhenReady() }
    }
    if (editing) {
        BackHandler(onBack = ::save)
        Box(Modifier.height(ROW_HEIGHT), contentAlignment = Alignment.CenterStart) {
            TvfTextField(
                value = draft,
                onChange = { draft = it.take(Prefs.MAX_NAME) },
                placeholder = "Your name",
                onDone = ::save,
                modifier = Modifier.focusRequester(field),
            )
        }
        LaunchedEffect(Unit) { field.requestWhenReady() }
    } else {
        SettingRow(
            title = "Name",
            value = prefs.name.ifBlank { "Not set" },
            detail = "",
            modifier = Modifier.focusRequester(requester).focusProperties { left = back },
            onActive = onActive,
            onClick = {
                draft = prefs.name
                editing = true
            },
        )
    }
}
