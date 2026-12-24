package org.tvfreedom.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * For something to read with nothing in it to press. When there is more than
 * fits, for example with large text, it takes the highlight, and up and down
 * move what is inside. When all of it fits, nothing is different.
 */
@Composable
fun Modifier.reads(shape: Shape, scroll: ScrollState = rememberScrollState()): Modifier {
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val more = scroll.maxValue in 1 until Int.MAX_VALUE
    return this
        .border(2.dp, if (focused) Tokens.Colors.FocusRing else Color.Transparent, shape)
        .onKeyEvent { e ->
            val by = when (e.key) {
                Key.DirectionDown -> if (scroll.canScrollForward) 1 else 0
                Key.DirectionUp -> if (scroll.canScrollBackward) -1 else 0
                else -> 0
            }
            if (by != 0 && e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(by * scroll.viewportSize * 0.6f) }
            by != 0
        }
        .focusable(more, interaction)
        // Text that goes on below the edge fades there, so it is clear that there is more.
        .then(if (more) Modifier.fadeEdges(top = if (scroll.canScrollBackward) 16.dp else 0.dp, bottom = if (scroll.canScrollForward) 28.dp else 0.dp) else Modifier)
        .verticalScroll(scroll)
}
