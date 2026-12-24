package org.tvfreedom.core.home

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.settings.Open
import org.tvfreedom.core.settings.Section
import org.tvfreedom.core.settings.SettingsPlace
import org.tvfreedom.core.settings.SettingsScreen
import org.tvfreedom.core.settings.YourAppsScreen
import org.tvfreedom.core.shield.CutOffScreen
import org.tvfreedom.core.speed.SpeedTestScreen
import org.tvfreedom.core.store.GetAppsScreen
import org.tvfreedom.core.store.Updates
import org.tvfreedom.core.store.UpdatesScreen
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.ControlHeight
import org.tvfreedom.core.ui.DisplayStyle
import org.tvfreedom.core.ui.Ease
import org.tvfreedom.core.ui.Effects
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Glide
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageColors
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.SurfaceMotion
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfIconButton
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.fades
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.pagesFor
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.ui.veilOf
import org.tvfreedom.core.weather.Report
import org.tvfreedom.core.weather.Weather
import org.tvfreedom.core.weather.WeatherGlyph
import org.tvfreedom.core.weather.WeatherScreen
import org.tvfreedom.core.weather.degrees
import org.tvfreedom.core.weather.describe

private val FAVORITE_WIDTH = 196.dp

/** Where the highlighted row rests, as a share of the screen's height: where Favorites sits when Home opens. */
private const val ROW_LINE = 0.5f

/** Where the highlighted favorite rests, as a share of the screen's width: the left margin. */
private const val TILE_LINE = 0.075f
private const val ARRIVE_MS = 760
private const val GLOW_MS = 900


