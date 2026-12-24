package org.tvfreedom.core.dream

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.dream.scenes.Art
import org.tvfreedom.core.dream.scenes.NumeralsArt
import org.tvfreedom.core.dream.scenes.sway
import org.tvfreedom.core.home.BigClock
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.photos.PhotoFeed
import org.tvfreedom.core.photos.PhotoWall
import org.tvfreedom.core.ui.Inter
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.weather.Report
import org.tvfreedom.core.weather.Weather
import org.tvfreedom.core.weather.degrees
import org.tvfreedom.core.weather.describe
import org.tvfreedom.core.weather.outlook
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Seconds since the scene started, moving on at a steady pace the TV can keep.
 *
 * It begins at 30 steps a second, which is plenty for movement this slow. A
 * TV that misses many of them gets 20, then 15: evenly slow looks calm, and a
 * step dropped here and there does not. Between steps nothing runs.
 */
@Composable
internal fun rememberTicker(): State<Double> {
    val seconds = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(Unit) {
        var pace = 0
        var last = withFrameNanos { it }
        val start = last
        var steps = 0
        var late = 0
        while (true) {
            val wait = PACES[pace]
            delay((wait * 1000 - 13).toLong())
            var now: Long
            do now = withFrameNanos { it } while (now - last < (wait - 0.006) * 1e9)
            val took = (now - last) / 1e9
            last = now
            seconds.doubleValue = (now - start) / 1e9
            // The first seconds are spent building the scene and say nothing about the TV.
            if (seconds.doubleValue < 6) continue
            if (took > wait * 1.4) late++
            if (++steps == 120) {
                if (late > 36 && pace < PACES.lastIndex) {
                    pace++
                    Log.i("tvf-dream", "slower steps: ${1 / PACES[pace]} a second")
                }
                steps = 0
                late = 0
            }
        }
    }
    return seconds
}

private val PACES = doubleArrayOf(1 / 30.0, 1 / 20.0, 1 / 15.0)

/** Plays [scene] and lets the light on it follow [light], slowly. [digits] is only used by Numerals. */
@Composable
private fun ScenePicture(scene: Scene, light: Light, seconds: State<Double>, digits: String, narrow: Boolean) {
    val context = LocalContext.current
    var art by remember(scene) { mutableStateOf<Art?>(null) }
    val shown = remember(scene) { Animatable(0f) }
    var size by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val base = remember(scene) { Color(BASE.at(light)) }

    LaunchedEffect(scene, size) {
        val (w, h) = size ?: return@LaunchedEffect
        art = withContext(Dispatchers.Default) {
            scene.art(context).apply {
                prepare(w, h)
                relight(light)
                (this as? NumeralsArt)?.show(digits, narrow)
            }
        }
        shown.animateTo(1f, ease(1200))
    }
    LaunchedEffect(art, digits, narrow) {
        val numerals = art as? NumeralsArt ?: return@LaunchedEffect
        withContext(Dispatchers.Default) { numerals.show(digits, narrow) }
    }
    val last = remember(scene) { arrayOf(light) }
    LaunchedEffect(art, light) {
        val picture = art ?: return@LaunchedEffect
        val from = last[0]
        // When the rain starts or the hour jumps, the scene changes over ten seconds. Otherwise a step is too small to see.
        val steps = if (from.farFrom(light)) 60 else 1
        for (i in 1..steps) {
            val next = if (i == steps) light else from.towards(light, i / steps.toFloat())
            withContext(Dispatchers.Default) { picture.relight(next) }
            last[0] = next
            if (i < steps) delay(160)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val now = this.size.width.toInt() to this.size.height.toInt()
        if (now != size) size = now
        val picture = art
        val t = seconds.value
        if (picture != null) drawIntoCanvas { picture.draw(it.nativeCanvas, t) }
        if (shown.value < 1f) drawRect(base, alpha = 1f - shown.value)
    }
}

/** What is there before a scene is: the colour of the sky outside, so nothing starts from black. */
private val BASE = Tone(0x33498C, 0xD9B7A6, 0x8CC0E6, 0xD79A82, 0xAEBCC6, 0x8B9FAE, 0x44557F)

/** A whole screensaver: the picture, the words over it, and what is playing. */
@Composable
internal fun SceneScreen(scene: Scene, prefs: Prefs, media: NowPlaying) {
    val context = LocalContext.current
    val now by rememberNow()
    LaunchedEffect(Unit) {
        while (true) {
            Weather.refresh(prefs)
            delay(5 * 60_000L)
        }
    }
    val report = if (prefs.weatherPlace == null) null else Weather.shown(now.time)
    val light = remember(now, report, prefs.weatherPlace) { Light.of(now.time, prefs.weatherPlace, report) }
    val seconds = rememberTicker()
    val feed = if (scene == Scene.Photos) remember { PhotoFeed(context.applicationContext) } else null
    if (feed != null) LaunchedEffect(feed) { feed.run() }
    val track = media.track

    Box(Modifier.fillMaxSize()) {
        val photo = feed?.photo
        // The sky stands in until there is a photo, and for as long as there is none.
        var covered by remember { mutableStateOf(false) }
        if (feed == null || (feed.empty && !(covered && photo != null))) {
            ScenePicture(if (feed == null) scene else Scene.Sky, light, seconds, digits(now, prefs.clock24), narrow = track != null)
        } else if (photo == null) {
            Canvas(Modifier.fillMaxSize()) { drawRect(Color(BASE.at(light))) }
        }
        if (feed != null && photo != null) PhotoWall(photo, seconds) { covered = true }
        LaunchedEffect(photo == null) { if (photo == null) covered = false }

        val weather = report.takeIf { prefs.screensaverWeather }
        if (scene == Scene.Numerals) NumeralsWords(now, weather, prefs, seconds, low = track == null)
        else SceneWords(scene, now, weather, prefs, photo?.caption.orEmpty(), seconds, playing = track != null)

        AnimatedVisibility(
            track != null,
            Modifier.align(Alignment.BottomEnd).padding(end = EDGE_X, bottom = EDGE_Y).drifts(seconds),
            enter = fadeIn(ease(600)), exit = fadeOut(ease(600)),
        ) {
            // Keep showing the last track while the card fades out.
            val shown = remember { arrayOfNulls<Track>(1) }
            if (track != null) shown[0] = track
            shown[0]?.let { NowPlayingCard(it, media.lastCommand, CARD) }
        }
    }
}

/** The time as the four digits Numerals shows, or three before ten on a 12-hour clock. */
internal fun digits(now: Date, clock24: Boolean): String = SimpleDateFormat(if (clock24) "HHmm" else "hmm", Locale.US).format(now)

private val EDGE_X = 53.dp
private val EDGE_Y = 43.dp
private val CARD = Color(0xB3283A5C)

/**
 * Words wander slowly, so nothing bright stays on the same pixels. They are
 * drawn once into a picture of their own, and only that picture moves: letters
 * drawn anew at each step would hop from pixel to pixel.
 */
private fun Modifier.drifts(seconds: State<Double>, share: Float = 1f): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
    translationX = sway(seconds.value, 610.0) * 20.dp.toPx() * share
    translationY = sway(seconds.value, 430.0) * 14.dp.toPx() * share
}

