package org.tvfreedom.core.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.setup.FavoritesPicker
import org.tvfreedom.core.ui.ControlHeight
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What a press on an app does on the Your apps page. */
private enum class Job(val title: String, val detail: String) {
    Favorites("Favorites", "Picked apps sit in the top row of Home, in the order you pick them."),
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
            AnimatedContent(
                targetState = job,
                transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs, 40)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) },
                modifier = Modifier.weight(1f),
                label = "job",
            ) { current ->
                when (current) {
                    Job.Favorites -> FavoritesPicker(visible, prefs.favorites, { prefs.toggleFavorite(it.packageName) }, focusFirst = false)
                    Job.Hide -> FavoritesPicker(apps, prefs.hidden.toList(), { prefs.toggleHidden(it.packageName) }, focusFirst = false)
                    Job.Uninstall -> FavoritesPicker(removable, emptyList(), onUninstall, focusFirst = false)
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
        activeColor = Tokens.Colors.Label,
        activeScale = 1.05f,
        ring = false,
        onActive = onChoose,
    ) { active ->
        Box(Modifier.height(ControlHeight).padding(horizontal = Tokens.Space.L), contentAlignment = Alignment.Center) {
            val color = when {
                active -> Tokens.Colors.Bg
                chosen -> Tokens.Colors.Label
                else -> Tokens.Colors.LabelSecondary
            }
            Text(title, style = Tokens.Type.Headline.style(color), maxLines = 1)
        }
    }
}
