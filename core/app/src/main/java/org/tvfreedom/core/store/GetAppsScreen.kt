package org.tvfreedom.core.store

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Glide
import org.tvfreedom.core.ui.Glyphs
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

private val ROW_HEIGHT = 76.dp
private val RAIL_WIDTH = 228.dp
private const val MAX_RESULTS = 12

private const val SEARCH = "Search"
private const val OPEN_SOURCE = "All from F-Droid"
private const val SOURCES = "Your sources"

/** What a heading looks like and what it says about itself. */
private class Heading(val name: String, val glyph: ImageVector, val about: String = "")

private val HEADINGS = listOf(
    Heading(SEARCH, Glyphs.Search),
    Heading(Shelf.VIDEO, Glyphs.Film, "Players and ways to watch."),
    Heading(Shelf.STREAMING, Glyphs.Stream, "These come from the store on your TV."),
    Heading(Shelf.LIVE, Glyphs.LiveTv, "Players for channel lists you already have. They come with no channels."),
    Heading(Shelf.MUSIC, Glyphs.Music, "Radio, streaming and your own music."),
    Heading(Shelf.GAMES, Glyphs.Gamepad, "From your PC, or right on the TV."),
    Heading(Shelf.BROWSERS, Glyphs.Globe, "For any website, on the big screen."),
    Heading(Shelf.TOOLS, Glyphs.Folder, "Move files, cast from a phone, connect to home."),
    Heading(Shelf.HOME, Glyphs.Photos, "Photos, cameras, screensavers and your smart home."),
    Heading(Shelf.SERVER, Glyphs.Server, "For films, music, photos and more on your own server at home."),
    Heading(Shelf.STORES, Glyphs.Apps, "Stores with many more apps."),
    Heading(OPEN_SOURCE, Glyphs.Box, "Every app F-Droid lists as made for a TV. Not each one was tried."),
    Heading(SOURCES, Glyphs.Link, "Places you add yourself. tv-freedom does not check what is in them."),
)

/** What fills the screen: the headings, or one of the pages about the owner's sources. */
private sealed interface View {
    data object Browse : View
    data object Add : View
    data class One(val id: String) : View
}

/**
 * The apps on offer under a few headings, a search across every app made for
 * a TV, and the owner's own sources. One press installs, a second one opens.
 */
@Composable
fun GetAppsScreen(apps: List<TvApp>, prefs: Prefs, onOpen: (TvApp) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val installed = remember(apps) { apps.associateBy { it.packageName } }
    var view by remember { mutableStateOf<View>(View.Browse) }
    var heading by remember { mutableStateOf(Shelf.VIDEO) }
    // Kept here, so a search is still there after a look at another heading or a question about an app.
    val query = remember { mutableStateOf("") }
    LaunchedEffect(Unit) { Sources.load(context) }

    val press: (StoreApp) -> Unit = { app -> press(context, app, installed[app.pkg], onOpen) }
    val asked = Installer.ask
    PageSwitch(asked to view) { (ask, current) ->
        when {
            ask != null -> AskPage(ask)
            current is View.Add -> AddSourcePage(onAdded = { view = View.One(it) }, onDone = { view = View.Browse })
            current is View.One -> SourcePage(current.id, installed, press, onDone = { view = View.Browse })
            else -> Browse(
                installed, heading, onHeading = { heading = it }, query, press,
                onAdd = { view = View.Add }, onSource = { view = View.One(it) }, onDone = onDone,
            )
        }
    }
}

/** Installed and up to date opens it. Anything else gets the newest version. */
private fun press(context: Context, app: StoreApp, here: TvApp?, onOpen: (TvApp) -> Unit) {
    val update = Updates.available[app.pkg]
    when {
        update != null -> Installer.install(context, update.app)
        here != null -> onOpen(here)
        else -> Installer.install(context, app)
    }
}

