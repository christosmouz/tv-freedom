package org.tvfreedom.core.store

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What Updates says under its title. */
fun updatesSummary(): String = when {
    Updates.checking -> "Checking"
    Updates.available.isNotEmpty() -> "${Updates.available.size} available"
    Updates.checkedAt == 0L -> ""
    Updates.incomplete -> "Could not check everything"
    else -> "Up to date"
}

/** Newer releases of the apps that came from Get apps. A press updates one; the top row updates all. */
@Composable
fun UpdatesScreen(onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val waiting = Updates.available.values.sortedBy { it.app.name.lowercase() }
    LaunchedEffect(Unit) {
        Updates.refresh(context)
        first.requestWhenReady()
    }
    val checked = Updates.checkedAt.takeIf { it > 0 }?.let {
        "Checked " + SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(it))
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Updates",
            detail = when {
                Updates.checking -> "Asking each app's makers for their newest release."
                Updates.incomplete -> "Some sources did not answer. ${checked.orEmpty()}"
                else -> listOfNotNull("Newer releases of the apps you got here, checked the same way as a first install.", checked).joinToString(" ")
            },
            action = "Done",
            onAction = onDone,
        )
        Spacer(Modifier.height(Tokens.Space.M))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.L, bottom = Tokens.Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            item("top") {
                val many = waiting.size > 1
                ListRow(
                    title = when {
                        many -> "Update all ${waiting.size}"
                        Updates.checking -> "Checking"
                        else -> "Check again"
                    },
                    detail = if (waiting.isEmpty() && !Updates.checking) "Everything from Get apps is on its newest release" else "",
                    status = "",
                    modifier = Modifier.focusRequester(first),
                ) {
                    if (many) waiting.forEach { Installer.install(context, it.app) } else Updates.refresh(context, force = true)
                }
            }
            items(waiting, key = { it.app.pkg }) { update ->
                val state = Installer.states[update.app.pkg]
                ListRow(
                    title = update.app.name,
                    detail = "${update.installed}  \u2192  ${update.latest}",
                    status = when (state) {
                        is InstallState.Downloading -> state.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting"
                        is InstallState.Checking -> "Checking it is genuine"
                        is InstallState.Installing -> "Installing"
                        is InstallState.Failed -> state.reason
                        null -> "Update"
                    },
                    modifier = Modifier.animateItem(),
                ) { Installer.install(context, update.app) }
            }
        }
    }
}
