package org.tvfreedom.phone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.tvfreedom.phone.AppModel
import org.tvfreedom.phone.CodeState
import org.tvfreedom.phone.PageState
import org.tvfreedom.phone.Ui
import org.tvfreedom.phone.protocol.PairingCode

/** The page both first steps share: a round picture, a title, a line of help, and what to do. */
@Composable
internal fun Step(title: String, help: String, back: (() -> Unit)?, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
    val look = LocalLook.current
    Column(
        Modifier.widthIn(max = 430.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 72.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(84.dp).background(look.glass, CircleShape), contentAlignment = Alignment.Center) { Drawn(Icon.TV, 38.dp, width = 1.8f) }
        Words(title, Modifier.padding(top = 22.dp), size = 30.sp, weight = FontWeight.Bold, align = TextAlign.Center, tracking = (-.02).em)
        Words(help, Modifier.padding(top = 10.dp, bottom = 28.dp).widthIn(max = 310.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = look.dim, align = TextAlign.Center)
        content()
    }
    if (back != null) Box(Modifier.widthIn(max = 430.dp).fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) { RoundButton(Icon.BACK, "Back", back, size = 24.dp) }
}

/** A TV with tv-freedom whose page cannot be shown, or not yet. */
@Composable
fun NoPage(ui: Ui, actions: Actions) {
    val name = ui.tv?.name ?: "TV"
    when (ui.page.trouble) {
        null -> Step(name, "Connecting", null) { Looking() }
        PageState.Trouble.NO_ANSWER -> Step(name, "The TV does not answer. Check that it is on, and on the same Wi-Fi as this phone.", null) { BigButton("Other TV", actions::findAnother, first = false) }
        PageState.Trouble.FORGOTTEN -> Step(name, "This TV no longer knows this phone.", null) {
            BigButton("Pair", actions::pairAgain)
            Spacer(Modifier.height(10.dp))
            BigButton("Other TV", actions::findAnother, first = false)
        }
    }
}

/** The part of Android that shows web pages is too old on this phone. */
@Composable
fun OldPhone(name: String, onBrowser: () -> Unit) = Step(name, "This phone is missing an update. In the Play Store, update Android System WebView. Until then the remote works in your browser.", null) {
    BigButton("Open in the browser", onBrowser)
}

@Composable
fun FindScreen(ui: Ui, actions: Actions) {
    val look = LocalLook.current
    var typing by remember { mutableStateOf(false) }
    val help = when {
        ui.found.isNotEmpty() -> "Tap it to connect."
        ui.slow -> "No TV yet. Check that the TV is on, and on the same Wi-Fi as this phone."
        else -> "Looking on your Wi-Fi."
    }
    Step(if (ui.found.size > 1) "Which TV?" else "Your TV", help, if (ui.tv != null) actions::back else null) {
        if (ui.found.isNotEmpty()) Column(Modifier.fillMaxWidth().rim(look, 24.dp).clip(RoundedCornerShape(24.dp)).background(look.card)) {
            ui.found.forEachIndexed { i, tv ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(look.line))
                Tap(null, { actions.choose(tv) }, Modifier.fillMaxWidth(), shrink = 1f) { down ->
                    Row(Modifier.fillMaxWidth().background(if (down) look.glass else Color.Transparent).heightIn(min = 66.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Drawn(Icon.TV, 26.dp)
                        Words(tv.name, Modifier.weight(1f), size = 17.sp, weight = FontWeight.SemiBold, lines = 2)
                        Drawn(Icon.RIGHT, 18.dp, modifier = Modifier.alpha(.6f), width = 2.6f)
                    }
                }
            }
        } else Looking()
        Spacer(Modifier.height(24.dp))
        if (typing) Address(actions)
        else Tap(null, { typing = true }, Modifier.heightIn(min = 48.dp)) { Words("Type the TV's address", Modifier.padding(horizontal = 16.dp), size = 15.sp, weight = FontWeight.SemiBold, color = look.dim) }
    }
}

/** Three dots that take turns. */
@Composable
private fun Looking() {
    val look = LocalLook.current
    val beat = remember { Animatable(0f) }
    LaunchedEffect(Unit) { while (true) { beat.snapTo(0f); beat.animateTo(3f, androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.LinearEasing)) } }
    Row(Modifier.height(66.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i -> Box(Modifier.size(10.dp).alpha(if (beat.value.toInt() == i) 1f else .3f).background(look.label, CircleShape)) }
    }
}

