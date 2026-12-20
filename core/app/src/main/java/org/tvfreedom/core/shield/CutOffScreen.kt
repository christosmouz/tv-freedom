package org.tvfreedom.core.shield

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

private val ROW_HEIGHT = 76.dp

/** Pick the apps that get no internet at all. */
@Composable
fun CutOffScreen(apps: List<TvApp>, prefs: Prefs, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val found = remember { Trackers.found(context) }
    val own = remember(apps) {
        val listed = found.map { it.pkg }.toSet()
        apps.filter { it.packageName !in listed }.mapNotNull { Trackers.of(context, it.packageName, it.label) }
            .filter { it.pkg != context.packageName }
    }
    var problem by remember { mutableStateOf<String?>(null) }

    // Android asks the owner once before any app may act as the TV's VPN.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            problem = null
            CutOff.sync(context)
        } else {
            problem = "Android did not allow it, so nothing is cut off yet. Press an app again to retry."
        }
    }

    fun toggle(c: Candidate) {
        if (c.blocker != null) return
        if (c.pkg !in prefs.cutOff && CutOff.otherVpn(context)) {
            problem = "A VPN is connected. Android runs one at a time, so nothing can be cut off while it is on."
            return
        }
        prefs.toggleCutOff(c.pkg)
        val consent = VpnService.prepare(context)
        if (consent == null) {
            problem = null
            CutOff.sync(context)
        } else {
            runCatching { ask.launch(consent) }.onFailure {
                problem = "This TV has no screen for allowing it. Run tvf setup from a computer once."
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
            PageHeader(
                title = "Cut off apps",
                detail = problem ?: "A cut-off app reaches no server at all. Everything else is untouched.",
                action = "Done",
                onAction = onDone,
            )
            Spacer(Modifier.height(Tokens.Space.M))
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
                contentPadding = PaddingValues(
                    start = Tokens.Space.SafeX,
                    end = Tokens.Space.SafeX,
                    top = Tokens.Space.L,
                    bottom = Tokens.Space.Xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                if (found.isNotEmpty()) {
                    item("h-found") { Heading("Tracking found on this TV", top = false) }
                    found.forEachIndexed { i, c ->
                        item(c.pkg) {
                            CutOffRow(c, c.pkg in prefs.cutOff, Modifier.animateItem().then(if (i == 0) Modifier.focusRequester(first) else Modifier)) { toggle(c) }
                        }
                    }
                }
                if (own.isNotEmpty()) {
                    item("h-own") { Heading("Your apps", top = found.isNotEmpty()) }
                    own.forEachIndexed { i, c ->
                        item(c.pkg) {
                            CutOffRow(
                                c, c.pkg in prefs.cutOff,
                                Modifier.animateItem().then(if (found.isEmpty() && i == 0) Modifier.focusRequester(first) else Modifier),
                            ) { toggle(c) }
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

@Composable
private fun CutOffRow(c: Candidate, cut: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tried = CutOff.attempts[c.pkg]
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
        Row(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.name, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when {
                    c.blocker != null -> c.blocker
                    cut && tried != null -> "Tried ${tried.packets} times. Nothing got through"
                    cut && c.alsoCuts.isNotEmpty() -> "Also cuts off ${c.alsoCuts.joinToString()}"
                    else -> c.reason
                }
                // Only when there is something worth saying.
                AnimatedContent(detail, transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) }, label = "detail") { line ->
                    if (line != null) Text(line, style = Tokens.Type.Footnote.style(secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(Tokens.Space.L))
            // The state, the same whether or not the row is selected. OK flips it.
            AnimatedContent(
                targetState = if (c.blocker != null) null else cut,
                transitionSpec = { fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs)) },
                contentAlignment = Alignment.CenterEnd,
                label = "state",
            ) { state ->
                when (state) {
                    null -> Text("Not possible", style = Tokens.Type.Callout.style(secondary))
                    true -> Row(verticalAlignment = Alignment.CenterVertically) {
                        TvfIcon(Icons.Rounded.Check, if (active) Tokens.Colors.Bg else Tokens.Colors.Protected, 18.dp)
                        Spacer(Modifier.width(Tokens.Space.Xs))
                        Text("Cut off", style = Tokens.Type.Callout.style(primary))
                    }
                    false -> Text("Connected", style = Tokens.Type.Callout.style(secondary))
                }
            }
        }
    }
}
