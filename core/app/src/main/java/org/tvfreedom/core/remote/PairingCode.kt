package org.tvfreedom.core.remote

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

/** Lets phones pair for as long as this is on screen. Under another app nobody can see the code, so there is none. */
@Composable
fun PairingCode(on: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(on, lifecycle) {
        var shown = false
        fun show(yes: Boolean) {
            if (yes == shown) return
            shown = yes
            if (yes) RemoteServer.showCode() else RemoteServer.hideCode()
        }
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) show(on) else if (event == Lifecycle.Event.ON_STOP) show(false)
        }
        lifecycle.addObserver(watch)
        onDispose {
            lifecycle.removeObserver(watch)
            show(false)
        }
    }
    LaunchedEffect(on) {
        while (on) {
            delay(5_000)
            RemoteServer.renewCode()
        }
    }
}
