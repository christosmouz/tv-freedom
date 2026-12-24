package org.tvfreedom.core.setup

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.HomeActivity
import org.tvfreedom.core.remote.RemoteInput
import org.tvfreedom.core.store.Source
import org.tvfreedom.core.store.StoreApp

/**
 * Setup as it is right now, for the TV's pages and for a phone alike. It
 * exists while setup is on the TV; at any other time a phone finds nothing.
 */
object SetupSession {
    class Host(val context: Context, val prefs: Prefs, val way: SetupWay)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var host by mutableStateOf<Host?>(null)
        private set

    /** False while another app, Android's settings for one, covers setup. */
    @Volatile var inFront = false

    /** What the page that asks for control sees of Android's question. */
    enum class Question { None, Closed, Missing }
    var question by mutableStateOf(Question.None)

    /** The step of taking control a phone asked for. The ones after it then open by themselves. */
    var asked by mutableStateOf<ControlStage?>(null)

    /** The app store's page that is open on the TV for a phone, and those still to come. */
    var fromStore by mutableStateOf<StoreApp?>(null)
        private set
    private var storeNext: List<StoreApp> = emptyList()
    private var storeWatch: Job? = null

    /** When a phone last asked how setup is going. */
    private var phoneSeen by mutableLongStateOf(0L)

    fun open(new: Host) {
        host = new
    }

    fun close(old: Host) {
        if (host !== old) return
        host = null
        endStore()
    }

    /** Whether a phone should be showing setup: not on the last page, which only tells what was done. */
    val forPhone: Boolean get() = host?.way?.step.let { it != null && it != SetupStep.Done }

    /** Called from the phone remote, on any thread. */
    fun phoneJoined() {
        scope.launch { host?.way?.phoneJoined() }
    }

    fun phoneLooked() {
        val now = System.currentTimeMillis()
        if (now - phoneSeen > 5_000) phoneSeen = now
    }

    fun phoneIsHere(now: Long) = now - phoneSeen < 40_000

    /** Back to this app's own screen, from the settings or the store a step opened. */
    fun comeForward() {
        val h = host ?: return
        if (inFront) return
        scope.launch {
            if (RemoteInput.ready) RemoteInput.shell(h.context, "am start -n ${h.context.packageName}/.home.HomeActivity")
            else runCatching { h.context.startActivity(Intent(h.context, HomeActivity::class.java)) }
        }
    }

    fun openControl(context: Context, stage: ControlStage) {
        // In this app's own task, so that Back leads straight back here.
        fun page(action: String) {
            runCatching { context.startActivity(Intent(action)) }
                .recoverCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
        when (stage) {
            ControlStage.Developer -> page(Settings.ACTION_DEVICE_INFO_SETTINGS)
            ControlStage.Debugging -> page(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            ControlStage.Allow -> TvControl.take(context)
            ControlStage.Done -> Unit
        }
    }

    /** Opens the store's page for one app after another. Each closes when its app is there, or is passed. */
    fun getFromStore(apps: List<StoreApp>, then: () -> Unit) {
        endStore()
        storeNext = apps
        storeWatch = scope.launch {
            val h = host ?: return@launch
            while (storeNext.isNotEmpty()) {
                val app = storeNext.first()
                storeNext = storeNext.drop(1)
                fromStore = app
                SetupApps.openStore(h.context, app)
                while (fromStore === app && !SetupApps.here(h.context, app.pkg)) delay(700)
            }
            fromStore = null
            comeForward()
            then()
        }
    }

    /** On to the next one. */
    fun passStore() {
        fromStore = null
    }

    fun endStore() {
        storeWatch?.cancel()
        storeWatch = null
        storeNext = emptyList()
        fromStore = null
    }
}

/** What is left to do before this app may run the TV. */
enum class ControlStage { Developer, Debugging, Allow, Done }

/** [answers] is null as long as nobody has looked whether the TV's debugging service is there. */
fun controlStage(done: Boolean, answers: Boolean?, developer: Boolean, debugging: Boolean) = when {
    done -> ControlStage.Done
    answers ?: debugging -> ControlStage.Allow
    developer || debugging -> ControlStage.Debugging
    else -> ControlStage.Developer
}

fun StoreApp.onlyInStore() = source is Source.Store
