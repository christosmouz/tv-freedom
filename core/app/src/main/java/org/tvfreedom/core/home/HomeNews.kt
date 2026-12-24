package org.tvfreedom.core.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.Hold
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.onTrial
import org.tvfreedom.core.tv.timeLeft

/** One line on Home about something only the owner can finish. A press leads to it. */
internal class HomeNews(val title: String, val detail: String, val status: String = "", val onClick: () -> Unit)

/** What the line says while apps that should be on again are not. Null when there is nothing to say. */
internal fun heldBack(hold: Hold): Pair<String, String>? = when (hold) {
    Hold.None -> null
    Hold.DebuggingOff -> "Some apps may still be off" to "Turn on USB debugging and they go back on by themselves. Press to see how"
    Hold.NotLinked -> "Some apps may still be off" to "Press to connect to this TV, and they go back on by themselves"
    Hold.Refused -> "Some apps are still off" to "The TV has not turned them on yet. tv-freedom keeps trying. Press to see which"
}

/** Whether the filter may be why nothing on the TV reaches the internet. */
internal fun filterMayBlock(ours: Boolean, connected: Boolean, internet: Boolean) = ours && connected && !internet

/** The most important line there is, or null. [resumes] counts the times Home came to the front. */
@Composable
internal fun homeNews(resumes: Int, onCleanup: () -> Unit): HomeNews? {
    val context = LocalContext.current
    var note by remember { mutableStateOf<String?>(null) }
    var cutOff by remember { mutableStateOf(false) }
    LaunchedEffect(resumes) {
        while (true) {
            note = Cleanup.homeNote(context)
            // A connection that has just come up gets a moment, so this never flashes by.
            if (filterBlocks(context)) {
                delay(15_000)
                cutOff = filterBlocks(context)
            } else cutOff = false
            delay(30_000)
        }
    }
    // Right after a start the link takes a moment. This is for a TV where it does not come back.
    val guarded = Cleanup.guarded
    var unsafe by remember { mutableStateOf(false) }
    LaunchedEffect(guarded) {
        unsafe = false
        if (guarded == false) {
            delay(60_000)
            unsafe = true
        }
    }
    heldBack(Cleanup.hold)?.let { (title, detail) -> return HomeNews(title, detail, onClick = onCleanup) }
    val trial = Cleanup.trial
    if (trial != null) {
        // Read again as the minutes go by.
        val left by produceState(trial.left, trial.id) {
            while (true) {
                value = trial.left
                delay(1_000)
            }
        }
        if (left > 0) return HomeNews("Does everything still work?", onTrial(trial.packages.size), "${timeLeft(left)} left", onCleanup)
    }
    note?.let {
        return HomeNews("Google\u2019s home screen is on again", it) {
            Cleanup.homeNoteSeen(context)
            note = null
        }
    }
    if (unsafe) return HomeNews("Do not uninstall tv-freedom yet", "Google\u2019s home screen could not come back by itself right now. Press to see what helps", onClick = onCleanup)
    if (cutOff) return HomeNews("This TV has no internet", "The ad and tracker filter may be the reason. Press to turn it off") {
        Trackers.set(context, false)
        cutOff = false
    }
    return null
}

private fun filterBlocks(context: Context): Boolean {
    if (!Trackers.allowed(context) || Trackers.busy) return false
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = cm.activeNetwork
    val internet = network != null && cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    return filterMayBlock(Trackers.offered(Trackers.current(context).host), network != null, internet)
}
