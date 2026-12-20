package org.tvfreedom.core.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.BuildConfig
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.focusSpring
import org.tvfreedom.core.ui.TvfTheme
import org.tvfreedom.core.ui.style

/**
 * The voice panel. Launched by the system as the default assistant when the
 * remote's mic button is pressed. Floats over whatever is playing.
 *
 * It records until the speaker stops, shows what reached the app (live level
 * and which microphone), sends the recording to the connected assistant and
 * shows and speaks the reply.
 */
class AssistActivity : ComponentActivity() {

    private var capture by mutableStateOf(CaptureState())
    private var captureJob: Job? = null
    private var tts: TextToSpeech? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).build()
    /** null while listening; then what the assistant heard and says. */
    private var answer by mutableStateOf<Answer?>(null)
    private var asking by mutableStateOf(false)

    private val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCapture() else capture = CaptureState(
            phase = CaptureState.Phase.Failed,
            error = "Microphone permission denied",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvfTheme {
                VoiceOverlay(capture, asking, answer)
            }
        }
        Assistant.load(this)
        tts = TextToSpeech(this) {}
        begin()
    }

    override fun onDestroy() {
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Another press while open: new turn.
        begin()
    }

    override fun onStop() {
        super.onStop()
        captureJob?.cancel()
        finish()
    }

    private fun begin() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCapture()
        } else {
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startCapture() {
        // Many TVs give apps no route to the remote's microphone: the stock assistant records from the set's own
        // mic too. So the set's mic is allowed, and it is open only while this panel is, after a press of the button.
        val allowBuiltIn = true
        // Whatever is playing pauses while the panel listens: the set's mic would hear the TV over the person.
        getSystemService(AudioManager::class.java).requestAudioFocus(focus)
        captureJob?.cancel()
        capture = CaptureState()
        answer = null
        asking = false
        captureJob = lifecycleScope.launch {
            // The whole utterance, kept only until it is sent: 8 s at 16 kHz.
            val heard = ShortArray(MicCapture.SAMPLE_RATE * 9)
            var count = 0
            val done = withContext(Dispatchers.Default) {
                MicCapture.run(
                    this@AssistActivity, allowBuiltIn = allowBuiltIn, endAfterQuietMs = if (Assistant.ready) 1_200 else 0,
                    onPcm = { buf, n -> val k = minOf(n, heard.size - count); System.arraycopy(buf, 0, heard, count, k); count += k },
                ) { s -> lifecycleScope.launch(Dispatchers.Main) { capture = s } }
            }
            if (!Assistant.ready || done.phase != CaptureState.Phase.Done || done.nonZeroFrames == 0L) return@launch
            asking = true
            answer = withContext(Dispatchers.IO) { Assistant.ask(heard, count) }
            asking = false
            // Said aloud in the language of the answer, when the TV has a voice for it.
            answer?.say?.takeIf { it.isNotBlank() }?.let { say ->
                spokenIn(say)?.let { tts?.language = it }
                tts?.speak(say, TextToSpeech.QUEUE_FLUSH, null, "answer")
            }
        }
    }

}

/**
 * The language to read an answer in, told from its letters where they settle it.
 * Latin letters settle nothing, so those are read in the TV's own language.
 */
private fun spokenIn(text: String): Locale? {
    val scripts = text.filter { it.isLetter() }.groupingBy { Character.UnicodeScript.of(it.code) }.eachCount()
    return when (scripts.maxByOrNull { it.value }?.key) {
        Character.UnicodeScript.GREEK -> Locale("el")
        Character.UnicodeScript.CYRILLIC -> Locale("ru")
        Character.UnicodeScript.ARABIC -> Locale("ar")
        Character.UnicodeScript.HEBREW -> Locale("he")
        Character.UnicodeScript.DEVANAGARI -> Locale("hi")
        Character.UnicodeScript.THAI -> Locale("th")
        Character.UnicodeScript.HANGUL -> Locale.KOREAN
        Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> Locale.JAPANESE
        Character.UnicodeScript.HAN -> Locale.CHINESE
        else -> null
    }
}

