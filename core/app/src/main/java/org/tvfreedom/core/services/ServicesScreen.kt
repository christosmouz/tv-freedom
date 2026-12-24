package org.tvfreedom.core.services

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.store.Catalog
import org.tvfreedom.core.store.InstallState
import org.tvfreedom.core.store.Installer
import org.tvfreedom.core.store.Letterbox
import org.tvfreedom.core.store.Problem
import org.tvfreedom.core.store.colours
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Glide
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

private sealed interface View {
    data object Grid : View
    data object Add : View
    data object Look : View
    data object Browser : View
    data class Edit(val id: String) : View
}

/** The owner's own services: this page is the only place they are shown. */
@Composable
fun ServicesScreen(apps: List<TvApp>, onLaunch: (TvApp) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var view by remember { mutableStateOf<View>(View.Grid) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Services.load(context) }
    val home = { view = View.Grid }
    PageSwitch(view) { current ->
        when (current) {
            View.Grid -> Grid(
                editing, onEditing = { editing = it }, onAdd = { view = View.Add }, onLook = { view = View.Look }, onDone = onDone,
                onPress = { s ->
                    if (editing) view = View.Edit(s.id) else {
                        val app = Services.appFor(s, apps.map { it.packageName }.toSet())
                        if (app != null) onLaunch(apps.first { it.packageName == app })
                        else if (!Browsers.open(context, s.address)) view = View.Browser
                    }
                },
            )
            View.Add -> AddPage(home)
            View.Look -> LookPage(home)
            View.Browser -> BrowserPage(home)
            is View.Edit -> EditPage(current.id, apps, home)
        }
    }
}

@Composable
private fun Grid(
    editing: Boolean,
    onEditing: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onLook: () -> Unit,
    onPress: (Service) -> Unit,
    onDone: () -> Unit,
) {
    val first = remember { FocusRequester() }
    BackHandler { if (editing) onEditing(false) else onDone() }
    LaunchedEffect(Services.list.isEmpty()) { first.requestWhenReady() }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            "Your services",
            when {
                Services.list.isEmpty() -> "Things you run at home, like a film server or a photo library. They are only ever shown here."
                editing -> "Press one to rename, move or remove it."
                else -> "They open in their own app when you have it, or in the TV's browser."
            },
            action = "Done", onAction = onDone,
        )
        Row(
            Modifier.padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.M),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S),
        ) {
            TvfButton("Add by address", onAdd, if (Services.list.isEmpty()) Modifier.focusRequester(first) else Modifier)
            TvfButton("Look on my network", onLook)
            if (Services.list.isNotEmpty()) TvfButton(if (editing) "Stop editing" else "Edit", { onEditing(!editing) })
        }
        Glide(pivot = 0.4f) {
            LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize().fadeEdges(top = Tokens.Space.M),
                contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.M, bottom = Tokens.Space.Xxl),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
            ) {
                items(Services.list, key = { it.id }) { s ->
                    Tile(s, if (s == Services.list.first()) Modifier.focusRequester(first) else Modifier) { onPress(s) }
                }
            }
        }
    }
}

@Composable
private fun Tile(service: Service, modifier: Modifier, onClick: () -> Unit) {
    val pair = remember(service.name) { colours(service.name) }
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(116.dp.forText),
        color = pair[0],
    ) {
        Column(
            Modifier.fillMaxSize().background(Brush.linearGradient(pair)).padding(Tokens.Space.M),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Picture(service)
            Column {
                Text(service.name, style = Tokens.Type.Headline.style(Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    service.address.substringAfter("://"), style = Tokens.Type.Footnote.style(Color.White.copy(alpha = 0.8f)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The service's own icon, or a drawing of what it is, or its first letter. */
@Composable
private fun Picture(service: Service) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, service) { value = Services.icon(context, service.id) }
    val kind = Kinds.byId(service.kind)
    if (image == null && kind != null) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            TvfIcon(kind.glyph, Color.White, 22.dp)
        }
    } else Letterbox(image, service.name, 36.dp)
}

@Composable
private fun AddPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    var address by remember { mutableStateOf("") }
    var called by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onDone)
    LaunchedEffect(Unit) { field.requestWhenReady() }
    fun save() {
        val at = try {
            Probe.address(address)
        } catch (e: Problem) {
            problem = e.message
            return
        }
        if (Services.list.any { it.address == at }) {
            problem = "That one is already in your list"
            return
        }
        // Outlives this page: the name and icon arrive a moment after the tile.
        Work.launch { Services.add(context.applicationContext, called.trim(), at) }
        onDone()
    }
    Form("Add a service", "Type its address the way you would in a browser.", onDone) {
        TvfTextField(address, { address = it.take(300); problem = null }, "Address, like 192.168.1.20:8096", { scope.launch { name.requestWhenReady() } }, Modifier.width(560.dp).focusRequester(field), ImeAction.Next, address = true)
        TvfTextField(called, { called = it.take(40) }, "Name, or leave it empty", ::save, Modifier.width(560.dp).focusRequester(name))
        TvfButton("Add", ::save)
        Text(
            problem ?: "The TV asks that address once for its name and icon. The keyboard of the phone remote types here too.",
            style = Tokens.Type.Callout.style(if (problem != null) Tokens.Colors.Warning else Tokens.Colors.LabelSecondary),
        )
    }
}