@Composable
private fun Address(actions: Actions) {
    val look = LocalLook.current
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun go() { wrong = !actions.chooseAddress(text) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicTextField(
            text, { text = it; wrong = false },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "The TV's address" },
            textStyle = TextStyle(color = look.label, fontFamily = Inter, fontSize = 17.sp),
            singleLine = true, cursorBrush = SolidColor(Color(0xFF0A7AFF)),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
        ) { inner ->
            Box(Modifier.fillMaxWidth().height(54.dp).background(look.field, RoundedCornerShape(27.dp)).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Words("192.168.1.20", size = 17.sp, color = look.dim)
                inner()
            }
        }
        Words(if (wrong) "That is not an address. It looks like 192.168.1.20." else "On the TV: Settings, Network, then the name of your network.", Modifier.padding(horizontal = 8.dp), size = 14.sp, color = look.dim)
        BigButton("Connect", ::go)
    }
}

@Composable
fun CodeScreen(state: CodeState, actions: Actions) {
    val phase = state.phase
    val name = if (state.tv.name == AppModel.UNNAMED) "the TV" else state.tv.name
    val help = state.message ?: when (phase) {
        CodeState.Phase.ASKING -> "Asking $name for a code."
        CodeState.Phase.TYPE -> if (state.tv.own) "On the TV, open Settings and choose Phone remote. The code is there." else "It is on the TV now."
        CodeState.Phase.CHECKING -> "Checking."
        CodeState.Phase.FAILED -> ""
    }
    Step(if (phase == CodeState.Phase.FAILED) "No answer" else "Type the code", help, actions::back) {
        if (phase == CodeState.Phase.FAILED) BigButton("Try again", actions::retryPairing)
        else CodeBoxes(state, actions)
    }
}

@Composable
private fun CodeBoxes(state: CodeState, actions: Actions) {
    val look = LocalLook.current
    var code by remember(state.wrong) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shake = remember { Animatable(0f) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    LaunchedEffect(state.wrong) {
        if (state.wrong > 0) shake.animateTo(0f, keyframes { durationMillis = 400; -9f at 80; 8f at 160; -5f at 240; 3f at 320 })
    }
    val ready = state.phase != CodeState.Phase.ASKING
    // tv-freedom has a code of digits, Google's has letters too.
    val digits = state.tv.own
    val length = if (digits) AppModel.DIGITS else PairingCode.LENGTH
    BasicTextField(
        TextFieldValue(code, TextRange(code.length)),
        { typed ->
            val next = if (digits) typed.text.filter { it in '0'..'9' }.take(length) else PairingCode.normalize(typed.text)
            if (next != code && state.phase == CodeState.Phase.TYPE) { code = next; if (next.length == length) actions.submitCode(next) }
        },
        Modifier.focusRequester(focus).offset(x = shake.value.dp).alpha(if (ready) 1f else .45f).semantics { contentDescription = if (digits) "Code from the TV, six digits" else "Code from the TV, six letters and numbers" },
        singleLine = true,
        keyboardOptions = if (digits) KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done)
        else KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    ) {
        // The boxes stand in for the text itself.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(length) { i ->
                val now = ready && i == code.length
                Box(
                    Modifier.size(42.dp, 56.dp).background(look.card, RoundedCornerShape(14.dp)).then(if (now) Modifier.border(2.dp, look.label, RoundedCornerShape(14.dp)) else Modifier),
                    contentAlignment = Alignment.Center,
                ) { Words(code.getOrNull(i)?.toString() ?: "", size = 28.sp, weight = FontWeight.SemiBold) }
            }
        }
    }
}