@Composable
fun HomeScreen(
    apps: List<TvApp>,
    prefs: Prefs,
    resumes: Int,
    homePresses: Int,
    /** Counts the times one of the pages here was asked for from outside, and [asked] says which, once. */
    asks: Int,
    asked: () -> Open?,
    onLaunch: (TvApp) -> Unit,
    onUninstall: (TvApp) -> Unit,
    onSystemSettings: () -> Unit,
    onRunSetup: () -> Unit,
) {
    // Hidden apps stay installed and keep working. They are just not shown.
    val shown = remember(apps, prefs.hidden) { apps.filterNot { it.packageName in prefs.hidden } }
    val favorites = remember(shown, prefs.favorites) {
        prefs.favorites.mapNotNull { pkg -> shown.firstOrNull { it.packageName == pkg && it.input == null } }
    }
    // Favorites already have their own row and the grid holds every other app. The TV's sockets
    // are not apps: they live in the inputs menu and nowhere else.
    val rest = remember(shown, favorites, prefs.order) {
        val byName = shown.associateBy { it.packageName }
        HomeOrder.rest(shown.map { it.packageName }, favorites.map { it.packageName }, prefs.order).mapNotNull(byName::get)
    }
    val inputs = remember(shown) { shown.filter { it.input != null } }
    val rows = remember(rest, prefs.columns) { rest.filter { it.input == null }.chunked(prefs.columns) }
    // Pages about apps (favorites, installing, cutting off) never see the sockets.
    val real = remember(apps) { apps.filter { it.input == null } }
    val place = remember { SettingsPlace() }
    fun open(it: Open): Page {
        place.section = it.section
        place.row = it.row
        return pageOf(it)
    }
    var page by remember { mutableStateOf(asked()?.let(::open) ?: Page.Home) }
    val firstTile = remember { FocusRequester() }
    // One requester per app, so focus can go back to the tile that was last used.
    val requesters = remember { HashMap<String, FocusRequester>() }
    var lastUsed by remember { mutableStateOf<String?>(null) }
    // The app that is being moved, from holding OK on it until OK or Back.
    var moving by remember { mutableStateOf<String?>(null) }
    fun requesterFor(app: TvApp, first: Boolean): FocusRequester =
        if (first) firstTile.also { requesters[app.packageName] = it }
        // An app that stood first and was moved gives that place's requester back.
        else requesters[app.packageName]?.takeIf { it !== firstTile } ?: FocusRequester().also { requesters[app.packageName] = it }

    // Pressing Home always comes back to the home screen itself.
    LaunchedEffect(homePresses) {
        if (homePresses > 0) page = Page.Home
        moving = null
    }
    LaunchedEffect(asks) { if (asks > 0) asked()?.let { page = open(it) } }

    // A wash of the highlighted app's own colour, so the room changes with what you are on.
    var tint by remember { mutableStateOf(NEUTRAL_TINT) }
    val glow = animateColorAsState(
        if (prefs.wash && page == Page.Home) tint else tint.copy(alpha = 0f),
        // The whole screen changes with it, so a slow TV waits until the highlight rests.
        if (Effects.simple) ease(Tokens.Motion.StandardMs, 220) else ease(GLOW_MS),
        label = "glow",
    )
    // Home arrives in three beats the first time it shows. Coming back to it is a page change like any other.
    val appear = remember { Animatable(if (Effects.simple) 1f else 0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(ARRIVE_MS, easing = LinearEasing)) }

    // One backdrop under every page, so nothing dips to black while pages change.
    Backdrop(Looks.byId(prefs.look), glow = { glow.value }, veil = veilOf(if (page == Page.Home) null else pagesFor(prefs, page))) {
        PageSwitch(page, Modifier.fillMaxSize(), back = { from, to -> to.depth < from.depth }) { current ->
            // Home keeps its own colors, whatever the pages behind it look like.
            PageColors(if (current == Page.Home) null else pagesFor(prefs, current)) { when (current) {
                Page.Settings -> SettingsScreen(
                    place = place,
                    apps = real,
                    prefs = prefs,
                    onOpen = {
                        page = pageOf(it)
                    },
                    onLaunch = onLaunch,
                    onSystemSettings = onSystemSettings,
                    onRunSetup = onRunSetup,
                    onDone = { page = Page.Home },
                )
                // Every page opens from Settings and goes back to the row it came from.
                Page.YourApps -> YourAppsScreen(apps = real, prefs = prefs, onUninstall = onUninstall, onDone = { page = Page.Settings })
                Page.Store -> GetAppsScreen(apps = real, prefs = prefs, onOpen = onLaunch, onDone = { page = Page.Settings })
                Page.Updates -> UpdatesScreen(onDone = { page = Page.Settings })
                Page.CutOff -> CutOffScreen(apps = real, prefs = prefs, onDone = { page = Page.Settings })
                Page.Weather -> WeatherScreen(prefs = prefs, onDone = { page = Page.Settings })
                Page.Speed -> SpeedTestScreen(onDone = { page = Page.Settings })
                Page.Cleanup, Page.Off -> org.tvfreedom.core.tv.CleanupScreen(
                    onDone = { page = Page.Settings },
                    onHome = { page = Page.Home },
                    onControl = { page = Page.Control },
                    off = current == Page.Off,
                )
                Page.Report -> org.tvfreedom.core.tv.ReportScreen(onDone = { page = Page.Settings })
                Page.Remote -> org.tvfreedom.core.remote.RemoteScreen(onDone = { page = Page.Settings })
                Page.Buttons -> org.tvfreedom.core.settings.ButtonsScreen(
                    apps = real,
                    onControl = { page = Page.Control },
                    onDone = { page = Page.Settings },
                )
                Page.Control -> PageFromSettings({ page = Page.Settings }) { org.tvfreedom.core.setup.ControlPage(null, it, it) }
                Page.Server -> PageFromSettings({ page = Page.Settings }) { org.tvfreedom.core.setup.ServerPage(real, it) }
                Page.Assistant -> PageFromSettings({ page = Page.Settings }) { org.tvfreedom.core.setup.AssistantPage(it) }
                Page.Services -> org.tvfreedom.core.services.ServicesScreen(apps = real, onLaunch = onLaunch, onDone = { page = Page.Settings })
                Page.Screensaver -> org.tvfreedom.core.settings.ScreensaverScreen(prefs = prefs, onDone = { page = Page.Settings })
                Page.Home -> HomeContent(
                    prefs = prefs,
                    favorites = favorites,
                    inputs = inputs,
                    rows = rows,
                    onMenu = {
                        place.section = Section.Appearance
                        place.row = null
                        page = Page.Settings
                    },
                    onLaunch = onLaunch,
                    onCleanup = { page = Page.Cleanup },
                    resumes = resumes,
                    appear = { appear.value },
                    onActive = {
                        tint = it.tint
                        lastUsed = it.packageName
                    },
                    requesterFor = ::requesterFor,
                    firstFocus = { requesters[lastUsed] ?: firstTile },
                    firstTile = firstTile,
                    moving = moving,
                    onMoving = { moving = it },
                    onMove = { app, way ->
                        val now = HomeOrder(favorites.map { it.packageName }, rest.filter { it.input == null }.map { it.packageName })
                        val next = now.move(app, way, prefs.columns)
                        if (next != now) prefs.updatePlaces(next)
                    },
                )
            } }
        }
    }

    // Tells Android when Home is ready to use, not just on screen. `adb logcat -s ActivityTaskManager` shows the time.
    val activity = LocalContext.current as? Activity
    LaunchedEffect(apps.isNotEmpty()) {
        if (apps.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        activity?.reportFullyDrawn()
    }
    LaunchedEffect(apps.isNotEmpty(), favorites.isEmpty()) {
        if (apps.isNotEmpty() && page == Page.Home) (requesters[lastUsed] ?: firstTile).requestWhenReady()
    }
    // Hands the artwork to the graphics chip a piece at a time, before a scroll needs all of a row at once.
    LaunchedEffect(shown, resumes) {
        delay(600)
        for (app in shown) {
            (app.banner ?: app.icon ?: continue).prepareToDraw()
            delay(16)
        }
    }
    // Coming back from an app: put the highlight where it was, so the first
    // press on the remote moves instead of being spent on waking focus up.
    LaunchedEffect(resumes) {
        if (apps.isNotEmpty() && page == Page.Home) (requesters[lastUsed] ?: firstTile).requestWhenReady()
    }
}

/**
 * The home screen itself. The time leads, with the greeting, the date and the
 * weather around it, then favorites, then every other app. The whole of it
 * scrolls: the highlighted row is always brought to the same line, so going
 * down slides the top away and brings the next row up under the eye.
 */
@Composable
private fun HomeContent(
    prefs: Prefs,
    favorites: List<TvApp>,
    inputs: List<TvApp>,
    rows: List<List<TvApp>>,
    onMenu: () -> Unit,
    onLaunch: (TvApp) -> Unit,
    onCleanup: () -> Unit,
    resumes: Int,
    appear: () -> Float,
    onActive: (TvApp) -> Unit,
    requesterFor: (TvApp, Boolean) -> FocusRequester,
    firstFocus: () -> FocusRequester,
    firstTile: FocusRequester,
    moving: String?,
    onMoving: (String?) -> Unit,
    onMove: (String, HomeOrder.Way) -> Unit,
) {
    // Coming back from a page: the highlight returns to the tile it was on.
    LaunchedEffect(Unit) { if (rows.isNotEmpty() || favorites.isNotEmpty()) firstFocus().requestWhenReady() }
    val news = homeNews(resumes, onCleanup)
    // Three beats: the time, the favorites, the rest.
    fun Modifier.arrives(beat: Int): Modifier = graphicsLayer {
        val t = Ease.transform(((appear() - beat * 0.16f) / 0.68f).coerceIn(0f, 1f))
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = t
        translationY = ((1f - t) * 18.dp.toPx()).roundToInt().toFloat()
    }

    // Down from the buttons at the top right leads to the first app, not to the one that happens to be under them.
    val favoritesRow = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val downToFirst = Modifier.onPreviewKeyEvent { e ->
        val down = e.key == Key.DirectionDown && (rows.isNotEmpty() || favorites.isNotEmpty())
        if (down && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) scope.launch {
            // The first one is not there to be found while the row stands further along.
            if (favorites.isNotEmpty()) favoritesRow.scrollToItem(0)
            firstTile.requestWhenReady()
        }
        down
    }

    // Moving an app: the arrows carry it, OK or Back puts it down. The press that picked it up is still held at first.
    val carried = rememberUpdatedState(moving)
    val move = rememberUpdatedState(onMove)
    val drop = remember { BooleanArray(1) }
    // It can land on another row, where it is built anew, so the highlight is brought back to it.
    LaunchedEffect(moving, favorites, rows) {
        val app = (favorites + rows.flatten()).firstOrNull { it.packageName == moving } ?: return@LaunchedEffect
        withFrameNanos { }
        requesterFor(app, app == (favorites.firstOrNull() ?: rows.firstOrNull()?.firstOrNull())).requestWhenReady()
    }
    val carry = Modifier.onPreviewKeyEvent { e ->
        val app = carried.value ?: return@onPreviewKeyEvent false
        val down = e.type == KeyEventType.KeyDown
        when (e.key) {
            Key.DirectionLeft -> if (down) move.value(app, HomeOrder.Way.Left)
            Key.DirectionRight -> if (down) move.value(app, HomeOrder.Way.Right)
            Key.DirectionUp -> if (down) move.value(app, HomeOrder.Way.Up)
            Key.DirectionDown -> if (down) move.value(app, HomeOrder.Way.Down)
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.ButtonA -> {
                // The press that picked it up is still going on. Only a new one puts it down.
                if (down) drop[0] = drop[0] || e.nativeKeyEvent.repeatCount == 0
                else if (drop[0]) { drop[0] = false; onMoving(null) }
            }
            Key.Back, Key.Escape -> if (!down) onMoving(null)
            else -> return@onPreviewKeyEvent false
        }
        true
    }
    fun title(usual: String, here: List<TvApp>) = here.firstOrNull { it.packageName == moving }?.let { "Move ${it.label} with the arrows, then press OK" } ?: usual

    Box(Modifier.fillMaxSize().then(carry)) {
        Glide(pivot = ROW_LINE) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().fadeEdges(top = Tokens.Space.SafeY, bottom = Tokens.Space.Xl),
                contentPadding = PaddingValues(top = Tokens.Space.SafeY, bottom = Tokens.Space.Xxl),
            ) {
                // Down from the buttons leads to the line when there is one, and from the line to the first app.
                item("hero") { Hero(prefs, inputs, onLaunch, onMenu, (if (news == null) downToFirst else Modifier).arrives(0)) }
                if (news != null) item("news") {
                    ListRow(news.title, news.detail, news.status, downToFirst.arrives(0).padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.S), onClick = news.onClick)
                }
                if (favorites.isNotEmpty()) {
                    item("favorites-title") { SectionTitle(title("Favorites", favorites), Modifier.arrives(1)) }
                    item("favorites") {
                        // Sideways, the highlight stays near the left edge and the row slides under it.
                        Glide(pivot = TILE_LINE) {
                            LazyRow(
                                state = favoritesRow,
                                modifier = Modifier.arrives(1),
                                contentPadding = PaddingValues(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.M),
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.L),
                            ) {
                                itemsIndexed(favorites, key = { _, a -> a.packageName }) { i, app ->
                                    AppTile(
                                        app = app,
                                        modifier = Modifier.animateItem().width(FAVORITE_WIDTH).rests(moving, app),
                                        focusRequester = requesterFor(app, i == 0),
                                        onClick = { onLaunch(app) },
                                        onHold = { onMoving(app.packageName) },
                                        carried = if (moving == app.packageName) i else null,
                                        onActive = { onActive(app) },
                                    )
                                }
                            }
                        }
                    }
                }
                if (rows.isNotEmpty()) item("all-title") {
                    SectionTitle(title(if (favorites.isEmpty()) "Apps" else "More apps", rows.flatten()), Modifier.arrives(2))
                }
                itemsIndexed(rows, key = { r, _ -> "row $r" }) { r, row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .arrives(2)
                            .padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.S),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
                    ) {
                        row.forEachIndexed { c, app ->
                            key(app.packageName) {
                                AppTile(
                                    app = app,
                                    modifier = Modifier.weight(1f).rests(moving, app),
                                    focusRequester = requesterFor(app, favorites.isEmpty() && r == 0 && c == 0),
                                    onClick = { onLaunch(app) },
                                    onHold = { onMoving(app.packageName) },
                                    carried = if (moving == app.packageName) r * prefs.columns + c else null,
                                    onActive = { onActive(app) },
                                )
                            }
                        }
                        // Keep a short last row on the same grid as the full ones.
                        repeat(prefs.columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** While one app is being moved, the others step back a little. */
@Composable
private fun Modifier.rests(moving: String?, app: TvApp): Modifier {
    val strength = animateFloatAsState(if (moving == null || moving == app.packageName) 1f else 0.45f, ease(Tokens.Motion.StandardMs), label = "rests")
    return graphicsLayer {
        alpha = strength.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** The top of Home: who it greets, the time, the day and the weather, and the way into settings. */
@Composable
private fun Hero(prefs: Prefs, inputs: List<TvApp>, onLaunch: (TvApp) -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier) {
    val now by rememberNow()
    // Asks again every few minutes; a fetch only happens when the report is twenty minutes old.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(prefs.weatherPlace) {
        // Only while Home is in front: another app has the TV's connection to itself.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                Weather.refresh(prefs)
                delay(5 * 60_000L)
            }
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, bottom = Tokens.Space.L),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            if (prefs.greeting) {
                Text(
                    greeting(now, prefs.name),
                    style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BigClock(now, prefs.clock24, DisplayStyle)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now),
                    style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary),
                )
                // The weather joins the date once a town is picked, and fades in when it arrives.
                val weather = Weather.shown(now.time)
                val kept = remember { arrayOfNulls<Report>(1) }
                if (weather != null) kept[0] = weather
                AnimatedVisibility(
                    visible = weather != null,
                    enter = fadeIn(ease(Tokens.Motion.SlowMs)),
                    exit = fadeOut(ease(Tokens.Motion.StandardMs)),
                ) {
                    kept[0]?.let { w ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(Tokens.Space.L))
                            WeatherGlyph(w.code, w.isDay, 26.dp)
                            Spacer(Modifier.width(Tokens.Space.Xs))
                            Text(
                                "${degrees(w.temp, prefs.fahrenheit)}  ${describe(w.code)}",
                                style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S), verticalAlignment = Alignment.CenterVertically) {
            // One button for the TV's sockets, next to settings: what the stock
            // home screen's input switcher was for.
            if (inputs.isNotEmpty()) InputsMenu(inputs, onLaunch)
            Box {
                TvfIconButton(Icons.Rounded.Settings, "Settings", onMenu)
                // A dot on the gear while something in Settings wants attention.
                if (Updates.available.isNotEmpty() || org.tvfreedom.core.tv.Cleanup.returnedCount > 0 || org.tvfreedom.core.tv.Cleanup.trial != null) {
                    Box(Modifier.align(Alignment.TopEnd).padding(2.dp).width(10.dp).height(10.dp).clip(CircleShape).background(Tokens.Colors.Protected))
                }
            }
        }
    }
}

