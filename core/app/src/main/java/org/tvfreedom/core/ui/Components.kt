package org.tvfreedom.core.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** How lit up a surface is. One of these stands in for a set of animations per surface, which add up in a long list. */
@Stable
class SurfaceMotion {
    /** True while the highlight, a mouse or a finger is on it. */
    var active by mutableStateOf(false)
        private set

    /** 0 at rest, 1 when lit. Read it while drawing only. */
    val light = Animatable(0f)
    internal val scale = Animatable(1f)
    internal var activeScale = 1f

    internal suspend fun follow(interaction: InteractionSource, onActive: () -> Unit, onFocused: suspend () -> Unit) = coroutineScope {
        var focused = false
        var hovered = false
        var pressed = false
        interaction.interactions.collect { i ->
            val hadFocus = focused
            when (i) {
                is FocusInteraction.Focus -> focused = true
                is FocusInteraction.Unfocus -> focused = false
                is HoverInteraction.Enter -> hovered = true
                is HoverInteraction.Exit -> hovered = false
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                else -> return@collect
            }
            val on = focused || hovered
            val size = when {
                pressed -> activeScale * Tokens.Motion.PressScale
                on -> activeScale
                else -> 1f
            }
            if (scale.targetValue != size) launch { scale.animateTo(size, focusSpring()) }
            if (on != active) {
                active = on
                launch { light.animateTo(if (on) 1f else 0f, ease(Tokens.Motion.FastMs)) }
                if (on) onActive()
            }
            if (focused && !hadFocus) launch { onFocused() }
        }
    }
}

/**
 * The one interactive surface everything is built from. It answers to the
 * remote's D-pad (focus, then OK), to a mouse (hover, then click) and to touch,
 * and shows the same lift for all three: it grows, casts a shadow and gains a
 * ring, on a spring.
 *
 * All of that happens while drawing. Nothing is laid out again, and what is on
 * the surface is only rebuilt when it turns active or stops being so.
 */
@OptIn(ExperimentalFoundationApi::class)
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
    /** What holding OK, a finger or the mouse button does. Without it a hold is a press. */
    onHold: (() -> Unit)? = null,
    onActive: () -> Unit = {},
    /** Runs when the highlight lands, and stops if the surface goes away. */
    onFocused: suspend () -> Unit = {},
    motion: SurfaceMotion = remember { SurfaceMotion() },
    content: @Composable BoxScope.(active: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val currentOnActive by rememberUpdatedState(onActive)
    val currentOnFocused by rememberUpdatedState(onFocused)
    // Words change colour halfway, when the plate under them does. Any sooner and they are white on white for a moment.
    val lit by remember(motion) { derivedStateOf { motion.light.value > 0.5f } }
    motion.activeScale = activeScale
    val ringColor = Tokens.Colors.FocusRing
    LaunchedEffect(activeScale) { if (motion.active && motion.scale.targetValue != activeScale) motion.scale.animateTo(activeScale, focusSpring()) }
    LaunchedEffect(interaction) { motion.follow(interaction, { currentOnActive() }, { currentOnFocused() }) }

    val look = if (ring) {
        // A tile: the artwork grows with it, cut to its shape.
        Modifier
            .then(if (lift) Modifier.drawBehind { tileShadow(motion.light.value, motion.scale.value) } else Modifier)
            .graphicsLayer {
                scaleX = motion.scale.value
                scaleY = motion.scale.value
                this.shape = shape
                clip = true
            }
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                // Centred on the edge and clipped by the shape, so half of it shows: a 2dp ring.
                val stroke = Stroke(4.dp.toPx())
                onDrawWithContent {
                    val lit = motion.light.value
                    val fill = if (activeColor == color) color else lerp(color, activeColor, lit)
                    if (fill.alpha > 0f) drawRect(fill)
                    drawContent()
                    if (lit > 0f) drawOutline(outline, ringColor, alpha = lit, style = stroke)
                }
            }
    } else {
        // A row or a button: only the plate behind the words grows. Letters that change size are
        // drawn anew for every step of it, and that is what made moving through a menu stutter.
        Modifier
            .graphicsLayer { }
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                onDrawBehind {
                    val fill = lerp(color, activeColor, motion.light.value)
                    if (fill.alpha > 0f) scale(motion.scale.value) { drawOutline(outline, fill) }
                }
            }
    }
    Box(
        modifier.then(look).then(
            if (onHold == null) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
            else Modifier.okHeld(onClick, onHold).combinedClickable(interactionSource = interaction, indication = null, onLongClick = onHold, onClick = onClick),
        ),
        content = { content(lit) },
    )
}

/** Tells a held OK from a pressed one. Compose itself does that only for a finger and a mouse. */
@Composable
private fun Modifier.okHeld(onClick: () -> Unit, onHold: () -> Unit): Modifier {
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    val pressed = remember { BooleanArray(2) } // OK went down here, and it was held
    return onPreviewKeyEvent { e ->
        if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter && e.key != Key.ButtonA) return@onPreviewKeyEvent false
        val k = e.nativeKeyEvent
        if (e.type == KeyEventType.KeyDown) {
            if (k.repeatCount == 0) {
                pressed[0] = true
                pressed[1] = false
            } else if (pressed[0] && !pressed[1] && (k.isLongPress || k.eventTime - k.downTime >= 400)) {
                pressed[1] = true
                hold()
            }
        } else if (e.type == KeyEventType.KeyUp) {
            val short = pressed[0] && !pressed[1] && !k.isCanceled
            pressed[0] = false
            if (short) click()
        }
        true
    }
}

/**
 * The shadow under a lit tile. It is a soft picture made once and stretched to
 * the tile. A shadow worked out by Android is drawn anew on every frame that
 * the tile grows or moves.
 */
