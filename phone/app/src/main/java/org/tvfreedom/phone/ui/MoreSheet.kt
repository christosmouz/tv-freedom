package org.tvfreedom.phone.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import org.tvfreedom.phone.Screen
import org.tvfreedom.phone.Ui
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.TvApp

/** Apps, which TV, and the one setting. Goes away from the cross, a pull down, or a touch above it. */
@Composable
fun MoreSheet(open: Boolean, ui: Ui, actions: Actions) {
    val look = LocalLook.current
    fun close() = actions.sheet(false)
    AnimatedVisibility(open, enter = fadeIn(tween(300)), exit = fadeOut(tween(300))) {
        Box(Modifier.fillMaxSize().background(Color(16, 16, 24, 87)).pointerInput(Unit) { detectTapGestures { close() } })
    }
    AnimatedVisibility(open, Modifier.fillMaxSize(), enter = slideInVertically(tween(360, easing = CubicBezierEasing(.25f, 1f, .35f, 1f))) { it }, exit = slideOutVertically(tween(300)) { it }) {
        var pull by remember { mutableFloatStateOf(0f) }
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).padding(top = 38.dp), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxSize().offset { IntOffset(0, pull.toInt()) }
                    .clip(RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)).background(look.sheet)
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Row(
                    Modifier.fillMaxWidth().height(76.dp).pointerInput(Unit) {
                        detectVerticalDragGestures(onDragEnd = { if (pull > 110.dp.toPx()) close() else pull = 0f }, onDragCancel = { pull = 0f }) { _, by -> pull = (pull + by).coerceAtLeast(0f) }
                    }.padding(start = 22.dp, end = 22.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val apps = ui.screen == Screen.REMOTE && Can.LAUNCH in ui.status.can
                    Words(if (apps) "Apps" else "Your TVs", Modifier.weight(1f), size = 26.sp, weight = FontWeight.Bold, tracking = (-.019).em)
                    RoundButton(Icon.CROSS, "Close", ::close, back = look.glass)
                }
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).navigationBarsPadding().padding(top = 6.dp, bottom = 20.dp)) {
                    if (ui.screen == Screen.REMOTE && Can.LAUNCH in ui.status.can) {
                        AppGrid(ui) { close(); actions.open(it) }
                        Spacer(Modifier.height(28.dp))
                    }
                    Group {
                        ui.saved.forEach { tv ->
                            var sure by remember(tv.pin) { mutableStateOf(false) }
                            Item({ close(); if (tv.pin != ui.tv?.pin) actions.use(tv) }) {
                                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Words(tv.name, Modifier.weight(1f, fill = false), size = 17.sp, weight = FontWeight.Medium, lines = 1)
                                    if (tv.pin == ui.tv?.pin) Drawn(Icon.CHECK, 21.dp, width = 2.4f)
                                }
                                Tap(if (sure) "Yes, forget ${tv.name}" else "Forget ${tv.name}", { if (sure) { close(); actions.forget(tv) } else sure = true }, Modifier.height(40.dp).clip(CircleShape).background(if (sure) look.cream else Color.Transparent)) {
                                    Words(if (sure) "Forget it" else "Forget", Modifier.padding(horizontal = 12.dp), size = 15.sp, weight = if (sure) FontWeight.SemiBold else FontWeight.Normal, color = if (sure) look.ink else look.dim)
                                }
                            }
                            Line()
                        }
                        Item({ close(); actions.findAnother() }) { Words("Add a TV", size = 17.sp, weight = FontWeight.Medium) }
                    }
                    Group {
                        Item({ actions.setVibrate(!ui.vibrate) }, Modifier.semantics { toggleableState = ToggleableState(ui.vibrate) }) {
                            Words("Vibrate", Modifier.weight(1f), size = 17.sp, weight = FontWeight.Medium)
                            Box(Modifier.padding(end = 10.dp).size(52.dp, 32.dp).background(if (ui.vibrate) Color(0xFF34A35A) else look.rail, CircleShape).padding(3.dp), contentAlignment = if (ui.vibrate) Alignment.CenterEnd else Alignment.CenterStart) {
                                Box(Modifier.size(26.dp).background(Color.White, CircleShape))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Four to a row, as large as there is room for. */
@Composable
private fun AppGrid(ui: Ui, onOpen: (TvApp) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val gap = (maxWidth * .06f).coerceIn(12.dp, 22.dp)
    val each = min(80.dp, (maxWidth - gap * 3) / 4)
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        TvApp.known.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                row.forEach { app ->
                    Column(Modifier.width(each), horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIcon(app, each, ui.opening == app.id) { onOpen(app) }
                        // A name in large text may use the gap beside its picture.
                        Words(app.name, Modifier.padding(top = 7.dp).requiredWidth(each + gap - 4.dp), size = 13.sp, align = TextAlign.Center, lines = 2)
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(content: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(RoundedCornerShape(24.dp)).background(LocalLook.current.card)) { content() }

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(LocalLook.current.line))

@Composable
private fun Item(onTap: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val look = LocalLook.current
    Tap(null, onTap, modifier.fillMaxWidth(), shrink = 1f) { down ->
        Row(
            Modifier.fillMaxWidth().background(if (down) look.glass else Color.Transparent).heightIn(min = 53.dp).padding(start = 20.dp, end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = content,
        )
    }
}
