package org.tvfreedom.core.setup

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.tvfreedom.core.remote.PairingCode
import org.tvfreedom.core.remote.RemoteServer
import org.tvfreedom.core.remote.RemoteService
import org.tvfreedom.core.tv.lanAddress
import org.tvfreedom.core.ui.QrCode
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.style
import org.tvfreedom.core.voice.Assistant

/** Where a phone opens the remote, kept up to date while the TV finds its network. */
@Composable
internal fun rememberRemoteAddress(): String? {
    val context = LocalContext.current
    var address by remember { mutableStateOf(lanAddress(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            address = lanAddress(context)
            delay(2_000)
        }
    }
    return address?.let { "http://$it:${RemoteServer.PORT}" }
}

internal fun turnOnRemote(context: android.content.Context) {
    RemoteServer.setEnabled(context, true)
    RemoteService.sync(context)
}

/** The square again, from any page of setup. When a phone comes in, setup goes back to where it was and the phone goes on from there. */
@Composable
fun PhonePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val url = rememberRemoteAddress()
    var on by remember { mutableStateOf(RemoteServer.enabled(context)) }
    PairingCode(on)
    val back = Action("Back", onBack)
    SetupPage(
        null,
        title = "Go on from your phone",
        body = "Setup stays where it is, and the phone is your remote afterwards.",
        actions = when {
            !on -> listOf(Action("Turn it on") { turnOnRemote(context); on = true }, back)
            url == null -> listOf(Action("Connect to Wi-Fi") { runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } }, back)
            else -> listOf(back)
        },
    ) {
        when {
            !on -> StateLine(false, "The phone remote is off", "It only answers phones that were let in from this screen.")
            url == null -> StateLine(false, "The TV is not on a network", "Connect it first. The phone has to be on the same one.")
            else -> ScanToOpen(url, "Point your phone's camera at the square, then open the link it shows.") {
                StateLine(false, "Waiting for your phone", "It has to be on the same Wi-Fi as the TV")
            }
        }
    }
}

/** The square to scan, as large as the page allows, and beside it the other way: the address and the code to type. */
@Composable
private fun ColumnScope.ScanToOpen(url: String, how: String, state: @Composable () -> Unit) {
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xl)) {
        QrCode(RemoteServer.scanLink(url), Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Text(how, style = Tokens.Type.Title3.style())
            state()
            Column {
                Text("Or open this address and type the code", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                Text(
                    url + "    " + RemoteServer.code?.chunked(3)?.joinToString(" ").orEmpty(),
                    style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary), maxLines = 1,
                )
            }
        }
    }
}

/** How to connect an assistant the owner runs. The typing happens on the phone; this page shows when it is done. */
@Composable
fun AssistantPage(onDone: () -> Unit) {
    val context = LocalContext.current
    val url = rememberRemoteAddress()
    var on by remember { mutableStateOf(RemoteServer.enabled(context)) }
    var connected by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    PairingCode(on)
    LaunchedEffect(Unit) {
        while (true) {
            Assistant.load(context)
            connected = Assistant.ready
            delay(1_000)
        }
    }
    val done = Action("Done", onDone)
    SetupPage(
        null,
        title = "Your assistant",
        body = "Connect an AI agent you run yourself. It answers the microphone button and questions from your phone. None is built in.",
        actions = when {
            connected -> listOf(
                done,
                Action(if (sure) "Press again to disconnect" else "Disconnect") {
                    if (sure) {
                        RemoteServer.disconnectAssistant(context)
                        connected = false
                    }
                    sure = !sure
                },
            )
            !on -> listOf(Action("Turn on the phone remote") { turnOnRemote(context); on = true }, done)
            else -> listOf(done)
        },
    ) {
        when {
            connected -> StateLine(true, "Connected", "To change its address, open Settings on the phone, then Phones and server.")
            !on -> StateLine(false, "The phone remote is off", "The assistant's address and key are typed on a phone, not here.")
            url == null -> StateLine(false, "The TV is not on a network", "Connect it first. The phone has to be on the same one.")
            else -> {
                ScanToOpen(url, "Point your phone's camera at the square, then open the link it shows.") {
                    StateLine(false, "On the phone, open Settings, then Phones and server", "Type its address and key under Your assistant. This page shows when it is connected.")
                }
            }
        }
    }
}
