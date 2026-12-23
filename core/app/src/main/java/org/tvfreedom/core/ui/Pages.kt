package org.tvfreedom.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Fades what is inside without giving it a layer of its own. A layer the size
 * of a page is a second screen to fill and blend on every frame, which a TV's
 * graphics chip does not have time for. Here each piece is drawn a little
 * see-through instead. [alpha] is read while drawing, so nothing is rebuilt.
 */
fun Modifier.fades(alpha: () -> Float): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    this.alpha = alpha()
}

/** One page on its way in or out. */
private class Leaf<T>(val page: T, shown: Float, val from: Float) {
    /** 0 is gone, 1 is in place. */
    val shown = Animatable(shown)
}

/** Drawn, so that text and pictures reach the graphics chip, but too faint to see. */
private const val WARM = 0.01f

/**
 * Changes from one page to another. The new page is built and drawn once out
 * of sight while the old one stands still, so the move itself has nothing left
 * to wait for. Then the old page leaves and the new one rises into place. The
 * two are never on screen together at full cost.
 *
 * [back] says whether a change goes back: the page then settles from above.
 */
@Composable
fun <T> PageSwitch(page: T, modifier: Modifier = Modifier, back: (from: T, to: T) -> Boolean = { _, _ -> false }, content: @Composable (T) -> Unit) {
    val leaves = remember { mutableStateListOf(Leaf(page, 1f, 0f)) }
    LaunchedEffect(page) {
        val old = leaves.last()
        // Changed again before the last change was over: what was already leaving goes at once.
        while (leaves.size > 1) leaves.removeAt(0)
        if (old.page == page) {
            old.shown.animateTo(1f, ease(ENTER_MS))
            return@LaunchedEffect
        }
        val new = Leaf(page, 0f, if (back(old.page, page)) -1f else 1f)
        leaves.add(new)
        repeat(2) { withFrameNanos { } }
        // Neither page fades all the way: they swap while both are faint, so the screen never blinks empty.
        val swap = if (Effects.simple) 0.5f else 0.3f
        if (!Effects.simple) old.shown.animateTo(swap, ease(LEAVE_MS))
        new.shown.snapTo(swap)
        leaves.remove(old)
        new.shown.animateTo(1f, ease(ENTER_MS))
    }
    Box(modifier) {
        leaves.forEach { leaf ->
            key(leaf) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val t = leaf.shown.value
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = t.coerceAtLeast(WARM)
                        // Whole pixels: text between two pixels has to be drawn anew each frame.
                        translationY = ((1f - t) * leaf.from * RISE.toPx()).roundToInt().toFloat()
                    },
                ) { content(leaf.page) }
            }
        }
    }
}

/**
 * Something small that changes in place, such as the value at the end of a
 * row. The new content replaces the old one and fades in. The first one is
 * simply there, so a list being scrolled does not animate.
 */
@Composable
fun <T> Swap(target: T, modifier: Modifier = Modifier, contentAlignment: Alignment = Alignment.TopStart, content: @Composable (T) -> Unit) {
    val first = remember { target }
    val shown = remember(target) { Animatable(if (target == first) 1f else 0f) }
    LaunchedEffect(shown) { if (shown.value < 1f) shown.animateTo(1f, ease(Tokens.Motion.StandardMs)) }
    Box(modifier.fades { shown.value }, contentAlignment = contentAlignment) { content(target) }
}

private val RISE = 14.dp
private const val LEAVE_MS = 90
private const val ENTER_MS = 200

/** By now a page change is over. Work that can wait until a new page is in place waits this long. */
const val PageSettledMs = LEAVE_MS + ENTER_MS + 60L
