package org.tvfreedom.core.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.reads
import org.tvfreedom.core.ui.style

/** Shows what the report holds and where to read it from a phone or computer. */
@Composable
fun ReportScreen(onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val report by produceState<Report?>(null) { value = withContext(Dispatchers.Default) { runCatching { buildReport(context) }.getOrNull() } }
    var port by remember { mutableStateOf<Int?>(null) }
    var code by remember { mutableStateOf("") }
    val address = remember { lanAddress(context) }
    val text = report?.text
    DisposableEffect(text) {
        val server = text?.let { ReportServer(it) }
        port = server?.let { runCatching { it.start() }.getOrNull() }
        code = server?.code.orEmpty()
        onDispose { server?.stop() }
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = "What's on this TV",
            detail = "A list of everything that came preinstalled, to read on a phone or computer. Handy for adding a new TV to the catalog, or for asking someone for help.",
            action = "Done",
            onAction = onDone,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).reads(RoundedCornerShape(Tokens.Radius.Card)).padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.Xl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.L),
        ) {
            val r = report
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
                Figure(r?.preinstalled, "came with the TV")
                Figure(r?.off, "are off")
                Figure(r?.known, "are in the catalog")
                Figure(r?.unknown, "the catalog has not seen")
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.Card)).background(Tokens.Colors.FillSubtle).padding(Tokens.Space.Xl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                when {
                    r == null -> Text("Reading the TV", style = Tokens.Type.Title2.style())
                    address == null || port == null -> {
                        Text("The TV is not on a network", style = Tokens.Type.Title2.style())
                        Text("Connect it to Wi-Fi or a cable, then open this page again.", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                    }
                    else -> {
                        Text("On a phone or computer on the same network, open", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                        Text("http://$address:$port/$code", style = Tokens.Type.Title1.style())
                        Spacer(Modifier.height(Tokens.Space.Xs))
                        Text(
                            "It is there while this page is open and gone when you leave it.",
                            style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
                        )
                    }
                }
            }
            Text(
                "In the list: the make and model, the Android version, and each preinstalled package with whether it is on. " +
                    "Not in it: the serial number, your accounts, your network, or which apps you installed.",
                style = Tokens.Type.Footnote.style(Tokens.Colors.LabelTertiary),
            )
        }
    }
}

@Composable
private fun Figure(value: Int?, label: String) {
    Column(
        Modifier.clip(RoundedCornerShape(Tokens.Radius.Card)).background(Tokens.Colors.FillSubtle)
            .padding(horizontal = Tokens.Space.L, vertical = Tokens.Space.M),
    ) {
        Text(value?.toString() ?: " ", style = Tokens.Type.Title1.style())
        Text(label, style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary))
    }
}
