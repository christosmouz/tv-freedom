package org.tvfreedom.core.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.AppTile
import org.tvfreedom.core.home.CheckBadge
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.ControlHeight
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What a press on an app does on the Your apps page. */
private enum class Job(val title: String, val detail: String) {
    Favorites("Favorites", "Picked apps sit in the top row of Home, in the order you pick them. To move an app, hold OK on it at Home."),
    Hide("Hide", "Hidden apps stay installed and keep working. They are just not on Home."),
    Uninstall("Uninstall", "Press an app to remove it and all its data."),
}

/**
 * One grid of the TV's apps for three jobs. The tabs at the top choose what a
 * press does: make it a favorite, hide it, or uninstall it.
 */
@Composable
fun YourAppsScreen(apps: List<TvApp>, prefs: Prefs, onUninstall: (TvApp) -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    var job by rememberSaveable { mutableStateOf(Job.Favorites) }
    val tabs = remember { Job.entries.associateWith { FocusRequester() } }
    // Favorites are picked from what Home shows; a hidden app has to be unhidden first.
    val visible = remember(apps, prefs.hidden) { apps.filterNot { it.packageName in prefs.hidden } }
    val removable = remember(apps) { apps.filter { it.removable } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY, bottom = Tokens.Space.L)) {
            PageHeader("Your apps", job.detail, action = "Done", onAction = onDone)
            Spacer(Modifier.height(Tokens.Space.M))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.SafeX),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                Job.entries.forEach { j ->
                    Tab(j.title, chosen = j == job, modifier = Modifier.focusRequester(tabs.getValue(j))) { job = j }
                }
            }
            PageSwitch(job, Modifier.weight(1f)) { current ->
                when (current) {
                    Job.Favorites -> AppPicker(visible, prefs.favorites, { prefs.toggleFavorite(it.packageName) })
                    Job.Hide -> AppPicker(apps, prefs.hidden.toList(), { prefs.toggleHidden(it.packageName) })
                    Job.Uninstall -> AppPicker(removable, emptyList(), onUninstall)
                }
            }
        }
    }
    LaunchedEffect(Unit) { tabs.getValue(job).requestWhenReady() }
}

/** A tab chooses by being highlighted, so moving sideways along the tabs is enough. */
@Composable
private fun Tab(title: String, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    FocusSurface(
        onClick = onChoose,
        modifier = modifier,
        shape = RoundedCornerShape(Tokens.Radius.Pill),
        color = if (chosen) Tokens.Colors.Fill else Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.05f,
        ring = false,
        onActive = onChoose,
    ) { active ->
        Box(Modifier.height(ControlHeight.forText).padding(horizontal = Tokens.Space.L), contentAlignment = Alignment.Center) {
            val color = when {
                active -> Tokens.Colors.OnHighlight
                chosen -> Tokens.Colors.Label
                else -> Tokens.Colors.LabelSecondary
            }
            Text(title, style = Tokens.Type.Headline.style(color), maxLines = 1)
        }
    }
}

/** Grid of every app; a tick marks the ones that are chosen. */
@Composable
private fun AppPicker(
    apps: List<TvApp>,
    selected: List<String>,
    onToggle: (TvApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(5),
        modifier = modifier.fillMaxWidth().fadeEdges(top = Tokens.Space.M, bottom = Tokens.Space.L),
        contentPadding = PaddingValues(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
    ) {
        items(apps, key = { it.packageName }) { app ->
            AppTile(
                app = app,
                onClick = { onToggle(app) },
                badge = { if (app.packageName in selected) CheckBadge() },
            )
        }
    }
}