/** The plug button and the list it drops down: every socket, the ones in use first. */
@Composable
private fun InputsMenu(inputs: List<TvApp>, onLaunch: (TvApp) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TvfIconButton(PLUG, "Inputs", { open = true })
        if (open) {
            val gap = with(LocalDensity.current) { (ControlHeight + Tokens.Space.S).roundToPx() }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, gap),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                val first = remember { FocusRequester() }
                val shown = remember { Animatable(0f) }
                LaunchedEffect(Unit) { shown.animateTo(1f, ease(Tokens.Motion.StandardMs)) }
                LaunchedEffect(Unit) { first.requestWhenReady() }
                Column(
                    Modifier
                        .fades { shown.value }
                        .graphicsLayer { translationY = ((shown.value - 1f) * 10.dp.toPx()).roundToInt().toFloat() }
                        .width(300.dp)
                        .clip(RoundedCornerShape(Tokens.Radius.Card))
                        .background(Tokens.Colors.SurfaceRaised)
                        .padding(Tokens.Space.Xs),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    inputs.forEachIndexed { i, app ->
                        val on = app.input?.connected != false
                        FocusSurface(
                            onClick = {
                                open = false
                                onLaunch(app)
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp.forText).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                            shape = RoundedCornerShape(Tokens.Radius.Button),
                            color = Color.Transparent,
                            activeColor = Tokens.Colors.Highlight,
                            activeScale = 1.02f,
                            ring = false,
                        ) { active ->
                            val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
                            val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M).graphicsLayer { alpha = if (on || active) 1f else 0.5f },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvfIcon(PLUG, primary, 20.dp)
                                Spacer(Modifier.width(Tokens.Space.S))
                                Text(app.label, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                val note = when {
                                    !on -> "Empty"
                                    app.label != app.input?.port -> app.input?.port.orEmpty()
                                    else -> ""
                                }
                                if (note.isNotEmpty()) Text(note, style = Tokens.Type.Footnote.style(secondary), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary),
        modifier = modifier.padding(horizontal = Tokens.Space.SafeX),
    )
}

/**
 * One app. TV apps show their banner. Phone apps have no banner, so they get a
 * tile in their own colour with the icon on it, and look like they belong.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppTile(
    app: TvApp,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
    /** What holding OK, a finger or the mouse button on it does. */
    onHold: (() -> Unit)? = null,
    /** Its place while it is being moved, so it stays in sight. */
    carried: Int? = null,
    onActive: () -> Unit = {},
    badge: @Composable BoxScope.() -> Unit = {},
) {
    val motion = remember { SurfaceMotion() }
    // Scroll far enough to show the label too, not just the artwork.
    val whole = remember { BringIntoViewRequester() }
    LaunchedEffect(carried) {
        if (carried == null) return@LaunchedEffect
        withFrameNanos { }
        whole.bringIntoView()
    }

    Column(modifier.bringIntoViewRequester(whole)) {
        FocusSurface(
            onClick = onClick,
            onHold = onHold,
            activeScale = if (carried != null) 1.16f else Tokens.Motion.FocusScale,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            color = Tokens.Colors.Surface,
            lift = true,
            onActive = onActive,
            onFocused = { whole.bringIntoView() },
            motion = motion,
        ) {
            when {
                app.brand != null -> Row(
                    Modifier.fillMaxSize().background(app.brand.background),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvfIcon(app.brand.mark, app.brand.markColor, 34.dp)
                    Spacer(Modifier.width(Tokens.Space.Xs))
                    Text(app.label, style = Tokens.Type.Title3.style(app.brand.textColor), maxLines = 1)
                }
                app.input != null -> Row(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(lerp(app.tint, Color.Black, 0.28f), lerp(app.tint, Color.Black, 0.66f))))
                        // A socket with nothing plugged in steps back, but still opens.
                        .graphicsLayer { alpha = if (app.input.connected) 1f else 0.45f }
                        .padding(horizontal = Tokens.Space.M),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvfIcon(PLUG, Color.White, 26.dp)
                    Spacer(Modifier.width(Tokens.Space.S))
                    Column {
                        Text(app.label, style = Tokens.Type.Headline.style(Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // A named device also says which socket it is on.
                        if (app.label != app.input.port) {
                            Text(app.input.port, style = Tokens.Type.Footnote.style(Color.White.copy(alpha = 0.7f)), maxLines = 1)
                        }
                    }
                }
                app.banner != null -> Image(app.banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(lerp(app.tint, Color.Black, 0.35f), lerp(app.tint, Color.Black, 0.72f)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (app.icon != null) {
                        Image(app.icon, app.label, Modifier.fillMaxHeight(0.5f).aspectRatio(1f))
                    } else {
                        Text(app.label.take(1).uppercase(), style = Tokens.Type.Title1.style())
                    }
                }
            }
            badge()
        }
        // The artwork already names the app. The label is for the tile you are on.
        Text(
            if (app.input != null && !app.input.connected) "${app.label}, nothing plugged in" else app.label,
            style = Tokens.Type.Footnote.style(Tokens.Colors.Label),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Tokens.Space.S).fades { motion.light.value },
        )
    }
}

/** Green tick in the corner of a tile, for anything that is switched on. */
@Composable
fun BoxScope.CheckBadge() {
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .padding(Tokens.Space.Xs)
            .clip(CircleShape)
            .background(Tokens.Colors.Protected)
            .padding(3.dp),
    ) {
        TvfIcon(Icons.Rounded.Check, Tokens.Colors.Bg, 14.dp)
    }
}

