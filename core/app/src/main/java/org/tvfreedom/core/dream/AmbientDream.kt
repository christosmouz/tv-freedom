package org.tvfreedom.core.dream

import android.service.dreams.DreamService
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.BigClock
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.Effects
import org.tvfreedom.core.ui.Inter
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.TvfTheme
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.weather.Weather
import org.tvfreedom.core.weather.WeatherGlyph
import org.tvfreedom.core.weather.degrees
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.random.Random

/**
 * The screensaver: the time, the date and, when something is playing, what it
 * is, with the remote still working as a transport.
 *
 * While media is on screen, OK plays or pauses and left/right skip, and the
 * TV stays asleep. Any other button wakes it. With nothing playing, every
 * button wakes it.
 */
class AmbientDream : DreamService(), LifecycleOwner, SavedStateRegistryOwner {

    // A service has no lifecycle of its own for Compose to follow, so it gets one.
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    private lateinit var media: NowPlaying

    override fun onCreate() {
        super.onCreate()
        Effects.measure(this)
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
        media = NowPlaying(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true // so the remote can drive playback
        isFullscreen = true
        window.setBackgroundDrawable(null) // the picture behind the clock covers it
        val prefs = Prefs.of(this)
        Weather.refresh(prefs) // what is known already is there from the first picture on
        setContentView(
            ComposeView(this).apply {
                setViewTreeLifecycleOwner(this@AmbientDream)
                setViewTreeSavedStateRegistryOwner(this@AmbientDream)
                setContent { TvfTheme { Screensaver(prefs, media) } }
            },
        )
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        showing = this
        registry.currentState = Lifecycle.State.RESUMED
        media.start()
    }

    override fun onDreamingStopped() {
        showing = null
        media.stop()
        registry.currentState = Lifecycle.State.CREATED
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            // Volume works as always and does not wake the TV.
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE ->
                return super.dispatchKeyEvent(event)
        }
        val command = media.commandFor(event)
        // Both halves of the press are swallowed, so it never reaches the app underneath.
        if (event.action == KeyEvent.ACTION_UP) {
            if (command != null) media.send(command) else finish()
        }
        return true
    }

    companion object {
        @Volatile private var showing: AmbientDream? = null

        /** Whether this screensaver is what the TV shows now. */
        val isShowing get() = showing != null

        /**
         * Ends the screensaver when a button has opened something. Since Android 14 it stays on top of whatever opens,
         * and a button taken by [org.tvfreedom.core.home.HomeKeyService] never reaches it.
         */
        fun leave() { showing?.finish() }
    }
}

/** What a button means while something is playing. Null when it means nothing, and then it wakes the TV. */
internal fun NowPlaying.commandFor(event: KeyEvent): Transport? = if (track == null) null else when (event.keyCode) {
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
    -> Transport.Toggle
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Transport.Next
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> Transport.Previous
    else -> null
}

/** The screensaver the owner chose. */
@Composable
internal fun Screensaver(prefs: Prefs, media: NowPlaying) {
    val scene = Scene.byId(prefs.screensaver)
    if (scene == Scene.Ambient) AmbientScreen(prefs, media) else SceneScreen(scene, prefs, media)
}

private val ClockStyle = TextStyle(
    fontFamily = Inter,
    fontSize = 96.sp,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-2.5).sp,
    color = Tokens.Palettes.Home.Label,
)

@Composable
private fun AmbientScreen(prefs: Prefs, media: NowPlaying) {
    val now by rememberNow()
    val track = media.track
    val weather = Weather.shown(now.time).takeIf { prefs.screensaverWeather }
    LaunchedEffect(Unit) {
        while (true) {
            Weather.refresh(prefs)
            delay(5 * 60_000L)
        }
    }

    // Drift through the looks, starting from the owner's.
    var look by remember { mutableIntStateOf(Looks.all.indexOf(Looks.byId(prefs.look)).coerceAtLeast(0)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(LOOK_MS)
            look = (look + 1) % Looks.all.size
        }
    }
    // Nothing stays on the same pixels for long: kind to OLED panels.
    val drift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(DRIFT_MS)
            drift.animateTo(
                Offset(Random.nextInt(-28, 29).toFloat(), Random.nextInt(-18, 19).toFloat()),
                tween(8_000),
            )
        }
    }

    // Darker and calmer than Home: this is on while nobody is watching.
    Backdrop(Looks.all[look], dim = 0.3f) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = Tokens.Space.SafeX + 28.dp, vertical = Tokens.Space.SafeY + 28.dp)
                .graphicsLayer {
                    translationX = drift.value.x.dp.toPx()
                    translationY = drift.value.y.dp.toPx()
                },
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                if (prefs.screensaverTime) BigClock(now, prefs.clock24, ClockStyle)
                Row(Modifier.padding(start = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (prefs.screensaverTime) {
                        Text(
                            SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now),
                            style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary),
                        )
                    }
                    AnimatedVisibility(weather != null, enter = fadeIn(ease(600)), exit = fadeOut(ease(600))) {
                        val kept = remember { arrayOfNulls<org.tvfreedom.core.weather.Report>(1) }
                        if (weather != null) kept[0] = weather
                        kept[0]?.let { w ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (prefs.screensaverTime) Spacer(Modifier.width(Tokens.Space.L))
                                WeatherGlyph(w.code, w.isDay, 26.dp)
                                Spacer(Modifier.width(Tokens.Space.Xs))
                                Text(degrees(w.temp, prefs.fahrenheit), style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(track != null, enter = fadeIn(ease(600)), exit = fadeOut(ease(600))) {
                // Keep showing the last track while the card fades out.
                val shown = remember { arrayOfNulls<Track>(1) }
                if (track != null) shown[0] = track
                shown[0]?.let { NowPlayingCard(it, media.lastCommand) }
            }
        }
    }
}

