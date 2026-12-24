package org.tvfreedom.core.remote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import org.tvfreedom.core.settings.Choices
import org.tvfreedom.core.tv.lanAddress
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.QrCode
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.oneLine
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** What Settings says next to "Phone remote". */
fun remoteSummary() = if (RemoteServer.running) "On" else "Off"

/** Switches the phone remote on and shows where to open it and the code to type. */
@Composable
fun RemoteScreen(onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    var on by remember { mutableStateOf(RemoteServer.enabled(context)) }
    val wake = remember { Choices.of(context).wake }
    val address = remember { lanAddress(context) }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    // The code exists only while this page is open: pairing needs someone at the TV.
    PairingCode(on)
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Phone remote",
            detail = "Use a phone or a computer as the TV's remote: buttons, a real keyboard, your apps, and links sent to the TV. Nothing to install on the phone.",
            action = "Done",
            onAction = onDone,
        )
        Column(
            Modifier.fillMaxWidth().fadeEdges(top = 0.dp, bottom = Tokens.Space.L).verticalScroll(rememberScrollState()).padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.Xl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
        ) {
            ListRow("Phone remote", "Only phones on your home network, and only after scanning the square or typing the code", if (on) "On" else "Off", Modifier.focusRequester(first)) {
                // A phone must not switch its own remote off: a press that came from one is not the owner at the TV.
                if (on && RemoteServer.pressedJustNow()) return@ListRow
                on = !on
                RemoteServer.setEnabled(context, on)
                RemoteService.sync(context)
                if (on) RemoteInput.wake(context)
            }
            if (on) {
                // With no phone paired there is nothing to turn the TV on from.
                if (RemoteServer.paired > 0) ListRow("Turn on from the phone", "The TV sleeps more lightly. Uses a little more power.", wake.label, onClick = wake::next)
                Row(Modifier.padding(top = Tokens.Space.M).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
                    if (address != null) QrCode(RemoteServer.scanLink("http://$address:${RemoteServer.PORT}"), Modifier.size(168.dp))
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs, Alignment.CenterVertically)) {
                        if (address == null) Text("Connect the TV to a network first", style = Tokens.Type.Title3.style())
                        else {
                            Text("Point your phone's camera at the square, then open the link it shows.", style = Tokens.Type.Title3.style())
                            Text("Or open this address on the phone and type the code", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), modifier = Modifier.padding(top = Tokens.Space.M))
                            Text("http://$address:${RemoteServer.PORT}    " + RemoteServer.code?.chunked(3)?.joinToString(" ").orEmpty(), style = Tokens.Type.Title3.style(), maxLines = oneLine())
                            Text("On a shared Wi-Fi, do not type passwords here.", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                        }
                    }
                }
                Text(
                    "The first press from a phone may make Android ask on the TV whether to allow debugging: that is how the remote presses buttons. Tick Always allow, then choose Allow.",
                    style = Tokens.Type.Footnote.style(Tokens.Colors.LabelTertiary),
                    modifier = Modifier.padding(top = Tokens.Space.M),
                )
                if (RemoteServer.paired > 0) {
                    ListRow(
                        "Forget all phones",
                        "Every paired phone has to type a code again",
                        if (RemoteServer.paired == 1) "1 paired" else "${RemoteServer.paired} paired",
                        Modifier.padding(top = Tokens.Space.M),
                    ) { RemoteServer.forgetPhones(context) }
                }
            }
        }
    }
}