/** A page of setup, opened from Settings: Back leads to where it came from. */
@Composable
private fun PageFromSettings(onDone: () -> Unit, page: @Composable (() -> Unit) -> Unit) {
    BackHandler(onBack = onDone)
    page(onDone)
}

private fun pageOf(open: Open): Page = when (open) {
    Open.Store -> Page.Store
    Open.YourApps -> Page.YourApps
    Open.Updates -> Page.Updates
    Open.CutOff -> Page.CutOff
    Open.Weather -> Page.Weather
    Open.Speed -> Page.Speed
    Open.Cleanup -> Page.Cleanup
    Open.Off -> Page.Off
    Open.Report -> Page.Report
    Open.Remote -> Page.Remote
    Open.Buttons -> Page.Buttons
    Open.Control -> Page.Control
    Open.Server -> Page.Server
    Open.Assistant -> Page.Assistant
    Open.Services -> Page.Services
    Open.Screensaver -> Page.Screensaver
}

private enum class Page {
    Home, Settings, YourApps, Store, Updates, CutOff, Weather, Speed, Cleanup, Off, Report, Remote, Buttons, Control, Server, Assistant, Services, Screensaver;

    /** Home, then Settings, then the pages Settings opens. */
    val depth get() = minOf(ordinal, 2)
}

@Composable
fun rememberNow() = produceState(initialValue = Date()) {
    while (true) {
        value = Date()
        delay(10_000)
    }
}

fun greeting(now: Date, name: String): String {
    val hour = Calendar.getInstance().apply { time = now }.get(Calendar.HOUR_OF_DAY)
    val part = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    return if (name.isBlank()) part else "$part, $name"
}

fun clockText(now: Date, use24: Boolean): String =
    SimpleDateFormat(if (use24) "HH:mm" else "h:mm a", Locale.getDefault()).format(now)


/** The time as the largest thing on screen. With a 12-hour clock, AM or PM rides small beside the digits. */
@Composable
fun BigClock(now: Date, use24: Boolean, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    Row(modifier) {
        Text(
            SimpleDateFormat(if (use24) "HH:mm" else "h:mm", Locale.getDefault()).format(now),
            style = style,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.alignByBaseline(),
        )
        if (!use24) {
            Text(
                SimpleDateFormat("a", Locale.getDefault()).format(now),
                style = style.copy(fontSize = style.fontSize * 0.32f, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified, color = Tokens.Colors.LabelSecondary),
                maxLines = 1,
                modifier = Modifier.alignByBaseline().padding(start = Tokens.Space.S),
            )
        }
    }
}
