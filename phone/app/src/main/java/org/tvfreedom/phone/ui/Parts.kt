package org.tvfreedom.phone.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Acts the moment a finger lands, as a key on a remote does, and tells when it has gone. A screen reader's click
 * comes through [onDown] too.
 */
@Composable
fun Modifier.key(name: String?, onDown: () -> Unit, onUp: () -> Unit = {}, pressed: (Boolean) -> Unit = {}): Modifier {
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    return this
        .semantics {
            if (name != null) contentDescription = name
            role = Role.Button
            onClick { down(); up(); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                pressed(true)
                down()
                // Also when the finger is taken away, or this leaves the screen: a key never stays down.
                try {
                    do { val event = awaitPointerEvent(); event.changes.forEach { it.consume() } } while (event.changes.any { it.pressed })
                } finally {
                    pressed(false)
                    up()
                }
            }
        }
}

/** Acts when the finger lifts, for things that open or choose. */
@Composable
fun Tap(name: String?, onTap: () -> Unit, modifier: Modifier = Modifier, shrink: Float = .94f, enabled: Boolean = true, content: @Composable BoxScope.(Boolean) -> Unit) {
    var down by remember { mutableStateOf(false) }
    val size by animateFloatAsState(if (down) shrink else 1f, spring(dampingRatio = .6f, stiffness = 900f), label = "tap")
    val act by rememberUpdatedState(onTap)
    Box(
        modifier.scale(size)
            .semantics(mergeDescendants = true) {
                if (name != null) contentDescription = name
                role = Role.Button
                if (enabled) onClick { act(); true }
            }
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onPress = { down = true; tryAwaitRelease(); down = false }, onTap = { act() })
            },
        contentAlignment = Alignment.Center,
    ) { content(down) }
}

@Composable
fun RoundButton(icon: Icon, name: String, onTap: () -> Unit, modifier: Modifier = Modifier, back: Color = Color.Transparent, across: Dp = 44.dp, size: Dp = 21.dp, width: Float = 2.3f) {
    val look = LocalLook.current
    Tap(name, onTap, modifier.size(across), shrink = .9f) { down ->
        Box(Modifier.size(across).clip(CircleShape).background(if (down) look.glassHi else back), contentAlignment = Alignment.Center) { Drawn(icon, size, width = width) }
    }
}

/** The one thing to do next is dark; anything else is quiet. */
@Composable
fun BigButton(text: String, onTap: () -> Unit, modifier: Modifier = Modifier, first: Boolean = true) {
    val look = LocalLook.current
    Tap(null, onTap, modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(27.dp)).background(if (first) look.cream else look.glass), shrink = .97f) {
        Words(text, Modifier.padding(horizontal = 20.dp), size = 17.sp, weight = FontWeight.Bold, color = if (first) look.ink else look.label, lines = 1)
    }
}
