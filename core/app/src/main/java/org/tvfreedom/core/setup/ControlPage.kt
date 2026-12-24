package org.tvfreedom.core.setup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.tvfreedom.core.home.HomeActivity
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.ui.Tokens

/** What Settings says next to "Control of this TV". */
fun controlSummary(status: SetupStatus) = when {
    status.isHome && status.isAssistant && status.micGranted -> "On"
    status.isHome -> "Home button only"
    status.isAssistant && status.micGranted -> "Microphone only"
    else -> "Not on yet"
}

/**
 * The three steps to [TvControl]. One is open at a time, and the first button
 * at the bottom always does that one. Each is ticked off as the TV reports it.
 */
@Composable
fun ControlPage(progress: Progress?, onNext: () -> Unit, onBack: () -> Unit, connect: Boolean = false, more: List<Action> = emptyList()) {
    val context = LocalContext.current
    val names = remember { TvNames(context) }
    var status by remember { mutableStateOf(readSetupStatus(context)) }
    var developer by remember { mutableStateOf(TvControl.developer(context)) }
    var debugging by remember { mutableStateOf(TvControl.debugging(context)) }
    var listening by remember { mutableStateOf<Boolean?>(null) }
    // Debugging that was just switched on takes a moment to answer.
    var silent by remember { mutableStateOf(false) }
    LaunchedEffect(debugging, listening) {
        silent = false
        if (debugging && listening == false) { delay(8_000); silent = true }
    }
    val busy = TvControl.busy
    val shell = TvShell.state
    val waiting = shell == TvShell.State.Asking || busy

    LaunchedEffect(busy) {
        while (true) {
            status = readSetupStatus(context)
            developer = TvControl.developer(context)
            debugging = TvControl.debugging(context)
            listening = TvShell.listening()
            delay(1_500)
        }
    }
    ComeBack({ TvControl.developer(context) }, { TvControl.debugging(context) })

    // Android's question can be closed without an answer: this page is in front again, and still nothing.
    val inFront = LocalWindowInfo.current.isWindowFocused
    var closed by remember { mutableStateOf(false) }
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(inFront, waiting) { appeared = waiting && (appeared || !inFront) }
    val settling = TvShell.settling
    LaunchedEffect(inFront, waiting, settling) {
        closed = false
        if (!inFront || !waiting || settling) return@LaunchedEffect
        delay(5_000)
        closed = TvShell.state == TvShell.State.Asking
    }

    if ((status.all || TvControl.finished) && (!connect || shell == TvShell.State.Ready)) {
        SetupPage(
            progress,
            title = if (status.all) "This TV is yours now" else "Almost everything is on",
            body = if (status.all) "That was the hard part. The rest is quick." else "The rest is not possible on this TV.",
            actions = listOfNotNull(
                Action(if (progress != null) "Continue" else "Done", onNext),
                if (progress != null) Action("Back", onBack) else null,
            ) + more,
        reads = true,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                StateLine(status.isHome, "Home button", if (status.isHome) "Opens this home screen" else "This TV keeps it for its own home screen")
                StateLine(
                    status.isAssistant && status.micGranted, "Microphone button",
                    if (status.isAssistant && status.micGranted) "Opens a voice panel, once you have connected an assistant. It listens only after a press" else "Still opens the TV's own assistant",
                )
                StateLine(status.canInstall, "Installing apps", if (status.canInstall) "One press, from the apps' own makers" else "Android asks before the first one")
            }
        }
        return
    }

    val stage = controlStage(false, listening, developer, debugging)
    val step = stage.ordinal + 1
    fun open() = SetupSession.openControl(context, stage)

    // For a phone: what became of Android's question, and, once it has started this, each next step opens by itself.
    LaunchedEffect(closed, appeared) {
        SetupSession.question = when {
            closed && !appeared -> SetupSession.Question.Missing
            closed -> SetupSession.Question.Closed
            else -> SetupSession.Question.None
        }
    }
    LaunchedEffect(stage, inFront) {
        val asked = SetupSession.asked ?: return@LaunchedEffect
        if (!inFront || stage <= asked) return@LaunchedEffect
        delay(700)
        SetupSession.asked = stage
        open()
    }
    SetupPage(
        progress,
        title = "Take control of this TV",
        body = "Your Home button then opens this screen, apps install with one press, and you can turn off what watches you. Three steps, only once.",
        actions = listOfNotNull(
            when {
                // A question that was left unanswered can keep the next one from showing until debugging was off once.
                closed && !appeared -> Action("Open ${names.developer}") { SetupSession.openControl(context, ControlStage.Debugging) }
                closed -> Action("Ask again") { TvControl.startOver(context) }
                settling -> Action("One moment") {}
                waiting -> Action("Waiting for your answer") {}
                step == 1 -> Action("Open ${names.about}") { open() }
                step == 2 -> Action("Open ${names.developer}") { open() }
                else -> Action("Connect") { open() }
            },
            Action(if (progress != null) "Not now" else "Done", onNext),
            if (progress != null) Action("Back", onBack) else null,
        ) + more,
        reads = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            StateLine(
                step > 1, "Open the hidden settings",
                if (step == 1) "Go down to \u201C${names.build}\u201D, near the bottom, and press OK on it seven times. That unlocks the page \u201C${names.developer}\u201D. You are brought back here. If not, press Back." else "",
                number = 1, quiet = step != 1, strong = step == 1,
            )
            StateLine(
                step > 2, "Turn on \u201C${names.debugging}\u201D",
                when {
                    step != 2 -> ""
                    debugging && !silent -> "It is on. One moment."
                    debugging -> "It is on, but this TV also wants it allowed over the network. Look on the same page for an entry like that. If there is none, this step needs a computer, and you can go on without it."
                    else -> "Go down to \u201C${names.debugging}\u201D and turn it on. If Android asks, choose OK. It lets an app you allow change this TV's settings. You are brought back here. If not, press Back."
                },
                number = 2, quiet = step != 2, strong = step == 2,
            )
            StateLine(
                false, "Allow tv-freedom",
                when {
                    step != 3 -> ""
                    closed && !appeared -> "Android did not ask this time. Turn \u201C${names.debugging}\u201D off and on again, then press Connect here."
                    closed -> "The question was closed without Allow. Press Ask again, then Connect. Cancel may light up first: move left to Allow."
                    settling -> "The TV has only just started. Android asks you in a moment."
                    waiting -> "Android is asking now. Tick \u201CAlways allow from this computer\u201D, then move to Allow."
                    shell == TvShell.State.Refused -> "It was not allowed. Press Connect again, tick \u201CAlways allow from this computer\u201D and choose Allow."
                    else -> "Press Connect. Android then asks whether to allow \u201C${names.debugging}\u201D. Tick \u201CAlways allow from this computer\u201D, then move to Allow. Cancel may light up first. The computer it means is this app."
                },
                number = 3, quiet = step != 3, strong = step == 3,
            )
        }
    }
}