@Composable
private fun Browse(
    installed: Map<String, TvApp>,
    chosen: String,
    onHeading: (String) -> Unit,
    query: MutableState<String>,
    onPress: (StoreApp) -> Unit,
    onAdd: () -> Unit,
    onSource: (String) -> Unit,
    onDone: () -> Unit,
) {
    val rail = remember { HEADINGS.associate { it.name to FocusRequester() } }
    val first = remember { HEADINGS.associate { it.name to FocusRequester() } }
    var inPane by remember { mutableStateOf(false) }
    // Going right starts at the top of a list, unless it was left halfway down.
    var atTop by remember(chosen) { mutableStateOf(true) }
    // What the highlight is on. The list follows a moment later, so passing by a heading builds nothing.
    var pointed by remember { mutableStateOf(chosen) }
    val scope = rememberCoroutineScope()
    BackHandler { if (inPane) scope.launch { rail.getValue(chosen).requestWhenReady() } else onDone() }
    LaunchedEffect(pointed) {
        if (pointed == chosen) return@LaunchedEffect
        delay(110)
        onHeading(pointed)
    }
    LaunchedEffect(Unit) { rail.getValue(chosen).requestWhenReady() }

    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
            Column(Modifier.width(RAIL_WIDTH + Tokens.Space.SafeX).fillMaxHeight()) {
                Text("Get apps", style = Tokens.Type.LargeTitle.style(), maxLines = 1, modifier = Modifier.padding(start = Tokens.Space.SafeX))
                Glide(pivot = 0.4f) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .fadeEdges(top = Tokens.Space.M, bottom = Tokens.Space.Xl)
                            .verticalScroll(rememberScrollState())
                            // Room at the side for the highlighted heading to grow into.
                            .padding(start = Tokens.Space.SafeX, end = Tokens.Space.Xs, top = Tokens.Space.M, bottom = Tokens.Space.Xxl),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        HEADINGS.forEach { h ->
                            RailRow(
                                h, current = h.name == chosen,
                                modifier = Modifier
                                    .focusRequester(rail.getValue(h.name))
                                    .focusProperties { if (h.name == chosen && atTop) right = first.getValue(h.name) },
                                onActive = { pointed = h.name },
                                onClick = {
                                    onHeading(h.name)
                                    scope.launch { first.getValue(h.name).requestWhenReady() }
                                },
                            )
                        }
                    }
                }
            }
            PageSwitch(
                chosen,
                Modifier.weight(1f).fillMaxHeight().onFocusChanged { inPane = it.hasFocus },
            ) { name ->
                val back = Modifier.focusProperties { left = rail.getValue(name) }
                val start = first.getValue(name)
                when (name) {
                    SEARCH -> SearchPane(query, installed, back, start, { atTop = it }, onPress)
                    SOURCES -> SourcesPane(back, start, { atTop = it }, onAdd, onSource)
                    else -> ShelfPane(name, installed, back, start, { atTop = it }, onPress)
                }
            }
        }
        TvfButton("Done", onDone, Modifier.align(Alignment.TopEnd).padding(top = Tokens.Space.SafeY + Tokens.Space.Xs, end = Tokens.Space.SafeX))
    }
}

