package org.tvfreedom.core.ui

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * The one curve everything eases on: quick off the mark, then a long soft
 * landing. The same curve as `motion.easing` in design/tokens.json.
 */
val Ease: Easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** A timed change on the shared curve. */
fun <T> ease(ms: Int, delay: Int = 0): TweenSpec<T> = tween(ms, delay, Ease)

/** How anything grows when the highlight lands on it: prompt, with no wobble. */
fun <T> focusSpring(): SpringSpec<T> = spring(Tokens.Motion.SpringDamping, Tokens.Motion.SpringStiffness)

/**
 * Scrolling that glides. Whatever takes the highlight is brought to the same
 * line on screen every time, [pivot] of the way along, so the eye stays put
 * and the content moves under it. Lists stop at their own ends as usual.
 *
 * A spring, not a timed move: holding a direction down sends a new target
 * before the last one is reached, and a spring carries its speed across.
 */
@OptIn(ExperimentalFoundationApi::class)
class GlideScroll(private val pivot: Float) : BringIntoViewSpec {
    override val scrollAnimationSpec: AnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 240f)

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val line = pivot * containerSize
        // If the item would hang off the far edge at that line, show all of it instead.
        val target = if (size <= containerSize && containerSize - line < size) containerSize - size else line
        return offset - target
    }
}

/** Everything scrollable inside [content] glides, keeping the highlight [pivot] of the way along. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Glide(pivot: Float, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides GlideScroll(pivot), content = content)
}

/**
 * How much the screen moves. A TV with little memory also has a slow graphics
 * chip, so there the finishing touches are left out: pages change with one
 * short fade, Home appears all at once, and the glow changes quickly.
 */
object Effects {
    var simple = false
        private set

    fun measure(context: Context) {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        simple = manager.isLowRamDevice || memory.totalMem < SMALL_TV
    }

    /** Sets sold as 2 GB report a little less than that. */
    private const val SMALL_TV = 2_200_000_000L
}