@Composable
private fun EditPage(id: String, apps: List<TvApp>, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = Services.list.firstOrNull { it.id == id }
    BackHandler(onBack = onDone)
    if (service == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    val save = remember { FocusRequester() }
    var called by remember { mutableStateOf(service.name) }
    var address by remember { mutableStateOf(service.address) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        delay(4000)
        sure = false
    }
    val app = Services.appFor(service.copy(inBrowser = false), apps.map { it.packageName }.toSet())
    LaunchedEffect(Unit) { save.requestWhenReady() }
    fun keep() {
        val at = try {
            Probe.address(address)
        } catch (e: Problem) {
            problem = e.message
            return
        }
        Work.launch { Services.change(context.applicationContext, service.copy(name = called.trim().ifEmpty { service.name }, address = at)) }
        onDone()
    }
    Form(service.name, "Place ${Services.list.indexOf(service) + 1} of ${Services.list.size}", onDone) {
        TvfTextField(called, { called = it.take(40) }, "Name", ::keep, Modifier.width(560.dp))
        TvfTextField(address, { address = it.take(300); problem = null }, "Address", ::keep, Modifier.width(560.dp), address = true)
        problem?.let { Text(it, style = Tokens.Type.Callout.style(Tokens.Colors.Warning)) }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            TvfButton("Save", ::keep, Modifier.focusRequester(save))
            TvfButton("Move earlier", { scope.launch { Services.move(context, id, -1) } })
            TvfButton("Move later", { scope.launch { Services.move(context, id, 1) } })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            if (app != null) {
                val label = apps.first { it.packageName == app }.label
                TvfButton("Opens in ${if (service.inBrowser) "the browser" else label}", {
                    scope.launch { Services.change(context, service.copy(inBrowser = !service.inBrowser)) }
                })
            }
            TvfButton(if (sure) "Press again to remove it" else "Remove", {
                if (sure) scope.launch { Services.remove(context, id) } else sure = true
            })
        }
    }
}

@Composable
private fun LookPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val go = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // Only here: leaving the page forgets everything that was not added.
    val found = remember { mutableStateListOf<Candidate>() }
    var progress by remember { mutableFloatStateOf(-1f) }
    var ended by remember { mutableStateOf<String?>(null) }
    val running = progress >= 0f && ended == null
    BackHandler(onBack = onDone)
    LaunchedEffect(Unit) { go.requestWhenReady() }
    fun look() {
        if (running) return
        found.clear()
        ended = null
        progress = 0f
        scope.launch {
            val connected = Finder.look(context.applicationContext, { progress = it }) { c ->
                // The same server often answers with and without encryption.
                if (found.none { it.name == c.name && URI(it.address).host == URI(c.address).host }) found += c
            }
            ended = when {
                !connected -> "The TV is not on a home network."
                found.isEmpty() -> "Nothing answered. You can still add a service by its address."
                else -> "That is everything that answered. Press the ones you want."
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            "Look on my network",
            ended ?: if (running) "Looking. This takes about half a minute." else "Finds servers in your home. What you do not add is forgotten.",
            action = "Back", onAction = onDone,
        )
        Row(
            Modifier.padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.M),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        ) {
            TvfButton(if (running) "${(progress * 100).toInt()}%" else if (ended != null) "Look again" else "Look now", ::look, Modifier.focusRequester(go))
        }
        if (progress < 0f) Text(
            "The TV asks the devices on your network to say who they are, then tries ${Kinds.ports.size} well-known ports at each address next to its own: " +
                Kinds.ports.joinToString(", ") + ". What answers is asked for its start page. Nothing leaves your home. " +
                "Do this on a network that is yours: on someone else's it can look like snooping.",
            style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
            modifier = Modifier.padding(horizontal = Tokens.Space.SafeX).width(760.dp),
        )
        Glide(pivot = 0.4f) {
            LazyColumn(
                Modifier.fillMaxSize().fadeEdges(top = Tokens.Space.M),
                contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.M, bottom = Tokens.Space.Xxl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                items(found, key = { it.address }) { c ->
                    val added = Services.list.any { it.address == c.address }
                    ListRow(c.name, c.address.substringAfter("://"), if (added) "Added" else "Add") {
                        if (!added) Work.launch { Services.add(context.applicationContext, c.name, c.address, c.kind) }
                    }
                }
            }
        }
    }
}

/** Shown when a service needs a browser and the TV has none. */
@Composable
private fun BrowserPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val get = remember { FocusRequester() }
    BackHandler(onBack = onDone)
    LaunchedEffect(Unit) { get.requestWhenReady() }
    val app = remember { Catalog.apps.first { it.pkg == Browsers.SUGGESTED } }
    val state = Installer.states[app.pkg]
    val here by produceState(false, state) { value = Browsers.installed(context) != null }
    Form("This needs a browser", "Your TV has none. ${app.name} works with a remote and with a mouse, and is about ${app.mb} MB.", onDone) {
        TvfButton(
            when {
                here -> "Ready. Go back to your services"
                state is InstallState.Downloading -> "Downloading"
                state is InstallState.Checking -> "Checking it"
                state is InstallState.Installing -> "Installing"
                else -> "Install ${app.name}"
            },
            { if (here) onDone() else Installer.install(context, app) },
            Modifier.focusRequester(get),
        )
        if (state is InstallState.Failed) Text(state.reason, style = Tokens.Type.Callout.style(Tokens.Colors.Warning))
    }
}

@Composable
private fun Form(title: String, detail: String, onDone: () -> Unit, content: @Composable () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(title, detail, action = "Back", onAction = { keyboard?.hide(); onDone() })
        Column(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        ) { content() }
    }
}
