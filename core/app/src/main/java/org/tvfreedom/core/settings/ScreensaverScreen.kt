package org.tvfreedom.core.settings

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.dream.Light
import org.tvfreedom.core.dream.Scene
import org.tvfreedom.core.dream.ScreensaverActivity
import org.tvfreedom.core.dream.digits
import org.tvfreedom.core.dream.still
import org.tvfreedom.core.home.clockText
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.photos.Immich
import org.tvfreedom.core.photos.KeptPhotos
import org.tvfreedom.core.photos.PhotoCache
import org.tvfreedom.core.photos.PhotosScreen
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.Glyphs
import org.tvfreedom.core.ui.LookImage
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageSettledMs
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.oneLine
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.weather.Weather

private val CARD_W = 192.dp
private val CARD_H = 108.dp

/** Every screensaver as a small picture of itself. A press chooses it, and Start now shows it. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ScreensaverScreen(prefs: Prefs, onDone: () -> Unit) {
    val context = LocalContext.current
    var photos by rememberSaveable { mutableStateOf(false) }
    if (photos) {
        PhotosScreen(onDone = { photos = false })
        return
    }
    BackHandler(onBack = onDone)
    val now by rememberNow()
    val choices = remember { Choices.of(context) }
    val chosen = Scene.byId(prefs.screensaver)
    var on by remember { mutableStateOf(chosen) }
    val requesters = remember { Scene.entries.associateWith { FocusRequester() } }
    val pictures = remember { mutableStateMapOf<Scene, ImageBitmap>() }
    LaunchedEffect(Unit) {
        requesters.getValue(chosen).requestWhenReady()
        Weather.refresh(prefs)
        // Drawn one after another once the page is in place, each in the light there is outside.
        delay(PageSettledMs)
        val time = System.currentTimeMillis()
        val light = Light.of(time, prefs.weatherPlace, Weather.shown(time))
        val wet = Light(light.sun, light.sunAcross, light.moon, light.moonAcross, light.phase, light.cloud, 1f, 1f, 0f, 0f)
        for (scene in Scene.entries) {
            withContext(Dispatchers.Default) {
                when (scene) {
                    Scene.Ambient -> null
                    Scene.Photos -> (KeptPhotos.all(context).firstOrNull() ?: PhotoCache(context).run { all().firstOrNull()?.let { file(it.id) } })?.let(::small)
                    // The one picture that shows what the scene is for, whatever the weather.
                    Scene.Glass -> still(context, scene, wet, "", 576, 324).asImageBitmap()
                    else -> still(context, scene, light, digits(now, prefs.clock24), 576, 324).asImageBitmap()
                }
            }?.let { pictures[scene] = it }
        }
    }

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        Row(Modifier.padding(horizontal = Tokens.Space.SafeX), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            Text("Screensaver", style = Tokens.Type.LargeTitle.style(), maxLines = 1, modifier = Modifier.weight(1f))
            TvfButton("Start now", { ScreensaverActivity.start(context) })
            TvfButton("Done", onDone)
        }
        val about = if (on == Scene.Photos && !hasPhotos(context)) "Connect your Immich server, or send photos from your phone and keep them" else on.about
        val needsTown = prefs.weatherPlace == null && on in setOf(Scene.Sky, Scene.Glass)
        Swap(if (needsTown) "${on.about.substringBefore(". ")}. Pick your town under Weather first" else about) {
            Text(it, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), maxLines = oneLine(), modifier = Modifier.padding(horizontal = Tokens.Space.SafeX))
        }
        // With large text there is more here than fits.
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L)) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            Scene.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { scene ->
                        SceneCard(
                            scene, scene == chosen, pictures[scene], prefs, clockText(now, prefs.clock24),
                            Modifier.focusRequester(requesters.getValue(scene)),
                            onActive = { on = scene },
                        ) {
                            choices.screensaver.set(scene.id)
                            // Pressed again, or with nothing to show yet: where its photos come from.
                            if (scene == Scene.Photos && (chosen == Scene.Photos || !hasPhotos(context))) photos = true
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(Tokens.Space.L))
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            TvfButton("Show the time: " + if (prefs.screensaverTime) "On" else "Off", choices.screensaverTime::next)
            TvfButton("Show the weather: " + if (prefs.screensaverWeather) "On" else "Off", choices.screensaverWeather::next)
            // The end of the row. Without this, Right would jump up to a card.
            TvfButton("Choose photos", { photos = true }, Modifier.focusProperties { right = FocusRequester.Cancel })
        }
        }
    }
}

private fun hasPhotos(context: android.content.Context) = Immich.ready(context) || KeptPhotos.all(context).isNotEmpty()

/** A photo at the size of a card. */
internal fun small(file: File): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val sample = Integer.highestOneBit((bounds.outWidth / 480).coerceAtLeast(1))
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
private fun SceneCard(
    scene: Scene, chosen: Boolean, picture: ImageBitmap?, prefs: Prefs, time: String,
    modifier: Modifier, onActive: () -> Unit, onClick: () -> Unit,
) {
    Column(Modifier.width(CARD_W)) {
        FocusSurface(
            onClick = onClick,
            modifier = modifier.width(CARD_W).height(CARD_H),
            shape = RoundedCornerShape(Tokens.Radius.Tile),
            color = Tokens.Colors.Fill,
            activeScale = 1.06f,
            lift = true,
            onActive = onActive,
        ) {
            when {
                scene == Scene.Ambient -> LookImage(Looks.byId(prefs.look), Modifier.fillMaxSize())
                picture != null -> Swap(true, Modifier.fillMaxSize()) { Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                scene == Scene.Photos -> Box(Modifier.fillMaxSize().background(PHOTO_COLORS), contentAlignment = Alignment.Center) {
                    TvfIcon(Glyphs.Photos, Color.White, 36.dp)
                }
            }
            if (prefs.screensaverTime && scene != Scene.Numerals && (picture != null || scene == Scene.Ambient)) {
                Text(time, style = Tokens.Type.Title2.style(Tokens.Palettes.Home.Label).copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp), modifier = Modifier.align(Alignment.BottomStart).padding(start = 11.dp, bottom = 6.dp))
            }
        }
        Row(Modifier.padding(top = Tokens.Space.Xs).height(22.dp.forText), verticalAlignment = Alignment.CenterVertically) {
            Text(scene.title, style = Tokens.Type.Callout.style(if (chosen) Tokens.Colors.Label else Tokens.Colors.LabelSecondary), maxLines = 1)
            if (chosen) {
                Spacer(Modifier.width(Tokens.Space.Xs))
                TvfIcon(Icons.Rounded.Check, Tokens.Colors.Label, 18.dp)
            }
        }
    }
}

/** Sea and sky, until there is a photo to show. */
private val PHOTO_COLORS = Brush.verticalGradient(0f to Color(0xFF3F86C4), 0.5f to Color(0xFFA9D3E6), 0.51f to Color(0xFF1F7FA6), 1f to Color(0xFF86D8CF))
