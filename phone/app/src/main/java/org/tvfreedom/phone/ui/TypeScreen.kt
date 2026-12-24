package org.tvfreedom.phone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.tvfreedom.phone.Holder
import org.tvfreedom.phone.Typing
import org.tvfreedom.phone.Ui
import org.tvfreedom.phone.tv.Key

/** The TV wants text: only the words, a few keys to move about, and the phone's own keyboard. */
@Composable
fun TypeScreen(ui: Ui, typing: Typing, actions: Actions) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val tall = maxHeight > 500.dp
    val look = LocalLook.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // The cursor is this phone's own; the words are shared with the TV.
    var field by remember(typing.turn) { mutableStateOf(TextFieldValue(typing.text, TextRange(typing.text.length))) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    Column(Modifier.widthIn(max = 430.dp).imePadding().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // On its side a phone has no height to spare next to its keyboard.
        if (tall) Header(ui, actions, 56.dp, more = false)
        Row(
            Modifier.fillMaxWidth().rim(look, 34.dp).clip(RoundedCornerShape(34.dp)).background(look.card).padding(start = 22.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Words(typing.label ?: "On the TV", size = 14.sp, color = look.dim, lines = 1)
                BasicTextField(
                    field, { val changed = it.text != field.text; field = it; if (changed) actions.type(it.text) },
                    Modifier.fillMaxWidth().height(44.dp).focusRequester(focus).semantics { contentDescription = "Type on the TV" },
                    textStyle = TextStyle(color = look.label, fontFamily = Inter, fontSize = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.018).em),
                    singleLine = true, cursorBrush = SolidColor(Color(0xFF0A7AFF)),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.enter() }),
                ) { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (field.text.isEmpty()) Words("Type or paste", size = 27.sp, color = look.dim, lines = 1)
                        inner()
                    }
                }
            }
            RoundButton(Icon.CROSS, "Close", actions::closeKeyboard, back = look.glass, size = 21.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            SmallKey(Icon.RETURN, "Back", Key.BACK, actions, repeats = false)
            SmallKey(Icon.LEFT, "Left", Key.LEFT, actions)
            SmallKey(Icon.UP, "Up", Key.UP, actions)
            SmallKey(Icon.DOWN, "Down", Key.DOWN, actions)
            SmallKey(Icon.RIGHT, "Right", Key.RIGHT, actions)
            SmallKey(null, "OK", Key.OK, actions, repeats = false)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SmallKey(icon: Icon?, name: String, key: Key, actions: Actions, repeats: Boolean = true) {
    val look = LocalLook.current
    var down by remember { mutableStateOf(false) }
    LaunchedEffect(down) { if (down && repeats) { delay(Holder.AFTER_MS); actions.hold(key) {} } }
    Box(
        Modifier.weight(1f).height(42.dp).key(name, { actions.press(key) }, { if (repeats) actions.release() }) { down = it }
            .clip(RoundedCornerShape(21.dp)).background(if (down) look.down else look.card),
        contentAlignment = Alignment.Center,
    ) { if (icon != null) Drawn(icon, 22.dp) else Words(name, size = 15.sp, weight = FontWeight.SemiBold) }
}
