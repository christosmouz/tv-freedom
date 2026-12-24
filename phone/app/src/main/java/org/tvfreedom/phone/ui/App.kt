package org.tvfreedom.phone.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.tvfreedom.phone.Screen
import org.tvfreedom.phone.Ui

/** [page] draws the TV's own page, and [pageBack] closes what is open on it, or leaves. */
@Composable
fun App(ui: Ui, actions: Actions, pageBack: () -> Unit = {}, page: @Composable () -> Unit = {}) {
    val look = LocalLook.current
    val onPage = ui.screen == Screen.PAGE && ui.page.address != null
    BackHandler(ui.sheet || ui.typing != null || ui.screen == Screen.CODE || onPage || (ui.screen == Screen.FIND && ui.tv != null)) {
        if (ui.sheet) actions.sheet(false) else if (onPage) pageBack() else actions.back()
    }
    // A remote is looked at now and then, and has to be there when it is.
    val view = LocalView.current
    val awake = ui.screen == Screen.REMOTE || onPage
    DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }

    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Box(Modifier.fillMaxSize().background(look.body)) {
        if (onPage) page() else Box(Modifier.fillMaxSize().windowInsetsPadding(bars)) {
            when (ui.screen) {
                Screen.FIND -> FindScreen(ui, actions)
                Screen.CODE -> ui.code?.let { CodeScreen(it, actions) }
                Screen.REMOTE -> if (ui.typing != null) TypeScreen(ui, ui.typing, actions) else RemoteScreen(ui, actions)
                Screen.PAGE -> NoPage(ui, actions)
            }
        }
        if (ui.screen == Screen.REMOTE || ui.screen == Screen.PAGE) MoreSheet(ui.sheet && ui.typing == null, ui, actions)
        Pill(ui.sending?.let { "Sending to the TV, $it%" } ?: ui.note, Modifier.align(Alignment.TopCenter).windowInsetsPadding(bars))
    }
}

/** A word from the app, down from the top for a moment. */
@Composable
private fun Pill(text: String?, modifier: Modifier) {
    val look = LocalLook.current
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val out by animateFloatAsState(if (text != null) 0f else 1f, tween(260), label = "pill")
    if (out == 1f || last.isEmpty()) return
    Box(modifier.offset(y = (-160 * out).dp).padding(top = 8.dp, start = 20.dp, end = 20.dp)) {
        Words(
            last, Modifier.widthIn(max = 390.dp).background(look.cream, RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 11.dp).semantics { liveRegion = LiveRegionMode.Polite },
            size = 15.sp, weight = FontWeight.Medium, color = look.ink, align = TextAlign.Center,
        )
    }
}
