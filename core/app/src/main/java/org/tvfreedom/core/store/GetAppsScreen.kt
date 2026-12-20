package org.tvfreedom.core.store

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

private val ROW_HEIGHT = 76.dp
private const val MAX_RESULTS = 12

/** The suggested apps, and a search across every app made for a TV. One press installs, a second press opens. */
@Composable
fun GetAppsScreen(apps: List<TvApp>, prefs: Prefs, onOpen: (TvApp) -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val installed = remember(apps) { apps.associateBy { it.packageName } }
    val first = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val groups = remember { Catalog.apps.filter { it.listed }.groupBy { it.group } }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    val wanted = query.trim()
    val searching = wanted.length >= 2
    val tvApps by produceState(emptyList<StoreApp>()) { value = TvApps.load(context) }
    val picked = remember(wanted, searching) { if (searching) TvApps.search(wanted, Catalog.apps) else emptyList() }
    val open = remember(wanted, searching, tvApps) { if (searching) TvApps.search(wanted, tvApps).take(MAX_RESULTS) else emptyList() }
    var storeMissing by remember(wanted) { mutableStateOf(false) }
    var everything by remember { mutableStateOf(false) }
    // The search box cannot take the highlight until a row has had it, so the keyboard never opens by itself.
    var armed by remember { mutableStateOf(false) }

    @Composable
    fun Row(app: StoreApp, modifier: Modifier) {
        val here = installed[app.pkg]
        StoreRow(
            app = app,
            installed = here != null,
            state = Installer.states[app.pkg],
            fromStore = app.source is Source.Store,
            modifier = modifier,
            onClick = { if (here != null) onOpen(here) else Installer.install(context, app) },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
            PageHeader(
                title = "Get apps",
                detail = "One press installs the newest version, straight from its makers.",
                action = "Done",
                onAction = onDone,
            )
            Spacer(Modifier.height(Tokens.Space.M))
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M)
                    .onFocusChanged { if (it.hasFocus) armed = true },
                contentPadding = PaddingValues(
                    start = Tokens.Space.SafeX,
                    end = Tokens.Space.SafeX,
                    top = Tokens.Space.L,
                    bottom = Tokens.Space.Xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                item("search") {
                    TvfTextField(
                        value = query,
                        onChange = { query = it.take(40) },
                        placeholder = "Search TV apps",
                        // The keyboard's search key puts the keyboard away and moves to the matches.
                        onDone = {
                            keyboard?.hide()
                            if (searching) scope.launch { firstResult.requestWhenReady() }
                        },
                        modifier = Modifier.padding(bottom = Tokens.Space.S).focusProperties { canFocus = armed },
                        action = ImeAction.Search,
                    )
                }
                if (searching) {
                    picked.forEachIndexed { i, app ->
                        item("r-${app.pkg}") {
                            Row(app, Modifier.animateItem().then(if (i == 0) Modifier.focusRequester(firstResult) else Modifier))
                        }
                    }
                    if (open.isNotEmpty()) {
                        item("h-open") { Heading(TvApps.GROUP, top = picked.isNotEmpty()) }
                        open.forEachIndexed { i, app ->
                            item("r-${app.pkg}") {
                                Row(app, Modifier.animateItem().then(if (picked.isEmpty() && i == 0) Modifier.focusRequester(firstResult) else Modifier))
                            }
                        }
                    }
                    item("store-search") {
                        val alone = picked.isEmpty() && open.isEmpty()
                        ActionRow(
                            title = "Search your app store for \u201C$wanted\u201D",
                            detail = if (storeMissing) "Install Aurora Store first, under More apps" else "A store on a TV lists the apps made for a TV",
                            warn = storeMissing,
                            modifier = Modifier.animateItem()
                                .padding(top = if (alone) 0.dp else Tokens.Space.M)
                                .then(if (alone) Modifier.focusRequester(firstResult) else Modifier),
                        ) {
                            val page = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(wanted)))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            storeMissing = runCatching { context.startActivity(page) }.isFailure
                        }
                    }
                } else {
                    groups.entries.forEachIndexed { g, (group, entries) ->
                        item("group-$group") { Heading(group, top = g != 0) }
                        entries.forEachIndexed { i, app ->
                            item(app.pkg) {
                                Row(app, Modifier.animateItem().then(if (g == 0 && i == 0) Modifier.focusRequester(first) else Modifier))
                            }
                        }
                    }
                    if (everything) {
                        item("h-all") { Heading(TvApps.GROUP, top = true) }
                        tvApps.forEach { app -> item("a-${app.pkg}") { Row(app, Modifier.animateItem()) } }
                    } else if (tvApps.isNotEmpty()) {
                        item("all") {
                            ActionRow(
                                title = "Show ${tvApps.size} more open-source TV apps",
                                detail = "Everything F-Droid lists as made for a TV",
                                warn = false,
                                modifier = Modifier.animateItem().padding(top = Tokens.Space.M),
                            ) { everything = true }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.requestWhenReady() }
}

@Composable
private fun Heading(text: String, top: Boolean) {
    Text(
        text,
        style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary),
        modifier = Modifier.padding(top = if (top) Tokens.Space.M else 0.dp, bottom = Tokens.Space.Xxs),
    )
}

/** A row that does one thing, in the same shape as an app's row. */
@Composable
private fun ActionRow(title: String, detail: String, warn: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        val secondary = when {
            active -> Tokens.Colors.Bg.copy(alpha = 0.62f)
            warn -> Tokens.Colors.Warning
            else -> Tokens.Colors.LabelSecondary
        }
        Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalArrangement = Arrangement.Center) {
            Text(title, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StoreRow(app: StoreApp, installed: Boolean, state: InstallState?, fromStore: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(ROW_HEIGHT),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.Bg.copy(alpha = 0.62f) else Tokens.Colors.LabelSecondary
        Row(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(app.name, style = Tokens.Type.Headline.style(primary), maxLines = 1)
                Text(app.blurb, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.L))
            // What the row says changes as the install moves along: fade between them.
            AnimatedContent(
                targetState = Triple(installed, state?.let { it::class }, active),
                transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) },
                contentAlignment = Alignment.CenterEnd,
                label = "status",
            ) { Status(installed, state, fromStore, active, primary, secondary) }
        }
    }
}

@Composable
private fun Status(installed: Boolean, state: InstallState?, fromStore: Boolean, active: Boolean, primary: Color, secondary: Color) {
    val style = Tokens.Type.Callout
    when {
        installed -> Row(verticalAlignment = Alignment.CenterVertically) {
            TvfIcon(Icons.Rounded.Check, if (active) Tokens.Colors.Bg else Tokens.Colors.Protected, 18.dp)
            Spacer(Modifier.width(Tokens.Space.Xs))
            Text(if (active) "Open" else "Installed", style = style.style(primary))
        }
        state is InstallState.Downloading ->
            Text(state.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting", style = style.style(primary))
        state is InstallState.Checking -> Text("Checking it is genuine", style = style.style(primary))
        state is InstallState.Installing -> Text("Installing", style = style.style(primary))
        state is InstallState.Failed -> Text(
            state.reason,
            style = Tokens.Type.Footnote.style(if (active) Tokens.Colors.Bg else Tokens.Colors.Warning),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(320.dp),
        )
        else -> Text(if (fromStore) "Open store" else "Install", style = style.style(if (active) primary else secondary))
    }
}
