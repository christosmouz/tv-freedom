package org.tvfreedom.core.speed

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import java.util.Locale
import kotlin.math.log10
import kotlinx.coroutines.delay
import org.tvfreedom.core.ui.DisplayStyle
import org.tvfreedom.core.ui.Effects
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.PageSettledMs
import org.tvfreedom.core.ui.Swap
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.fades
import org.tvfreedom.core.ui.forText
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** How fast the TV's connection is. Starts as soon as it opens. */
@Composable
fun SpeedTestScreen(onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val button = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        button.requestWhenReady()
        delay(PageSettledMs)
        SpeedTest.start()
    }
    // Leaving the page by any route stops the test.
    DisposableEffect(Unit) { onDispose { SpeedTest.cancel() } }

    val phase = SpeedTest.phase
    // The dial shows the step being measured, then settles on the download speed.
    // Read by the dial alone, so a new number does not rebuild the page.
    val dial = {
        when (SpeedTest.phase) {
            Phase.Download, Phase.Upload -> SpeedTest.live
            Phase.Done -> SpeedTest.down ?: 0.0
            else -> 0.0
        }
    }
    val caption = when (phase) {
        Phase.Idle -> "Stopped"
        Phase.Ping -> "Finding the server"
        Phase.Download -> "Download"
        Phase.Upload -> "Upload"
        Phase.Done -> "Download"
        is Phase.Failed -> "No result"
    }

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY, bottom = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Speed test",
            detail = (phase as? Phase.Failed)?.reason ?: "Measured against Cloudflare's network.",
            action = "Done",
            onAction = onDone,
        )
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = Tokens.Space.SafeX),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dial(dial, caption, live = phase == Phase.Download || phase == Phase.Upload)
            Spacer(Modifier.weight(1f))
            Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.L)) {
                Result("Download", SpeedTest.down?.let(::mbpsText), "Mbps", phase == Phase.Download)
                Result("Upload", SpeedTest.up?.let(::mbpsText), "Mbps", phase == Phase.Upload)
                Result("Response time", SpeedTest.pingMs?.toString(), "ms", phase == Phase.Ping)
            }
        }
        Row(Modifier.padding(horizontal = Tokens.Space.SafeX)) {
            TvfButton(
                text = when {
                    SpeedTest.running -> "Stop"
                    phase == Phase.Idle -> "Start"
                    else -> "Run again"
                },
                onClick = { if (SpeedTest.running) SpeedTest.cancel() else SpeedTest.start() },
                modifier = Modifier.focusRequester(button),
            )
        }
    }
}

/** A three-quarter ring that fills with speed, on a scale where each tenfold step is the same length. */
@Composable
private fun Dial(speed: () -> Double, caption: String, live: Boolean) {
    val mbps = speed()
    val target = (log10(1.0 + mbps) / log10(1001.0)).toFloat().coerceIn(0f, 1f)
    val fill by animateFloatAsState(target, ease(if (live) 240 else Tokens.Motion.SlowMs), label = "dial")
    // Counting up means shaping new digits on every frame. A slow TV shows each reading as it comes.
    val number = animateFloatAsState(mbps.toFloat(), if (Effects.simple) snap() else ease(if (live) 240 else Tokens.Motion.SlowMs), label = "number")
    val numberShown by animateFloatAsState(if (mbps > 0.0) 1f else 0.25f, ease(Tokens.Motion.StandardMs), label = "shown")
    val colors = Tokens.Colors
    Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val stroke = 10.dp.toPx()
            val inset = Offset(stroke / 2, stroke / 2)
            val box = Size(size.width - stroke, size.height - stroke)
            drawArc(colors.Fill, 135f, 270f, false, inset, box, style = Stroke(stroke, cap = StrokeCap.Round))
            if (fill > 0.002f) {
                drawArc(colors.Label, 135f, 270f * fill, false, inset, box, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Swap(caption) {
                Text(it, style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary))
            }
            Number(number, Modifier.fades { numberShown })
            Text("Mbps", style = Tokens.Type.Callout.style(Tokens.Colors.LabelTertiary))
        }
    }
}

/** The number in the dial. As wide as the dial whatever it says, so only the number itself is laid out again. */
@Composable
private fun Number(value: State<Float>, modifier: Modifier) {
    val text by remember(value) { derivedStateOf { mbpsText(value.value.toDouble()) } }
    Text(
        text,
        style = DisplayStyle.copy(textAlign = TextAlign.Center),
        maxLines = 1,
        softWrap = false,
        modifier = modifier.fillMaxWidth(),
    )
}

/** One finished measurement. Its name is bright while it is the one being measured. */
@Composable
private fun Result(label: String, value: String?, unit: String, measuring: Boolean) {
    Column {
        Text(
            label,
            style = Tokens.Type.Callout.style(if (measuring || value != null) Tokens.Colors.LabelSecondary else Tokens.Colors.LabelTertiary),
        )
        Box(Modifier.height(44.dp.forText), contentAlignment = Alignment.BottomStart) {
            Swap(value) { v ->
                if (v != null) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(v, style = Tokens.Type.Title1.style(), modifier = Modifier.alignByBaseline())
                        Spacer(Modifier.width(Tokens.Space.Xs))
                        Text(unit, style = Tokens.Type.Callout.style(Tokens.Colors.LabelTertiary), modifier = Modifier.alignByBaseline())
                    }
                }
            }
        }
    }
}

/** One decimal below a hundred, none above: "8.4", "94.0", "312". */
private fun mbpsText(v: Double): String =
    if (v < 100) String.format(Locale.getDefault(), "%.1f", v) else String.format(Locale.getDefault(), "%.0f", v)