/** The list on the right, with a line about the heading above it. */
@Composable
private fun Pane(about: String, onTop: (Boolean) -> Unit, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    LaunchedEffect(top) { onTop(top) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(60.dp.forText).padding(start = Tokens.Space.M, end = 190.dp), contentAlignment = Alignment.CenterStart) {
            Text(about, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Glide(pivot = 0.38f) {
            LazyColumn(
                Modifier.fillMaxSize().fadeEdges(top = Tokens.Space.M),
                state = list,
                contentPadding = PaddingValues(start = Tokens.Space.M, end = Tokens.Space.SafeX, top = Tokens.Space.M, bottom = Tokens.Space.Xxl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
                content = content,
            )
        }
    }
}

@Composable
private fun ShelfPane(name: String, installed: Map<String, TvApp>, back: Modifier, first: FocusRequester, onTop: (Boolean) -> Unit, onPress: (StoreApp) -> Unit) {
    val context = LocalContext.current
    val list by produceState(Catalog.on(name)) {
        if (name == OPEN_SOURCE) value = TvApps.load(context)
    }
    Pane(HEADINGS.first { it.name == name }.about, onTop) {
        items(list, key = { it.pkg }) { app ->
            StoreRow(app, installed[app.pkg], if (app === list.first()) back.focusRequester(first) else back) { onPress(app) }
        }
    }
}

@Composable
private fun SearchPane(typed: MutableState<String>, installed: Map<String, TvApp>, back: Modifier, first: FocusRequester, onTop: (Boolean) -> Unit, onPress: (StoreApp) -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val result = remember { FocusRequester() }
    var query by typed
    val wanted = query.trim()
    val searching = wanted.length >= 2
    val tvApps by produceState(emptyList<StoreApp>()) { value = TvApps.load(context) }
    val picked = remember(wanted) { if (searching) TvApps.search(wanted, Catalog.apps) else emptyList() }
    val open = remember(wanted, tvApps) { if (searching) TvApps.search(wanted, tvApps).take(MAX_RESULTS) else emptyList() }
    val owned = remember(wanted, Sources.apps.size) {
        if (!searching) emptyList() else Sources.list.map { s ->
            s to if (s.isRepo) Sources.search(s, wanted).take(MAX_RESULTS) else TvApps.search(wanted, listOf(Sources.storeApp(s)))
        }.filter { it.second.isNotEmpty() }
    }
    var storeMissing by remember(wanted) { mutableStateOf(false) }
    val top = (picked.firstOrNull() ?: open.firstOrNull() ?: owned.firstOrNull()?.second?.first())

    Pane("Search the apps made for a TV. What you type stays on the TV.", onTop) {
        item("field") {
            TvfTextField(
                value = query,
                onChange = { query = it.take(40) },
                placeholder = "Search",
                // The keyboard's search key puts the keyboard away and moves to the matches.
                onDone = {
                    keyboard?.hide()
                    if (searching) scope.launch { result.requestWhenReady() }
                },
                modifier = Modifier.focusRequester(first).padding(bottom = Tokens.Space.Xs),
                action = ImeAction.Search,
            )
        }
        fun rows(kind: String, list: List<StoreApp>) = items(list, key = { "$kind-${it.pkg}" }) { app ->
            StoreRow(app, installed[app.pkg], if (app === top) back.focusRequester(result) else back) { onPress(app) }
        }
        rows("picked", picked)
        if (open.isNotEmpty()) {
            item("open") { Title(TvApps.GROUP, top = picked.isNotEmpty()) }
            rows("open", open)
        }
        owned.forEach { (source, list) ->
            item(source.id) { Title("From ${source.name}, added by you", top = true) }
            rows(source.id, list)
        }
        if (searching) item("store") {
            ActionRow(
                title = "Search your app store for \u201C$wanted\u201D",
                detail = if (storeMissing) "Install Aurora Store first, under More apps" else "Your words are sent to that store",
                warn = storeMissing,
                modifier = back.padding(top = Tokens.Space.S).then(if (top == null) Modifier.focusRequester(result) else Modifier),
            ) {
                val page = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(wanted))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                storeMissing = runCatching { context.startActivity(page) }.isFailure
            }
        }
    }
}

@Composable
private fun SourcesPane(back: Modifier, first: FocusRequester, onTop: (Boolean) -> Unit, onAdd: () -> Unit, onSource: (String) -> Unit) {
    Pane(HEADINGS.last().about, onTop) {
        item("add") {
            ActionRow(
                "Add a source", "An F-Droid repository, or an app's page on GitHub, GitLab or Codeberg", warn = false,
                modifier = back.focusRequester(first), onClick = onAdd,
            )
        }
        items(Sources.list, key = { it.id }) { s ->
            ActionRow(s.name, sourceLine(s), warn = false, modifier = back) { onSource(s.id) }
        }
    }
}

/** What a source is, in one line. */
internal fun sourceLine(s: OwnerSource): String {
    val at = s.address.substringAfter("://")
    if (!s.isRepo) return at
    val n = Sources.apps[s.id]?.size ?: 0
    return "$at, " + if (n == 1) "1 app" else "%,d apps for this TV".format(n)
}

/** A heading on the left. It stays marked while the highlight is in its list. */
@Composable
private fun RailRow(h: Heading, current: Boolean, modifier: Modifier, onActive: () -> Unit, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(42.dp.forText),
        shape = RoundedCornerShape(Tokens.Radius.Button),
        color = if (current) Tokens.Colors.Fill else Color.Transparent,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.03f,
        ring = false,
        onActive = onActive,
    ) { active ->
        val ink = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
            TvfIcon(h.glyph, ink, 20.dp)
            Spacer(Modifier.width(Tokens.Space.S))
            Text(h.name, style = Tokens.Type.Headline.style(ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun Title(text: String, top: Boolean) {
    Text(
        text,
        style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary),
        modifier = Modifier.padding(top = if (top) Tokens.Space.M else 0.dp, bottom = Tokens.Space.Xxs),
    )
}

/** A row that does one thing, in the same shape as an app's row. */
@Composable
internal fun ActionRow(title: String, detail: String, warn: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT.forText),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = when {
            active -> Tokens.Colors.OnHighlightSecondary
            warn -> Tokens.Colors.Warning
            else -> Tokens.Colors.LabelSecondary
        }
        Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalArrangement = Arrangement.Center) {
            Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** One app: its icon and name, a line about it, and what a press does right now. */
@Composable
internal fun StoreRow(app: StoreApp, installed: TvApp?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val state = Installer.states[app.pkg]
    val update = Updates.available[app.pkg]
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT.forText),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
        Row(
            Modifier.fillMaxSize().padding(start = Tokens.Space.M, end = Tokens.Space.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppPicture(app, installed)
            Spacer(Modifier.width(Tokens.Space.M))
            Column(Modifier.weight(1f)) {
                Text(app.name, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(app.blurb, style = Tokens.Type.Footnote.style(secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.M))
            // What the row says changes as the install moves along: fade between them.
            Swap((installed != null) to state?.let { it::class }, contentAlignment = Alignment.CenterEnd) { Status(app, installed != null, state, update, active, primary, secondary) }
        }
    }
}

@Composable
private fun Status(app: StoreApp, installed: Boolean, state: InstallState?, update: Update?, active: Boolean, primary: Color, secondary: Color) {
    val style = Tokens.Type.Callout
    @Composable
    fun Lines(top: String, bottom: String = "", color: Color = primary) = Column(horizontalAlignment = Alignment.End) {
        Text(top, style = style.style(color), maxLines = 1)
        if (bottom.isNotEmpty()) Text(bottom, style = Tokens.Type.Footnote.style(secondary), maxLines = 1)
    }
    when {
        state is InstallState.Downloading -> Lines(state.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting")
        state is InstallState.Checking -> Lines("Checking it")
        state is InstallState.Installing -> Lines("Installing")
        state is InstallState.Failed -> Text(
            state.reason,
            style = Tokens.Type.Footnote.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Warning),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.width(220.dp),
        )
        update != null -> Lines("Update", "to ${update.latest}", if (active) primary else Tokens.Colors.Protected)
        installed -> Row(verticalAlignment = Alignment.CenterVertically) {
            TvfIcon(Icons.Rounded.Check, if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Protected, 18.dp)
            Spacer(Modifier.width(Tokens.Space.Xs))
            Text(if (active) "Open" else "Installed", style = style.style(primary))
        }
        app.source is Source.Store -> Lines("Open store", color = if (active) primary else secondary)
        else -> Lines("Install", if (app.mb > 0) "${app.mb} MB" else "", if (active) primary else secondary)
    }
}