private val PanelShape = RoundedCornerShape(Tokens.Radius.Panel)

@Composable
private fun VoiceOverlay(s: CaptureState, asking: Boolean = false, answer: Answer? = null) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }

    Box(
        Modifier
            .fillMaxSize()
            // Darken the bottom of the picture so the panel reads on any content.
            .background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(
                focusSpring(),
            ) { it / 2 } + fadeIn(ease(Tokens.Motion.FastMs)),
        ) {
            VoicePanel(s, asking, answer)
        }
    }
}

@Composable
private fun VoicePanel(s: CaptureState, asking: Boolean = false, answer: Answer? = null) {
    val listening = s.phase == CaptureState.Phase.Listening
    val problem = s.phase == CaptureState.Phase.Failed || (s.phase == CaptureState.Phase.Done && s.nonZeroFrames == 0L)
    Row(
        Modifier
            .padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.SafeY)
            .widthIn(max = 720.dp)
            .clip(PanelShape)
            .background(Tokens.Colors.Glass)
            .border(BorderStroke(1.dp, Tokens.Colors.GlassStroke), PanelShape)
            .padding(horizontal = Tokens.Space.Xl, vertical = Tokens.Space.L),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MicOrb(level = s.level, listening = listening, problem = problem)
        Spacer(Modifier.width(Tokens.Space.L))
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                when {
                    s.blocked -> "Not listening"
                    s.phase == CaptureState.Phase.Starting -> "One moment"
                    listening -> "Listening"
                    problem -> "Didn't hear anything"
                    asking -> "Thinking"
                    answer != null -> answer.heard.ifBlank { "Didn't catch that" }
                    else -> "Got it"
                },
                style = Tokens.Type.Title2.style(),
            )
            Spacer(Modifier.height(Tokens.Space.Xxs))
            Text(
                // The answer takes the place of the capture's own report once there is one.
                answer?.let { it.error ?: it.say } ?: if (asking) "Asking your assistant" else s.verdict,
                style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
                maxLines = if (answer != null) 8 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Tokens.Space.S))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The badge states the rule in force, so a debug build never claims the release rule.
                Badge("Listens only while this is open", Tokens.Colors.Protected)
                Spacer(Modifier.width(Tokens.Space.S))
                Text(
                    "Input: ${s.routedTo ?: "waiting"}",
                    style = Tokens.Type.Caption.style(Tokens.Colors.LabelTertiary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Accent disc with a halo that breathes while idle and swells with the voice level. */
@Composable
private fun MicOrb(level: Float, listening: Boolean, problem: Boolean) {
    val breathe by rememberInfiniteTransition(label = "orb").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "breathe",
    )
    val voice by animateFloatAsState(
        targetValue = if (listening) level else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "voice",
    )
    val color = when {
        problem -> Tokens.Colors.Warning
        listening -> Tokens.Colors.Accent
        else -> Tokens.Colors.LabelTertiary
    }
    val halo = if (listening) 1f + 0.12f * breathe + 0.5f * voice else 1f
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(56.dp)
                .graphicsLayer {
                    scaleX = halo
                    scaleY = halo
                    alpha = if (listening) 0.28f else 0f
                }
                .clip(CircleShape)
                .background(color),
        )
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            MicGlyph()
        }
    }
}

/** A microphone drawn from two rounded shapes, so no icon font is needed. */
@Composable
private fun MicGlyph() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(width = 10.dp, height = 15.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color.White),
        )
        Spacer(Modifier.height(2.dp))
        Box(Modifier.size(width = 2.dp, height = 3.dp).background(Color.White))
        Box(
            Modifier
                .size(width = 10.dp, height = 2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(Color.White),
        )
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Row(
        Modifier
            .clip(RoundedCornerShape(Tokens.Radius.Pill))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = Tokens.Space.Xs, vertical = Tokens.Space.Xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(Tokens.Space.Xxs + 2.dp))
        Text(text, style = Tokens.Type.Caption.style(color))
    }
}
