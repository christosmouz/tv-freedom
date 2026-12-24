package org.tvfreedom.core.setup

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.reads
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** A button at the bottom of a page. */
class Action(val label: String, val onClick: () -> Unit)

/** How far along setup is. Null on a page that was opened from Settings. */
class Progress(val index: Int, val count: Int)

/**
 * The layout every page of setup shares: progress, title, one explanation,
 * the page's own controls, then the buttons. The first button is always the
 * way on. The highlight starts there unless [startOnContent], and going down
 * from anywhere on the page lands on it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SetupPage(
    progress: Progress?,
    title: String,
    body: String,
    actions: List<Action>,
    startOnContent: Boolean = false,
    padContent: Boolean = true,
    /** The page is only read, or has a button or two: it moves when large text does not fit. */
    reads: Boolean = false,
    primary: FocusRequester = remember { FocusRequester() },
    content: @Composable ColumnScope.() -> Unit,
) {
    LaunchedEffect(Unit) { if (!startOnContent) primary.requestWhenReady() }
    val side = Modifier.padding(horizontal = Tokens.Space.SafeX)
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY, bottom = Tokens.Space.Xl)) {
        if (progress != null) {
            Dots(progress, side)
            Spacer(Modifier.height(Tokens.Space.M))
        }
        Text(title, style = Tokens.Type.LargeTitle.style(), maxLines = 1, modifier = side)
        Spacer(Modifier.height(Tokens.Space.Xxs))
        Text(body, style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary), modifier = side.widthIn(max = 760.dp))
        Spacer(Modifier.height(Tokens.Space.L))
        Column(Modifier.weight(1f).then(if (padContent) side else Modifier).then(if (reads) Modifier.reads(RoundedCornerShape(Tokens.Radius.Card)) else Modifier), content = content)
        Spacer(Modifier.height(Tokens.Space.M))
        Row(
            side.focusProperties { enter = { primary } }.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S),
        ) {
            actions.forEachIndexed { i, a ->
                TvfButton(a.label, a.onClick, if (i == 0) Modifier.focusRequester(primary) else Modifier)
            }
        }
    }
}

/** One piece for each page that asks something, filled up to where setup is. The phone shows the same line. */
@Composable
private fun Dots(progress: Progress, modifier: Modifier) {
    Row(modifier.width(320.dp), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
        repeat(progress.count) { i ->
            val ink by animateColorAsState(if (i <= progress.index) Tokens.Colors.Label else Tokens.Colors.LabelTertiary.copy(alpha = 0.3f), ease(Tokens.Motion.StandardMs), label = "piece")
            Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(ink))
        }
    }
}

/** A round mark: ticked, or empty and waiting. [number] shows in it until it is ticked. */
@Composable
fun Tick(on: Boolean, dark: Boolean = false, number: Int? = null) {
    val ink = if (dark) Tokens.Colors.OnHighlight else Tokens.Colors.Label
    val fill by animateColorAsState(if (on) Tokens.Colors.Protected else Color.Transparent, ease(Tokens.Motion.StandardMs), label = "tick")
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(fill)
            .border(2.dp, if (on) Color.Transparent else ink.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) TvfIcon(Icons.Rounded.Check, Tokens.Colors.Bg, 18.dp)
        else if (number != null) Text("$number", style = Tokens.Type.Callout.style(ink))
    }
}

/** A line that says how something is. Nothing to press. */
@Composable
fun StateLine(on: Boolean, title: String, detail: String, number: Int? = null, quiet: Boolean = false, strong: Boolean = false) {
    Row(
        Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(Tokens.Radius.Card))
            .background(if (strong) Tokens.Colors.Fill else Tokens.Colors.FillSubtle)
            .padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tick(on, number = number)
        Spacer(Modifier.width(Tokens.Space.M))
        Column(Modifier.weight(1f)) {
            Text(title, style = Tokens.Type.Headline.style(if (quiet) Tokens.Colors.LabelSecondary else Tokens.Colors.Label))
            if (detail.isNotEmpty()) Text(detail, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
        }
    }
}