@Composable
internal fun NowPlayingCard(track: Track, last: Pair<Transport, Long>?, color: Color = Tokens.Colors.Glass) {
    val panel = RoundedCornerShape(Tokens.Radius.Panel)
    Row(
        Modifier
            .width(390.dp)
            .clip(panel)
            .background(color)
            .border(1.dp, Tokens.Colors.GlassStroke, panel)
            .padding(Tokens.Space.M),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val artShape = RoundedCornerShape(Tokens.Radius.Card)
        if (track.art != null) {
            Image(track.art, null, Modifier.size(104.dp).clip(artShape), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.size(104.dp).clip(artShape).background(Tokens.Colors.Fill), contentAlignment = Alignment.Center) {
                val quiet = Tokens.Colors.LabelTertiary
                Canvas(Modifier.size(28.dp)) { play(quiet) }
            }
        }
        Spacer(Modifier.width(Tokens.Space.M))
        Column(Modifier.weight(1f)) {
            Text(track.app, style = Tokens.Type.Caption.style(Tokens.Colors.LabelTertiary), maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(track.title, style = Tokens.Type.Headline.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!track.artist.isNullOrBlank()) {
                Text(
                    track.artist,
                    style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(Tokens.Space.S))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
                Glyph(Transport.Previous, last, 18.dp) { skip(it, forward = false) }
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Tokens.Colors.Label),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(Transport.Toggle, last, 14.dp, Tokens.Colors.Bg) { if (track.playing) pause(it) else play(it) }
                }
                Glyph(Transport.Next, last, 18.dp) { skip(it, forward = true) }
            }
        }
    }
}

/** A transport symbol that swells for a moment when its button was just pressed. */
@Composable
private fun Glyph(
    which: Transport,
    last: Pair<Transport, Long>?,
    size: androidx.compose.ui.unit.Dp,
    color: Color = Tokens.Colors.Label,
    draw: DrawScope.(Color) -> Unit,
) {
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(last) {
        if (last?.first == which) {
            pressed = 1
            delay(220)
            pressed = 0
        }
    }
    val scale = animateFloatAsState(if (pressed == 1) 1.35f else 1f, ease(Tokens.Motion.FastMs), label = "glyph")
    Canvas(Modifier.size(size).graphicsLayer { scaleX = scale.value; scaleY = scale.value }) { draw(color) }
}

private fun DrawScope.play(color: Color) {
    val w = size.width
    val h = size.height
    drawPath(
        Path().apply {
            moveTo(w * 0.18f, 0f)
            lineTo(w, h / 2)
            lineTo(w * 0.18f, h)
            close()
        },
        color,
    )
}

private fun DrawScope.pause(color: Color) {
    val bar = Size(size.width * 0.3f, size.height)
    val r = CornerRadius(bar.width * 0.3f)
    drawRoundRect(color, Offset(size.width * 0.08f, 0f), bar, r)
    drawRoundRect(color, Offset(size.width * 0.62f, 0f), bar, r)
}

private fun DrawScope.skip(color: Color, forward: Boolean) {
    val w = size.width
    val h = size.height
    fun x(v: Float) = if (forward) v else w - v
    drawPath(
        Path().apply {
            moveTo(x(0f), h * 0.08f)
            lineTo(x(w * 0.72f), h / 2)
            lineTo(x(0f), h * 0.92f)
            close()
        },
        color,
    )
    val barW = w * 0.16f
    drawRoundRect(color, Offset(if (forward) w - barW else 0f, h * 0.08f), Size(barW, h * 0.84f), CornerRadius(barW * 0.4f))
}

private const val LOOK_MS = 4 * 60_000L
private const val DRIFT_MS = 90_000L
