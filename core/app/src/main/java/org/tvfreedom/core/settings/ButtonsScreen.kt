package org.tvfreedom.core.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import org.tvfreedom.core.home.Buttons
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady

/** Press a button on the TV's own remote, then pick what it opens. */
@Composable
fun ButtonsScreen(apps: List<TvApp>, onControl: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var button by remember { mutableStateOf<Buttons.Pressed?>(null) }
    val listening = remember { HomeKeyService.enabled(context) }
    val first = remember { FocusRequester() }
    remember { Buttons.load(context) }
    BackHandler { if (button != null) button = null else onDone() }
    DisposableEffect(Unit) {
        Buttons.waiting = { button = it }
        onDispose { Buttons.waiting = null }
    }
    LaunchedEffect(button) { first.requestWhenReady() }

    val now = button
    fun nameOf(opens: String) = when (opens) {
        Buttons.SETTINGS -> "TV settings"
        Buttons.TV -> "Left to the TV"
        else -> apps.firstOrNull { it.packageName == opens }?.label ?: "An app that is gone"
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = if (now == null) "Buttons on the remote" else "What should ${now.name} open?",
            detail = when {
                now != null -> "It works from any app."
                !listening -> "tv-freedom does not hear the remote yet. Take control of this TV first."
                else -> "Press a button on the TV's remote, such as YouTube, Netflix or Settings. Then pick what it opens."
            },
            action = if (now == null) "Done" else "Cancel",
            onAction = { if (now == null) onDone() else button = null },
        )
        Spacer(Modifier.height(Tokens.Space.M))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.L, bottom = Tokens.Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            if (now != null) {
                val picked = Buttons.chosen[now.id]?.second
                fun pick(opens: String?) {
                    Buttons.choose(context, now, opens)
                    button = null
                }
                val rows = apps.map { it.packageName to it.label } + listOf(Buttons.SETTINGS to "TV settings", Buttons.TV to "Leave it to the TV")
                rows.forEachIndexed { i, (opens, label) ->
                    item(opens) {
                        ListRow(label, "", if (opens == picked) "Chosen" else "", if (i == 0) Modifier.focusRequester(first) else Modifier) { pick(opens) }
                    }
                }
                if (picked != null) item("forget") { ListRow("Forget this choice", "The button goes back to how it was", "") { pick(null) } }
            } else if (!listening) {
                item("control") { ListRow("Take control of this TV", "One question to answer, once", "", Modifier.focusRequester(first), onClick = onControl) }
            } else {
                val mine = Buttons.chosen.entries.sortedBy { it.value.first }
                if (mine.isEmpty()) item("known") {
                    ListRow("YouTube, streaming and Settings buttons", "Those this TV can name already open what is on this TV", "", Modifier.focusRequester(first)) {}
                }
                mine.forEachIndexed { i, (id, v) ->
                    item(id) {
                        ListRow(v.first, "Press to change", nameOf(v.second), if (i == 0) Modifier.focusRequester(first) else Modifier) { button = Buttons.Pressed(id, v.first) }
                    }
                }
            }
        }
    }
}
