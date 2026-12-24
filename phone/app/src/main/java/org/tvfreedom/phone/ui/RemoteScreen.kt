package org.tvfreedom.phone.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.tvfreedom.phone.Finger
import org.tvfreedom.phone.Ui
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Link
import org.tvfreedom.phone.tv.TvApp

internal val GAP = 10.dp

/** The remote for a TV without tv-freedom. It looks and feels as the page of one that has it. */
@Composable
fun RemoteScreen(ui: Ui, actions: Actions) = CompositionLocalProvider(LocalHand provides remember { Finger.Hand() }) { Remote(ui, actions) }

@Composable
private fun Remote(ui: Ui, actions: Actions) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val can = ui.status.can
    if (maxWidth > maxHeight && maxWidth >= 540.dp) {
        // On its side: the surface under one thumb, the keys under the other.
        Column(Modifier.widthIn(max = 860.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 2.dp, bottom = GAP)) {
            Header(ui, actions, 46.dp)
            Trouble(ui, actions, Modifier.padding(bottom = 8.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (Can.KEYS in can) Surface(actions, 36.dp, Modifier.weight(1.25f).fillMaxHeight())
                Keys(ui, actions, 26.dp, Modifier.weight(1f).fillMaxHeight(), null)
            }
        }
        return@BoxWithConstraints
    }
    val short = maxHeight <= 590.dp
    Column(Modifier.widthIn(max = 430.dp).fillMaxSize().padding(horizontal = 16.dp).padding(bottom = GAP)) {
        Header(ui, actions, if (short) 50.dp else 56.dp)
        Trouble(ui, actions, Modifier.padding(bottom = GAP))
        if (Can.KEYS in can) Surface(actions, if (short) 36.dp else 44.dp, Modifier.fillMaxWidth().weight(1f)) else Box(Modifier.weight(1f))
        Keys(ui, actions, if (short) 26.dp else 32.dp, Modifier.fillMaxWidth().padding(top = GAP), (this@BoxWithConstraints.maxHeight * .106f).coerceIn(54.dp, 74.dp))
    }
}

/** Power, which TV, and everything else. */
@Composable
internal fun Header(ui: Ui, actions: Actions, height: Dp, more: Boolean = true) = Box(Modifier.fillMaxWidth().height(height)) {
    if (Can.POWER in ui.status.can) RoundButton(Icon.POWER, "Power", { actions.press(Key.POWER) }, Modifier.align(Alignment.CenterStart), across = 46.dp, size = 26.dp, width = 2f)
    Column(Modifier.align(Alignment.Center).padding(horizontal = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Words(ui.tv?.name ?: "TV", size = 18.sp, weight = FontWeight.Bold, lines = 1, tracking = (-.011).em)
        val under = when (ui.status.link) {
            Link.READY -> if (ui.status.screenOn == false) "Asleep" else null
            Link.OFF, Link.CONNECTING -> "Connecting"
            Link.NO_ANSWER -> "Not connected"
            Link.PAIR_AGAIN -> "Not paired"
        }
        if (under != null) Words(under, size = 12.5.sp, color = LocalLook.current.dim, lines = 1)
    }
    if (more) RoundButton(Icon.GRID, "Apps and more", { actions.sheet(true) }, Modifier.align(Alignment.CenterEnd), across = 46.dp, size = 26.dp, width = 2f)
}

/** What went wrong, in plain words, and what to do about it. */
@Composable
private fun Trouble(ui: Ui, actions: Actions, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val (text, button, act) = when (ui.status.link) {
        Link.PAIR_AGAIN -> Triple("This TV no longer knows this phone.", "Pair", actions::pairAgain)
        Link.NO_ANSWER -> Triple("The TV does not answer. Is it on, and on the same Wi-Fi?", "Other TV", actions::findAnother)
        else -> return
    }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(look.cream).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Words(text, Modifier.weight(1f).padding(vertical = 6.dp), size = 14.sp, weight = FontWeight.Medium, color = look.ink)
        Tap(null, act, Modifier.height(44.dp).padding(horizontal = 10.dp)) { Words(button, size = 14.sp, weight = FontWeight.Bold, color = look.ink, lines = 1) }
    }
}

/** Large keys that never move. With no [size] they share the height there is. */
@Composable
private fun Keys(ui: Ui, actions: Actions, radius: Dp, modifier: Modifier, size: Dp?) = Column(modifier, verticalArrangement = Arrangement.spacedBy(GAP)) {
    val can = ui.status.can
    val row = if (size != null) Modifier.height(size) else Modifier.weight(1f)
    if (Can.KEYS in can) Row(row, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        val each = Modifier.weight(1f).fillMaxHeight()
        BigKey(Icon.BACK, "Back", actions, radius, each) { actions.press(Key.BACK, true) }
        BigKey(Icon.TV, "Home", actions, radius, each, width = 2f) { actions.press(Key.HOME, true) }
        BigKey(Icon.PLAY, "Play or pause", actions, radius, each) { actions.press(Key.PLAY, true) }
    }
    if (Can.VOLUME in can || Can.TEXT in can) BoxWithConstraints(row.fillMaxWidth()) {
        val third = (maxWidth - GAP * 2) / 3
        val tall = maxHeight
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            if (Can.VOLUME in can) VolumeKey(ui.status, actions, radius, Modifier.weight(1f).fillMaxHeight())
            if (Can.TEXT in can) BigKey(Icon.KEYBOARD, "Keyboard", actions, radius, (if (Can.VOLUME in can) Modifier.size(third, tall) else Modifier.weight(1f).fillMaxHeight()), width = 2f, onKey = actions::openKeyboard)
        }
    }
}

@Composable
fun AppIcon(app: TvApp, size: Dp, opening: Boolean, onTap: () -> Unit) {
    val look = LocalLook.current
    val assets = LocalContext.current.assets
    val picture = remember(app.id) { runCatching { assets.open("icons/${app.id}.webp").use(BitmapFactory::decodeStream).asImageBitmap() }.getOrNull() }
    Tap("Open ${app.name}", onTap, Modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(size * .265f)).background(if (picture == null) letterBack(app) else look.glassHi).alpha(if (opening) .5f else 1f), contentAlignment = Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Words(app.name.take(1), size = (size.value * .42f).sp, weight = FontWeight.Bold, color = Color.White, align = TextAlign.Center)
        }
    }
}

/** For the apps whose picture this project does not have: their first letter. */
private fun letterBack(app: TvApp) = if (app.name.startsWith("Disney")) Color(0xFF0B1F5C) else Color(0xFF2F7CF6)