private fun DrawScope.tileShadow(lit: Float, grown: Float) {
    if (lit <= 0f) return
    val w = size.width * grown * SHADOW_W / SHADOW_TILE_W
    val h = size.height * grown * SHADOW_H / SHADOW_TILE_H
    drawImage(
        TileShadow,
        dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2 + size.height * SHADOW_DROP).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        alpha = lit,
    )
}

private const val SHADOW_W = 240
private const val SHADOW_H = 170
private const val SHADOW_TILE_W = 160
private const val SHADOW_TILE_H = 90
private const val SHADOW_DROP = 0.09f

private val TileShadow: ImageBitmap by lazy {
    val bitmap = Bitmap.createBitmap(SHADOW_W, SHADOW_H, Bitmap.Config.ARGB_8888)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x80000000.toInt()
        maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL)
    }
    val x = (SHADOW_W - SHADOW_TILE_W) / 2f
    val y = (SHADOW_H - SHADOW_TILE_H) / 2f
    android.graphics.Canvas(bitmap).drawRoundRect(x, y, x + SHADOW_TILE_W, y + SHADOW_TILE_H, 14f, 14f, paint)
    bitmap.asImageBitmap()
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
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.05f,
        ring = false,
    ) { active ->
        val content = if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label
        Row(
            Modifier.height(ControlHeight.forText).padding(horizontal = Tokens.Space.L),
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
        // Large text makes the button taller, so the words stop before it.
        Text(detail, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(end = if (oneLine() > 1) 112.dp else 0.dp))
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
        activeColor = Tokens.Colors.Highlight,
        activeScale = 1.12f,
        ring = false,
    ) { active ->
        Image(
            rememberVectorPainter(icon),
            contentDescription = label,
            colorFilter = ColorFilter.tint(if (active) Tokens.Colors.OnHighlight else Tokens.Colors.Label),
            modifier = Modifier.align(Alignment.Center).size(20.dp),
        )
    }
}

/**
 * Fades scrolling content out at the top and bottom edges instead of cutting it off.
 *
 * Fading needs a layer to work in. Only the two edges get one: a layer the
 * size of the screen is the most expensive thing a TV's graphics chip can be
 * asked for on every frame of a scroll. What is between them is drawn directly.
 */
fun Modifier.fadeEdges(top: Dp = Tokens.Space.L, bottom: Dp = 0.dp): Modifier = this.drawWithCache {
    val from = top.toPx()
    val to = size.height - bottom.toPx()
    val layer = Paint()
    val fadeIn = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = from)
    val fadeOut = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = to, endY = size.height)
    onDrawWithContent {
        fun edge(start: Float, end: Float, mask: Brush) = clipRect(top = start, bottom = end) {
            val canvas = drawContext.canvas
            canvas.saveLayer(Rect(0f, start, size.width, end), layer)
            this@onDrawWithContent.drawContent()
            drawRect(mask, Offset(0f, start), Size(size.width, end - start), blendMode = BlendMode.DstIn)
            canvas.restore()
        }
        clipRect(top = from, bottom = to) { this@onDrawWithContent.drawContent() }
        if (from > 0f) edge(0f, from, fadeIn)
        if (to < size.height) edge(to, size.height, fadeOut)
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
val DisplayStyle: TextStyle
    @Composable @ReadOnlyComposable
    get() = TextStyle(
        fontFamily = Inter,
        fontSize = 88.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-2.5).sp,
        color = Tokens.Colors.Label,
    )

/** One line of text to type into. The ring lights up while it has the highlight. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvfTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    action: ImeAction = ImeAction.Done,
    /** For a web address: the keyboard then shows the keys for one and starts with small letters. */
    address: Boolean = false,
    /** For a key: the keyboard neither suggests nor remembers it. It stays readable, because it is typed with a remote. */
    secret: Boolean = false,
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
    // The cursor starts behind what is there already, so more can be typed and what is there can be deleted.
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    val newest = rememberUpdatedState(Triple(value, onChange, onDone))
    val field = remember {
        object : PhoneTyping.Field {
            override fun add(text: String) = newest.value.let { (now, change) -> change(now + text) }
            override fun delete() = newest.value.let { (now, change) -> change(now.dropLast(if (now.length > 1 && now.last().isLowSurrogate()) 2 else 1)) }
            override fun done() = newest.value.third()
        }
    }
    DisposableEffect(focused) {
        if (focused) PhoneTyping.open(field, org.tvfreedom.core.remote.RemoteServer.pressedJustNow())
        onDispose { PhoneTyping.close(field) }
    }
    val phone = PhoneTyping.led
    // While a phone types, the field takes no keyboard of the TV's.
    InterceptPlatformTextInput(remember(phone) {
        PlatformTextInputInterceptor { request, next -> if (phone) awaitCancellation() else next.startInputMethod(request) }
    }) { BasicTextField(
        value = shown,
        onValueChange = { typed = it; if (it.text != value) onChange(it.text) },
        // A text field keeps the remote's up and down for itself, which on a TV leaves no way
        // out of it. One line has nowhere to move a cursor up or down to, so they move the highlight.
        modifier = modifier.width(420.dp).onPreviewKeyEvent { e ->
            if (phone && e.type == KeyEventType.KeyDown && !org.tvfreedom.core.remote.RemoteServer.pressedJustNow()) PhoneTyping.remoteTakesOver()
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
        keyboardOptions = KeyboardOptions(
            capitalization = if (address || secret) KeyboardCapitalization.None else KeyboardCapitalization.Words,
            autoCorrectEnabled = false,
            keyboardType = if (secret) KeyboardType.Password else if (address) KeyboardType.Uri else KeyboardType.Text,
            imeAction = action,
        ),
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
    ) }
}
