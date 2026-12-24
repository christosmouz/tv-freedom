package org.tvfreedom.phone.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.phone.Finger
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.TvStatus

/** The way a press comes back up, as on the page. */
internal val Spring = CubicBezierEasing(.3f, 1.4f, .5f, 1f)

/** The one hand on this remote: a second finger, on whatever it lands, is a palm or a mistake. */
internal val LocalHand = staticCompositionLocalOf { Finger.Hand() }

/** Follows one finger from where it lands, on the surface or on a key, until it lifts. */
@Composable
private fun Modifier.finger(finger: Finger, target: Finger.Target?, moved: (Offset) -> Unit = {}): Modifier {
    val on by rememberUpdatedState(target)
    return pointerInput(finger) {
        awaitEachGesture {
            val first = awaitFirstDown()
            first.consume()
            moved(first.position)
            if (!finger.down(first.position.x / density, first.position.y / density, first.uptimeMillis, on)) return@awaitEachGesture
            var last = first.uptimeMillis
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val mine = event.changes.firstOrNull { it.id == first.id } ?: break
                    val taken = mine.isConsumed
                    event.changes.forEach { it.consume() }
                    moved(mine.position)
                    last = mine.uptimeMillis
                    val inside = mine.position.x in 0f..size.width.toFloat() && mine.position.y in 0f..size.height.toFloat()
                    if (!mine.pressed) {
                        // The system takes a finger away as one already used up.
                        if (!taken) finger.up(mine.position.x / density, mine.position.y / density, last, inside)
                        break
                    }
                    finger.move(mine.position.x / density, mine.position.y / density, last, inside)
                }
            } finally {
                finger.cancel(last)
            }
        }
    }
}

/** What a finger does that no key does: it steps, wherever it started. */
private open class Steps(val act: () -> Actions) : Finger.Out {
    override fun step(key: Key) = act().press(key)
    override fun ok() = act().press(Key.OK)
    override fun hold() = act().hold(Key.OK) {}
    override fun release() = act().release()
    override fun swiping(on: Boolean) {}
}

/** One big surface: a touch anywhere is OK, a swipe is a step. */
@Composable
fun Surface(actions: Actions, radius: Dp, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val act by rememberUpdatedState(actions)
    var lean by remember { mutableStateOf<Key?>(null) }
    var swiping by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var fired by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(Offset.Zero) }
    val hand = LocalHand.current
    val finger = remember {
        Finger(scope, object : Steps({ act }) {
            private var turn = 0
            override fun step(key: Key) { super.step(key); lean = key; val mine = ++turn; scope.launch { delay(130); if (turn == mine) lean = null } }
            override fun ok() { super.ok(); fired = true; scope.launch { delay(120); fired = false } }
            override fun hold() { held = true; super.hold() }
            override fun release() { held = false; super.release() }
            override fun swiping(on: Boolean) { swiping = on }
        }, hand)
    }
    Box(
        modifier.rim(look, radius).clip(RoundedCornerShape(radius)).background(look.card)
            .drawBehind {
                // The side a step goes to leans in a little.
                val (from, reach) = when (lean) {
                    Key.UP -> Offset(size.width / 2, 0f) to size.width * .7f
                    Key.DOWN -> Offset(size.width / 2, size.height) to size.width * .7f
                    Key.LEFT -> Offset(0f, size.height / 2) to size.width * .45f
                    Key.RIGHT -> Offset(size.width, size.height / 2) to size.width * .45f
                    else -> return@drawBehind
                }
                drawRect(Brush.radialGradient(listOf(look.glassHi, Color.Transparent), from, reach))
            }
            .finger(finger, null) { at = it },
    ) {
        val dot by animateFloatAsState(if (swiping) 1f else 0f, tween(if (swiping) 60 else 250), label = "dot")
        if (dot > 0) Box(Modifier.offset { IntOffset((at.x - 48.dp.toPx()).toInt(), (at.y - 48.dp.toPx()).toInt()) }.size(96.dp).alpha(dot).background(look.glassHi, CircleShape))

        val on = fired || held
        val okSize by animateFloatAsState(if (!on) .7f else if (held) 1.1f else .85f, tween(200), label = "ok")
        val okSeen by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 40 else 300), label = "ok seen")
        Box(Modifier.align(Alignment.Center).size(150.dp).spoken("OK") { act.press(Key.OK) }.scale(okSize).alpha(okSeen).background(look.glassHi, CircleShape))

        // Nothing is drawn for these. A screen reader needs a place to press.
        for ((key, name, place) in listOf(
            Triple(Key.UP, "Up", Alignment.TopCenter), Triple(Key.LEFT, "Left", Alignment.CenterStart),
            Triple(Key.RIGHT, "Right", Alignment.CenterEnd), Triple(Key.DOWN, "Down", Alignment.BottomCenter),
        )) Box(Modifier.align(place).padding(12.dp).size(48.dp).spoken(name) { act.press(key) })
    }
}