/**
 * Brings the owner back here the moment one of [switches] goes on in Android's
 * settings, so nobody has to find the way back.
 */
@Composable
private fun ComeBack(vararg switches: () -> Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        val handler = Handler(Looper.getMainLooper())
        val before = switches.map { it() }.toBooleanArray()
        val back = Runnable {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                runCatching { (context as Activity).startActivity(Intent(context, HomeActivity::class.java)) }
            }
        }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                switches.forEachIndexed { i, on ->
                    val now = on()
                    // A moment first, so the TV's own message about the change can be read.
                    if (now && !before[i]) handler.postDelayed(back, 900)
                    before[i] = now
                }
            }
        }
        val cr = context.contentResolver
        cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), false, observer)
        cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, observer)
        onDispose {
            cr.unregisterContentObserver(observer)
            handler.removeCallbacks(back)
        }
    }
}

/**
 * What the entries are called in this TV's own settings, in its own language.
 * Read from the settings app itself; the English names are the fallback.
 */
internal class TvNames(context: Context) {
    private val pm = context.packageManager
    private val pkg = listOf(Settings.ACTION_DEVICE_INFO_SETTINGS, Settings.ACTION_SETTINGS)
        .firstNotNullOfOrNull { Intent(it).resolveActivity(pm)?.packageName }
    private val res = pkg?.let { runCatching { pm.getResourcesForApplication(it) }.getOrNull() }

    private fun name(key: String, fallback: String): String = runCatching {
        val id = res!!.getIdentifier(key, "string", pkg)
        res.getString(id).takeIf { it.isNotBlank() && it.length < 40 }
    }.getOrNull() ?: fallback

    val about = name("about_preference", "About")
    val build = name("about_build", "Build")
    val developer = name("development_settings_title", "Developer options")
    val debugging = name("enable_adb", "USB debugging")
}
