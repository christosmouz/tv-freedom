package org.tvfreedom.core.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import java.net.HttpURLConnection
import java.util.Locale
import kotlin.concurrent.thread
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
import kotlinx.coroutines.delay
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
    private var player: MediaPlayer? = null
    /** Sentences still to be played, in order. */
    private val sounds = ArrayDeque<ByteArray>()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).build()
    /** null while listening; then what the assistant heard and says, as far as it has come. */
    private var answer by mutableStateOf<Answer?>(null)
    private var asking by mutableStateOf(false)
    /** Runs once nothing is left to say. */
    private var closing: Job? = null
    @Volatile private var sendNow = false
    @Volatile private var line: HttpURLConnection? = null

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
        tts = TextToSpeech(this) {}.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = runOnUiThread { closeSoon(AFTER_SPEECH_MS) }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) = runOnUiThread { closeSoon(readingTime()) }
            })
        }
        begin()
    }

    override fun onDestroy() {
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
        hush()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Another press while open: new turn.
        begin()
    }

    /** OK sends what was said without waiting for the pause, and asks again once there is an answer. */
    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.repeatCount == 0) when {
                capture.phase == CaptureState.Phase.Listening -> sendNow = true
                !asking -> begin()
            }
            return true
        }
        if (code != KeyEvent.KEYCODE_BACK && closing != null) closeSoon(readingTime())
        return super.onKeyDown(code, event)
    }

    override fun onStop() {
        super.onStop()
        captureJob?.cancel()
        hangUp()
        hush()
        finish()
    }

    private fun hush() {
        tts?.stop()
        sounds.clear()
        player?.release()
        player = null
    }

    private fun hangUp() {
        val open = line ?: return
        line = null
        thread(isDaemon = true) { runCatching { open.disconnect() } }
    }

    /** Leaves by itself, so what was playing goes on without another press. */
    private fun closeSoon(after: Long) {
        closing?.cancel()
        closing = lifecycleScope.launch {
            delay(after)
            finish()
        }
    }

    /** Long enough to read the answer at an easy pace. */
    private fun readingTime() = (3_000L + (answer?.let { it.error ?: it.say }?.length ?: 0) * 60L).coerceAtMost(25_000L)

    /** Plays the next sentence in the assistant's own voice. */
    private fun playNext() {
        val sound = sounds.removeFirstOrNull()
        if (sound == null) {
            if (!asking) closeSoon(AFTER_SPEECH_MS)
            return
        }
        val p = MediaPlayer()
        player = p
        val next = {
            if (player === p) {
                p.release()
                player = null
                playNext()
            }
        }
        val started = runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(object : MediaDataSource() {
                override fun getSize() = sound.size.toLong()
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= sound.size) return -1
                    val n = minOf(size, sound.size - position.toInt())
                    System.arraycopy(sound, position.toInt(), buffer, offset, n)
                    return n
                }
                override fun close() {}
            })
            p.setOnPreparedListener { it.start() }
            p.setOnCompletionListener { next() }
            p.setOnErrorListener { _, _, _ -> next(); true }
            p.prepareAsync()
        }.isSuccess
        if (!started) next()
    }

    /** Said aloud by the TV in the language of the answer, when it has a voice for it. */
    private fun read(say: String) {
        val voice = tts
        if (say.isBlank() || voice == null) return closeSoon(readingTime())
        spokenIn(say)?.let { voice.language = it }
        if (voice.speak(say, TextToSpeech.QUEUE_FLUSH, null, "answer") != TextToSpeech.SUCCESS) closeSoon(readingTime())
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
        closing?.cancel()
        closing = null
        hangUp()
        hush()
        sendNow = false
        capture = CaptureState()
        answer = null
        asking = false
        captureJob = lifecycleScope.launch {
            // The whole utterance, kept only until it is sent.
            val heard = ShortArray(MicCapture.SAMPLE_RATE * (LONGEST_MS / 1000 + 1).toInt())
            var count = 0
            val done = withContext(Dispatchers.Default) {
                MicCapture.run(
                    this@AssistActivity, allowBuiltIn = allowBuiltIn, maxMs = LONGEST_MS, endAfterQuietMs = if (Assistant.ready) PAUSE_MS else 0,
                    sendNow = { sendNow },
                    onPcm = { buf, n -> val k = minOf(n, heard.size - count); System.arraycopy(buf, 0, heard, count, k); count += k },
                ) { s -> launch(Dispatchers.Main) { capture = s } }
            }
            capture = done
            if (!Assistant.ready || done.phase != CaptureState.Phase.Done || done.nonZeroFrames == 0L) return@launch closeSoon(readingTime())
            asking = true
            var spoken = false
            val turn = this
            val reply = withContext(Dispatchers.IO) {
                Assistant.ask(heard, count, opened = { line = it }) { part ->
                    turn.launch(Dispatchers.Main) {
                        val now = answer ?: Answer()
                        answer = Answer(part.heard.ifBlank { now.heard }, part.say.ifBlank { now.say }, part.error ?: now.error)
                        if (part.audio != null) {
                            spoken = true
                            sounds += part.audio
                            if (player == null) playNext()
                        }
                    }
                }
            }
            line = null
            // After the parts, which reach the main thread in the order they came.
            launch(Dispatchers.Main) {
                asking = false
                answer = reply.words()
                when {
                    !spoken -> read(reply.error ?: reply.say)
                    player == null && sounds.isEmpty() -> closeSoon(AFTER_SPEECH_MS)
                }
            }
        }
    }

    private companion object {
        /** How long a pause ends the question. Shorter cuts people off between words. */
        const val PAUSE_MS = 850L
        const val LONGEST_MS = 20_000L
        const val AFTER_SPEECH_MS = 4_000L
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

private fun Answer.words() = Answer(heard, say, error)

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
                    answer != null && answer.heard.isNotBlank() -> answer.heard
                    asking -> "One moment"
                    answer != null -> "Didn't catch that"
                    else -> "Got it"
                },
                style = Tokens.Type.Title2.style(),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Tokens.Space.Xxs))
            Text(
                when {
                    answer?.error != null -> answer.error
                    !answer?.say.isNullOrBlank() -> answer?.say.orEmpty()
                    asking -> "Thinking"
                    listening -> "Say it, then pause. OK sends it right away."
                    s.blocked || s.error != null -> s.verdict
                    problem -> "Press the microphone button and try again."
                    !Assistant.ready -> "The microphone works. Connect your assistant from the phone remote."
                    else -> ""
                },
                style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
            )
            if (listening) {
                Spacer(Modifier.height(Tokens.Space.S))
                Badge("Listens only while this is open", Tokens.Colors.Protected)
            }
        }
    }
}

/** Accent disc with a halo that breathes while idle and swells with the voice level. */
@Composable
private fun MicOrb(level: Float, listening: Boolean, problem: Boolean) {
    val breathe = rememberInfiniteTransition(label = "orb").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
        label = "breathe",
    )
    val voice = animateFloatAsState(
        targetValue = if (listening) level else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "voice",
    )
    val color = when {
        problem -> Tokens.Colors.Warning
        listening -> Tokens.Colors.Accent
        else -> Tokens.Colors.LabelTertiary
    }
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(56.dp)
                .graphicsLayer {
                    // Read here, so a new level only moves the halo and nothing is laid out again.
                    val halo = if (listening) 1f + 0.12f * breathe.value + 0.5f * voice.value else 1f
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