/** For a screen reader, whose click has no finger. The one underneath takes the fingers. */
private fun Modifier.spoken(name: String, onTap: () -> Unit) = semantics {
    contentDescription = name
    role = Role.Button
    onClick { onTap(); true }
}

@Composable
private fun rememberTarget(actions: Actions, repeats: Boolean, lit: (Boolean) -> Unit, act: () -> Unit): Finger.Target {
    val now by rememberUpdatedState(actions)
    val does by rememberUpdatedState(act)
    return remember {
        object : Finger.Target {
            override val repeats = repeats
            override fun touched() = now.touched()
            override fun lit(on: Boolean) = lit(on)
            override fun act() = does()
        }
    }
}

@Composable
private fun rememberKeyFinger(actions: Actions): Finger {
    val scope = rememberCoroutineScope()
    val act by rememberUpdatedState(actions)
    val hand = LocalHand.current
    return remember { Finger(scope, Steps { act }, hand) }
}

/** [onKey] runs when a finger lifts that stayed. The tick has been felt by then. */
@Composable
fun BigKey(icon: Icon, name: String, actions: Actions, radius: Dp, modifier: Modifier = Modifier, width: Float = 2.2f, onKey: () -> Unit) {
    val look = LocalLook.current
    var down by remember { mutableStateOf(false) }
    val size by animateFloatAsState(if (down) .95f else 1f, if (down) tween(50) else tween(220, easing = Spring), label = "key")
    Box(
        modifier.spoken(name, onKey).finger(rememberKeyFinger(actions), rememberTarget(actions, false, { down = it }, onKey))
            .scale(size).rim(look, radius).clip(RoundedCornerShape(radius)).background(if (down) look.down else look.card),
        contentAlignment = Alignment.Center,
    ) { Drawn(icon, 29.dp, width = width) }
}

@Composable
fun VolumeKey(status: TvStatus, actions: Actions, radius: Dp, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    // How loud it is, for a moment after it changed.
    var showing by remember { mutableStateOf(false) }
    var was by remember { mutableStateOf(status.loud) }
    LaunchedEffect(status.loud) { if (was != null && status.loud != null && was != status.loud) { showing = true; was = status.loud; delay(1_600); showing = false } else was = status.loud }
    val level by animateFloatAsState(status.loud ?: 0f, tween(120), label = "level")
    val seen by animateFloatAsState(if (showing) 1f else 0f, tween(250), label = "level seen")
    BoxWithConstraints(modifier.rim(look, radius).clip(RoundedCornerShape(radius)).background(look.card)) {
        // One share, .55 of a share, one share, as on the page.
        val middle = max(44.dp, (maxWidth - GAP * 2) * (.55f / 2.55f))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            VolumePart(Icon.MINUS, "Volume down", actions, true, Modifier.weight(1f)) { actions.press(Key.VOLUME_DOWN, true) }
            VolumePart(if (status.muted) Icon.MUTED else Icon.SOUND, if (status.muted) "Sound on" else "Mute", actions, false, Modifier.width(middle)) { actions.press(Key.MUTE, true) }
            VolumePart(Icon.PLUS, "Volume up", actions, true, Modifier.weight(1f)) { actions.press(Key.VOLUME_UP, true) }
        }
        if (seen > 0f) Box(Modifier.align(Alignment.BottomCenter).padding(start = 32.dp, end = 32.dp, bottom = 8.dp).fillMaxWidth().height(4.dp).alpha(seen).background(look.rail, CircleShape)) {
            Box(Modifier.fillMaxWidth(level).height(4.dp).background(look.label, CircleShape))
        }
    }
}

@Composable
private fun VolumePart(icon: Icon, name: String, actions: Actions, repeats: Boolean, modifier: Modifier, onKey: () -> Unit) {
    val look = LocalLook.current
    var down by remember { mutableStateOf(false) }
    val quiet = !repeats
    Box(
        modifier.fillMaxHeight().spoken(name, onKey).finger(rememberKeyFinger(actions), rememberTarget(actions, repeats, { down = it }, onKey))
            .clip(RoundedCornerShape(if (quiet) 26.dp else 0.dp)).background(if (down) look.down else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) { Drawn(icon, if (quiet) 23.dp else 29.dp, color = if (quiet) (if (look.dark) Color(0xFFC3C5CC) else Color(0xFF8A8A92)) else look.label, width = if (quiet) 2f else 2.2f) }
}