private val SHADE = Shadow(Color(0x47000000), Offset(0f, 6f), 44f)

private fun words(size: Float, weight: FontWeight, tracking: Float = 0f, alpha: Float = 1f) = TextStyle(
    fontFamily = Inter,
    fontSize = size.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    color = Color.White.copy(alpha = alpha),
    shadow = SHADE,
    lineHeight = 0.84.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private val Line = words(27f, FontWeight.Medium, alpha = 0.95f).copy(lineHeight = 1.2.em)
private val LineLight = words(27f, FontWeight.Normal).copy(lineHeight = 1.2.em)
private val Degrees = words(71f, FontWeight.Medium, -2.1f)

@Composable
private fun Pixels(content: @Composable () -> Unit) {
    // The drawing is for a screen 960 wide. TVs differ in how many dp they call that.
    val density = LocalDensity.current
    val width = LocalContext.current.resources.displayMetrics.widthPixels
    CompositionLocalProvider(
        LocalDensity provides Density(if (width > 0) width / 960f else density.density, 1f),
        content = content,
    )
}

@Composable
private fun SceneWords(scene: Scene, now: Date, weather: Report?, prefs: Prefs, caption: String, seconds: State<Double>, playing: Boolean) = Pixels {
    Box(Modifier.fillMaxSize()) {
        if (prefs.screensaverTime) {
            // Room around the words for their shadow and for the drift.
            Column(
                Modifier.align(Alignment.BottomStart).drifts(seconds).padding(start = EDGE_X, bottom = EDGE_Y, top = 40.dp, end = 40.dp),
                // The clock's line has empty room under the digits; the date moves up into it.
                verticalArrangement = Arrangement.spacedBy((-16).dp),
            ) {
                BigClock(now, prefs.clock24, if (scene == Scene.Sky) words(148f, FontWeight.SemiBold, -5.7f) else words(131f, FontWeight.SemiBold, -5.7f))
                Text(SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now), style = Line, maxLines = 1, modifier = Modifier.padding(start = 3.dp))
            }
        }
        // What is playing takes this corner while there is something.
        val line = caption.ifEmpty { weather?.let { outlook(it, now.time, prefs.clock24) }.orEmpty() }
        AnimatedVisibility(
            !playing && (weather != null || caption.isNotEmpty()),
            Modifier.align(Alignment.BottomEnd),
            enter = fadeIn(ease(900)), exit = fadeOut(ease(600)),
        ) {
            Column(Modifier.drifts(seconds).padding(end = EDGE_X, bottom = EDGE_Y, top = 40.dp, start = 40.dp), horizontalAlignment = Alignment.End) {
                if (weather != null) Text(degrees(weather.temp, prefs.fahrenheit), style = Degrees, maxLines = 1)
                Text(line, style = LineLight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NumeralsWords(now: Date, weather: Report?, prefs: Prefs, seconds: State<Double>, low: Boolean) = Pixels {
    val style = words(28f, FontWeight.SemiBold).copy(shadow = null, color = Color(0xFFFFF7EE))
    Box(Modifier.fillMaxSize()) {
        if (prefs.screensaverTime) {
            Text(
                SimpleDateFormat("EEE d", Locale.getDefault()).format(now), style = style, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 30.dp).drifts(seconds, 0.6f),
            )
        }
        if (weather != null) {
            Text(
                "${degrees(weather.temp, prefs.fahrenheit)} ${describe(weather.code)}", style = style, maxLines = 1,
                // Beside the date while what is playing has the other corner.
                modifier = (if (low) Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 30.dp) else Modifier.align(Alignment.BottomStart).padding(start = 190.dp, bottom = 30.dp))
                    .drifts(seconds, 0.6f),
            )
        }
    }
}

/** One still of a scene for the picker, drawn by the scene itself. Call off the main thread. */
internal fun still(context: Context, scene: Scene, light: Light, digits: String, width: Int, height: Int): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    scene.art(context).apply {
        prepare(width, height)
        relight(light)
        (this as? NumeralsArt)?.show(digits, false)
        draw(android.graphics.Canvas(out), 9.0)
    }
    return out
}
