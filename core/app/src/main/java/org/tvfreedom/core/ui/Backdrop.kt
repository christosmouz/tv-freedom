package org.tvfreedom.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

/**
 * A background the owner can pick. Four soft pools of colour over a deep base,
 * one per corner. Dark enough everywhere for white text to stay readable.
 */
data class Look(
    val id: String,
    val name: String,
    val base: Color,
    val topLeft: Color,
    val topRight: Color,
    val bottomLeft: Color,
    val bottomRight: Color,
)

object Looks {
    val Aurora = Look("aurora", "Aurora", Color(0xFF0A0F2C), Color(0xFF2F6BFF), Color(0xFF8B5CF6), Color(0xFF12B5A6), Color(0xFFD946A8))
    val Sunset = Look("sunset", "Sunset", Color(0xFF1C0A1A), Color(0xFFF9731A), Color(0xFFE5386D), Color(0xFF7C3AED), Color(0xFFF2A313))
    val Ocean = Look("ocean", "Ocean", Color(0xFF031523), Color(0xFF0FA5C9), Color(0xFF2456E6), Color(0xFF0F9F7A), Color(0xFF38BDF8))
    val Forest = Look("forest", "Forest", Color(0xFF06150E), Color(0xFF1FAE5B), Color(0xFF0E8F86), Color(0xFF6FA516), Color(0xFFD9A514))
    val Graphite = Look("graphite", "Graphite", Color(0xFF0B0C10), Color(0xFF4B5568), Color(0xFF2B3140), Color(0xFF232733), Color(0xFF3A4152))

    val all = listOf(Aurora, Sunset, Ocean, Forest, Graphite)
    fun byId(id: String): Look = all.firstOrNull { it.id == id } ?: Aurora
}

/**
 * The page background, with everything that belongs to it: the look, a [glow]
 * in some colour rising from the bottom, and a [dim] over the whole.
 *
 * All of it is soft, so it is put together at a quarter of the screen's size
 * and only when something in it changes. The screen itself is then filled once
 * per frame, with one opaque picture, however much is going on in it.
 * [glow] is read while drawing. Looks cross-fade when the choice changes.
 */
@Composable
fun Backdrop(look: Look, glow: () -> Color = { Color.Transparent }, dim: Float = 0f, content: @Composable BoxScope.() -> Unit) {
    val image = remember(look) { renderLook(look) }
    val last = remember { arrayOf(image) }
    // Starts over at 0 when the look changes, with the one before it underneath.
    val from = remember(image) { last[0].also { last[0] = image } }
    val shown = remember(image) { Animatable(if (from === image) 1f else 0f) }
    LaunchedEffect(shown) { if (shown.value < 1f) shown.animateTo(1f, ease(Tokens.Motion.SlowMs)) }
    val small = rememberGraphicsLayer()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val t = shown.value
                val c = glow()
                small.compositingStrategy = CompositingStrategy.Offscreen
                small.blendMode = BlendMode.Src // opaque: nothing under it needs to be read back
                small.record(Density(1f), LayoutDirection.Ltr, IntSize(RENDER_W, RENDER_H)) {
                    if (t < 1f) drawImage(from)
                    drawImage(image, alpha = t)
                    if (c.alpha > 0f) glow(c)
                    if (dim > 0f) drawRect(Color.Black, alpha = dim)
                }
                onDrawBehind {
                    scale(size.width / RENDER_W, size.height / RENDER_H, Offset.Zero) { drawLayer(small) }
                }
            },
        )
        content()
    }
}

/** A wash of one colour from the bottom of the screen. */
private fun DrawScope.glow(c: Color) = drawRect(
    Brush.radialGradient(
        0f to c.copy(alpha = c.alpha * 0.42f),
        0.5f to c.copy(alpha = c.alpha * 0.14f),
        1f to c.copy(alpha = 0f),
        center = Offset(size.width * 0.5f, size.height * 1.05f),
        radius = size.width * 0.62f,
    ),
)

/** A look as an image, at any size: full screen behind a page, or a thumbnail in the picker. */
@Composable
fun LookImage(look: Look, modifier: Modifier = Modifier) {
    Image(
        bitmap = remember(look) { renderLook(look) },
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.FillBounds,
        filterQuality = FilterQuality.Medium,
    )
}

private val rendered = HashMap<String, ImageBitmap>()

/** Soft gradients survive upscaling untouched, so a small render is enough. */
private fun renderLook(look: Look): ImageBitmap = rendered.getOrPut(look.id) {
    val image = ImageBitmap(RENDER_W, RENDER_H)
    CanvasDrawScope().draw(
        Density(1f),
        LayoutDirection.Ltr,
        Canvas(image),
        Size(RENDER_W.toFloat(), RENDER_H.toFloat()),
    ) { drawLook(look) }
    image
}

private const val RENDER_W = 480
private const val RENDER_H = 270

private fun DrawScope.drawLook(look: Look) {
    val (base, tl, tr, bl, br) = listOf(look.base, look.topLeft, look.topRight, look.bottomLeft, look.bottomRight)
    val w = size.width
    val h = size.height
    drawRect(base)
    pool(tl, Offset(w * 0.05f, -h * 0.10f), w * 0.70f, 0.80f)
    pool(tr, Offset(w * 1.00f, h * 0.05f), w * 0.60f, 0.70f)
    pool(bl, Offset(w * 0.10f, h * 1.15f), w * 0.60f, 0.55f)
    pool(br, Offset(w * 0.95f, h * 1.10f), w * 0.55f, 0.50f)
    // Settle the lower half so tiles and labels sit on calmer ground.
    drawRect(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.38f)))
}

private fun DrawScope.pool(color: Color, center: Offset, radius: Float, strength: Float) {
    drawRect(
        Brush.radialGradient(
            0f to color.copy(alpha = color.alpha * strength),
            0.55f to color.copy(alpha = color.alpha * strength * 0.35f),
            1f to Color.Transparent,
            center = center,
            radius = radius,
        ),
    )
}
