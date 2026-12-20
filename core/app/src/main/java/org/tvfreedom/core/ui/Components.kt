package org.tvfreedom.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

/**
 * The one interactive surface everything is built from. It answers to the
 * remote's D-pad (focus, then OK), to a mouse (hover, then click) and to touch,
 * and shows the same lift for all three: it grows, casts a shadow and gains a
 * ring, on a spring.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Tokens.Radius.Card),
    color: Color = Tokens.Colors.Fill,
    activeColor: Color = color,
    activeScale: Float = Tokens.Motion.FocusScale,
    ring: Boolean = true,
    /** Cast a shadow when active. Only for opaque surfaces: a shadow shows through glass. */
    lift: Boolean = false,
    onActive: () -> Unit = {},
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable BoxScope.(active: Boolean) -> Unit,
) {
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val active = focused || hovered

    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> activeScale * Tokens.Motion.PressScale
            active -> activeScale
            else -> 1f
        },
        animationSpec = focusSpring(),
        label = "scale",
    )
    val elevation by animateDpAsState(if (active && lift) 18.dp else 0.dp, ease(Tokens.Motion.StandardMs), label = "elevation")
    // Read only while drawing, so a colour change repaints the surface without rebuilding what is on it.
    val fill = animateColorAsState(if (active) activeColor else color, ease(Tokens.Motion.FastMs), label = "fill")
    val ringColor = animateColorAsState(
        if (active && ring) Tokens.Colors.FocusRing else Color.Transparent,
        ease(Tokens.Motion.FastMs),
        label = "ring",
    )

    val currentOnActive by rememberUpdatedState(onActive)
    LaunchedEffect(active) { if (active) currentOnActive() }

    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = elevation.toPx()
                this.shape = shape
                clip = true
                ambientShadowColor = Color.Black
                spotShadowColor = Color.Black
            }
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                // Centred on the edge and clipped by the shape, so half of it shows: a 2dp ring.
                val stroke = Stroke(4.dp.toPx())
                onDrawWithContent {
                    drawRect(fill.value)
                    drawContent()
                    val c = ringColor.value
                    if (c.alpha > 0f) drawOutline(outline, c, style = stroke)
                }
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        content = { content(active) },
    )
}

/** Pill button. Quiet glass at rest, solid white with dark text when active. */
@Composable
fun TvfButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(Tokens.Radius.Pill),
        color = Tokens.Colors.Fill,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.05f,
        ring = false,
    ) { active ->
        val content = if (active) Tokens.Colors.Bg else Tokens.Colors.Label
        Row(
            Modifier.height(ControlHeight).padding(horizontal = Tokens.Space.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                TvfIcon(icon, content, 18.dp)
                Spacer(Modifier.width(Tokens.Space.Xs))
            }
            Text(text, style = Tokens.Type.Headline.style(content))
        }
    }
}

/**
 * The top of a full-screen page: the title and its button share one line,
 * centred on each other, with the explanation underneath.
 */
@Composable
fun PageHeader(title: String, detail: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.SafeX)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Tokens.Type.LargeTitle.style(), maxLines = 1, modifier = Modifier.weight(1f))
            TvfButton(action, onAction)
        }
        Text(detail, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
    }
}

/** Every button is this tall, so buttons that sit side by side line up. */
val ControlHeight = 44.dp

/** Round icon-only button, for the home header. */
@Composable
fun TvfIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.size(ControlHeight),
        shape = CircleShape,
        color = Tokens.Colors.Fill,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.12f,
        ring = false,
    ) { active ->
        Image(
            rememberVectorPainter(icon),
            contentDescription = label,
            colorFilter = ColorFilter.tint(if (active) Tokens.Colors.Bg else Tokens.Colors.Label),
            modifier = Modifier.align(Alignment.Center).size(20.dp),
        )
    }
}

/** Fades scrolling content out at the top and bottom edges instead of cutting it off. */
fun Modifier.fadeEdges(top: Dp = Tokens.Space.L, bottom: Dp = 0.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (top > 0.dp) {
            drawRect(
                Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, endY = top.toPx()),
                blendMode = BlendMode.DstIn,
            )
        }
        if (bottom > 0.dp) {
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Black,
                    1f to Color.Transparent,
                    startY = size.height - bottom.toPx(),
                    endY = size.height,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/**
 * Focuses a control that may not be on screen yet. Items in lazy lists and in
 * animated pages attach a frame or two after their parent; asking too early
 * throws, so this waits for the next frame and tries again.
 */
/**
 * True while a mouse or touch is in use instead of the remote. The on-screen
 * keyboard takes every click in the lower part of the screen while it is
 * open, so with a pointer a text field must not open it unasked: the buttons
 * under it would stop answering.
 */
@Composable
fun pointerInUse(): Boolean = LocalInputModeManager.current.inputMode == InputMode.Touch

suspend fun FocusRequester.requestWhenReady() {
    repeat(20) {
        if (runCatching { requestFocus() }.isSuccess) return
        withFrameNanos { }
    }
}

@Composable
fun TvfIcon(icon: ImageVector, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Image(
        rememberVectorPainter(icon),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}


/** The one very large number a page is about: a temperature, a speed. */
val DisplayStyle = TextStyle(
    fontFamily = Inter,
    fontSize = 88.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-2.5).sp,
    color = Tokens.Colors.Label,
)

/** One line of text to type into. The ring lights up while it has the highlight. */
@Composable
fun TvfTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    action: ImeAction = ImeAction.Done,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(Tokens.Radius.Button)
    val stroke by animateColorAsState(
        if (focused) Tokens.Colors.FocusRing else Tokens.Colors.GlassStroke,
        ease(Tokens.Motion.FastMs),
        label = "stroke",
    )
    val focus = LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onChange,
        // A text field keeps the remote's up and down for itself, which on a TV leaves no way
        // out of it. One line has nowhere to move a cursor up or down to, so they move the highlight.
        modifier = modifier.width(420.dp).onPreviewKeyEvent { e ->
            val to = when (e.key) {
                Key.DirectionDown -> FocusDirection.Down
                Key.DirectionUp -> FocusDirection.Up
                else -> null
            }
            if (to == null) false else {
                if (e.type == KeyEventType.KeyDown) focus.moveFocus(to)
                true
            }
        },
        singleLine = true,
        textStyle = Tokens.Type.Title3.style(),
        cursorBrush = SolidColor(Tokens.Colors.Label),
        interactionSource = interaction,
        // Names and towns are not dictionary words, so the keyboard does not correct them.
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = action),
        keyboardActions = KeyboardActions(onDone = { onDone() }, onSearch = { onDone() }),
        decorationBox = { inner ->
            Box(
                Modifier
                    .clip(shape)
                    .background(Tokens.Colors.Fill)
                    .border(2.dp, stroke, shape)
                    .padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.M),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, style = Tokens.Type.Title3.style(Tokens.Colors.LabelTertiary))
                inner()
            }
        },
    )
}
