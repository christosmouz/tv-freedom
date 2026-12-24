package org.tvfreedom.core.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import kotlinx.coroutines.delay
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What a row found on the TV. */
enum class Found {
    /** Closed, as read from the TV. */
    Closed,
    Open,
    /** Nothing to count: an action, a choice, a way to another page, or something only the owner can tell. */
    None,
}

/**
 * What is closed on this TV, what is still open, and a way to close it.
 * Every state on the page is read from the TV, never remembered. The rows and what they do are in [LockWork].
 */
@Composable
fun LockdownScreen(resumes: Int, onCleanup: () -> Unit, onCutOff: () -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    // A row that asks for a second press before it does something the owner may regret.
    var armed by remember { mutableStateOf<String?>(null) }
    // The main action first shows what it will do.
    var review by remember { mutableStateOf(false) }
    BackHandler(review) { review = false }
    val state = LockWork.state
    val busy = LockWork.busy

    LaunchedEffect(resumes) { TvShell.questionClosed() }
    // Once a visit. Answering Android's question brings the page back to the front, and a no must not ask again.
    var tried by remember { mutableStateOf(false) }
    LaunchedEffect(resumes) {
        LockWork.look(context)
        if (!tried && LockWork.state?.debugOn == true && TvShell.state != TvShell.State.Ready && TvShell.listening() && TvShell.allowedBefore(context)) {
            tried = true
            TvShell.connect(context)
            LockWork.look(context)
        }
    }
    LaunchedEffect(state != null, review) { if (state != null) first.requestWhenReady() }
    LaunchedEffect(armed) {
        if (armed != null) {
            delay(8_000)
            armed = null
        }
    }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    // Told by whoever saw them on again, which can be long before this page looks.
    val ranOut = Cleanup.ranOut
    val before = remember { ranOut }
    LaunchedEffect(ranOut) {
        if (ranOut == before) return@LaunchedEffect
        LockWork.look(context)
        LockWork.note = "Time ran out, so the TV put the apps back on"
    }

    // Read again every second, for the time left.
    val page = now.let { LockWork.page(context) }
    fun press(row: LockRow) {
        val sure = armed == row.key
        armed = null
        when {
            row.leads == Leads.Cleanup -> onCleanup()
            row.leads == Leads.CutOff -> onCutOff()
            row.leads == Leads.Nowhere -> {}
            row.key == LockWork.ALL -> review = true
            row.ask != null && !sure -> armed = row.key
            else -> LockWork.press(context, row.key, sure)?.let { LockWork.note = it }
        }
    }

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Lock down this TV",
            detail = when {
                page == null -> "Reading this TV"
                busy != null -> "Working"
                else -> LockWork.note ?: "${page.summary}. Read from this TV"
            },
            action = "Done", onAction = onDone,
        )
        Spacer(Modifier.height(Tokens.Space.M))
        if (review && state != null) Review(
            state, first,
            onGo = {
                review = false
                LockWork.press(context, LockWork.ALL, sure = true)
            },
            onBack = { review = false },
        )
        else LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).fadeEdges(top = Tokens.Space.M),
            contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.L, bottom = Tokens.Space.Xxl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            @Composable
            fun Row(row: LockRow, modifier: Modifier = Modifier) = Line(row, busy == row.key, armed == row.key, modifier) { press(row) }
            // The actions sit in one fixed block, so the list below never jumps when they change.
            item("top") {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) { page?.top.orEmpty().forEachIndexed { i, row -> Row(row, if (i == 0) Modifier.focusRequester(first) else Modifier) } }
            }
            page?.parts.orEmpty().forEach { part ->
                item("h:" + part.title) {
                    Column(Modifier.padding(top = Tokens.Space.L, bottom = Tokens.Space.Xxs)) {
                        Text(part.title, style = Tokens.Type.Title3.style())
                        Text(part.about, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary))
                    }
                }
                items(part.rows, key = { it.key }) { row -> Row(row) }
            }
        }
    }
}

/** What the main action will do, and what may stop working, before anything is changed. */
@Composable
private fun Review(s: LockState, first: FocusRequester, onGo: () -> Unit, onBack: () -> Unit) {
    val (does, risks) = LockWork.review(s)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
    ) {
        Line(LockRow("go", "Do it", "Your apps, the phone remote and the Home and mic buttons stay as they are"), false, false, Modifier.focusRequester(first), onGo)
        Line(LockRow("no", "Not now", "Changes nothing. You can also choose one by one"), false, false, onClick = onBack)
        Row(Modifier.padding(top = Tokens.Space.L), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xl)) {
            for ((title, lines) in listOf("What it does" to does, "What may stop working" to risks)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                    Text(title, style = Tokens.Type.Title3.style())
                    lines.forEach { Text(it, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary)) }
                }
            }
        }
    }
}

@Composable
private fun Line(row: LockRow, working: Boolean, armed: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = RoundedCornerShape(Tokens.Radius.Card),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.02f,
        ring = false,
    ) { active ->
        val primary = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        val secondary = if (active) Tokens.Colors.OnHighlightSecondary else Tokens.Colors.LabelSecondary
        Row(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(row.title, style = Tokens.Type.Headline.style(primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = if (armed) row.ask.orEmpty() else row.detail
                if (detail.isNotEmpty()) Text(detail, style = Tokens.Type.Footnote.style(secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(Tokens.Space.L))
            Swap((if (working) "Working" else if (armed) "Press again" else row.status) to (if (working || armed) Found.None else row.found), contentAlignment = Alignment.CenterEnd) { (text, found) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (found == Found.Closed) {
                        TvfIcon(Icons.Rounded.Check, if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Protected, 18.dp)
                        Spacer(Modifier.width(Tokens.Space.Xs))
                    }
                    val color = when {
                        active -> primary
                        found == Found.Open -> Tokens.Colors.Warning
                        found == Found.Closed -> primary
                        else -> secondary
                    }
                    Text(text, style = Tokens.Type.Callout.style(color), maxLines = 1)
                }
            }
        }
    }
}
