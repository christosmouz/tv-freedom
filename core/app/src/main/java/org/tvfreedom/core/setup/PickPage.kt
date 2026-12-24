package org.tvfreedom.core.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.store.InstallState
import org.tvfreedom.core.store.Installer
import org.tvfreedom.core.store.Source
import org.tvfreedom.core.store.StoreApp
import org.tvfreedom.core.store.TvApps
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** Apps for this TV, a shelf for each thing people do with one. */
@Composable
fun AppsPage(progress: Progress, apps: List<TvApp>, onNext: () -> Unit, onBack: () -> Unit, more: List<Action>) {
    val context = LocalContext.current
    val storeOnTv = remember(apps) { SetupApps.storeOnTv(context) }
    // Decided once: the store arriving halfway must not move the tiles about.
    val groups = remember { setupApps(storeOnTv) }
    PickPage(
        progress, "Pick your apps",
        "Our pick is ticked. Go up to choose for yourself. More are in Settings, Your apps, Get apps.",
        groups, apps, storeOnTv, onNext, listOf(Action("Back", onBack)) + more,
    )
}

/**
 * What someone with a server at home may want: the apps that reach it and a
 * VPN. It looks for nothing on the network and puts nothing on Home.
 */
@Composable
fun ServerPage(apps: List<TvApp>, onDone: () -> Unit) {
    val context = LocalContext.current
    val homeAssistant by produceState<StoreApp?>(null) { value = TvApps.load(context).firstOrNull { it.pkg == HOME_ASSISTANT } }
    PickPage(
        null, "Apps for your server",
        "Each one asks for your server's address when you first open it.",
        serverApps(homeAssistant), apps, remember(apps) { SetupApps.storeOnTv(context) }, onDone, emptyList(),
    )
}

/**
 * A page of apps to tick. The first button installs what is ticked, then opens
 * the app store's page for each app that only a store has, one press each,
 * and then goes on.
 */
@Composable
private fun PickPage(
    progress: Progress?,
    title: String,
    body: String,
    groups: List<AppGroup>,
    apps: List<TvApp>,
    storeOnTv: Boolean,
    onNext: () -> Unit,
    more: List<Action>,
) {
    val context = LocalContext.current
    val here = remember(apps) { apps.map { it.packageName }.toSet() }
    val queued = SetupApps.queue.map { it.pkg }.toSet()
    val wanted = groups.flatMap { it.apps }.filter { it.pkg !in here && it.pkg !in queued && SetupApps.ticked(it) }
    val direct = wanted.filter { it.source !is Source.Store }
    val fromStore = if (storeOnTv) wanted.filter { it.source is Source.Store && it.pkg !in SetupApps.opened }.firstOrNull() else null
    val first = remember { FocusRequester() }
    val nothingYet = wanted.isEmpty() && queued.isEmpty() && groups.none { g -> g.apps.any { it.pkg in here } }
    // With nothing picked, the picking comes first. Otherwise the way on does.
    val startOnContent = remember { progress == null || nothingYet }
    val next = Action(
        when {
            progress == null -> "Done"
            nothingYet -> "Skip"
            else -> "Continue"
        },
        onNext,
    )
    val get = when {
        direct.isNotEmpty() -> Action(if (direct.size == 1) "Install ${direct[0].name}" else "Install ${direct.size} apps") { SetupApps.install(context, direct) }
        fromStore != null -> Action("Open the store for ${fromStore.name}") { SetupApps.openStore(context, fromStore) }
        else -> null
    }
    LaunchedEffect(Unit) { if (startOnContent) first.requestWhenReady() }
    SetupPage(
        progress, title, body,
        actions = listOfNotNull(get, next) + more,
        startOnContent = startOnContent,
        padContent = false,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.Xs, bottom = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.Xs, bottom = Tokens.Space.M),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            groups.forEachIndexed { g, group ->
                item(key = group.title, span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        group.title,
                        style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary),
                        modifier = Modifier.padding(top = if (g == 0) 0.dp else Tokens.Space.Xs),
                    )
                }
                group.apps.forEachIndexed { i, app ->
                    item(key = app.pkg) {
                        val installed = app.pkg in here
                        PickTile(
                            app.name,
                            detail(app, installed, app.pkg in queued, storeOnTv),
                            installed || app.pkg in queued || SetupApps.ticked(app),
                            if (g == 0 && i == 0) Modifier.focusRequester(first) else Modifier,
                        ) {
                            when {
                                installed || app.pkg in queued -> Unit
                                app.pkg in SetupApps.opened -> SetupApps.openStore(context, app)
                                else -> SetupApps.tick(app, !SetupApps.ticked(app))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun detail(app: StoreApp, installed: Boolean, queued: Boolean, storeOnTv: Boolean): String {
    val state = Installer.states[app.pkg]
    return when {
        installed -> "Installed"
        state is InstallState.Downloading -> state.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting"
        state is InstallState.Checking -> "Checking it is genuine"
        state is InstallState.Installing -> "Installing"
        app.source is Source.Store && !storeOnTv -> "Needs an app store. Get Aurora Store first"
        app.source is Source.Store && app.pkg in SetupApps.opened -> "Not installed yet. Press to try again"
        state is InstallState.Failed -> state.reason
        queued -> "Next in line"
        else -> app.blurb
    }
}

/** One thing to tick. */
@Composable
private fun PickTile(title: String, detail: String, ticked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(64.dp.forText),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.03f,
        ring = false,
    ) { active ->
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.M), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Tokens.Type.Headline.style(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label), maxLines = 1)
                Text(
                    detail,
                    style = Tokens.Type.Callout.style(if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(Tokens.Space.M))
            Tick(ticked, dark = active)
        }
    }
}
