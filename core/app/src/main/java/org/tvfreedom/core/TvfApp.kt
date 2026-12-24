package org.tvfreedom.core

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import org.tvfreedom.core.remote.TvKeyboard
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.Starts

class TvfApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // As early as Android allows, so nothing that may be broken has run yet.
        runCatching { TvKeyboard.start(base) }
        runCatching { Starts.check(base) }
    }

    override fun onCreate() {
        super.onCreate()
        // Whatever started the app: an undo that was cut short, by a restart, an update or a lost link, goes on from here.
        Cleanup.tend(this)
        // The TV restarts or switches off. Android tells only apps that run, and waits for them a little.
        val off = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val waiting = goAsync()
                Cleanup.goingDown(context) { runCatching { waiting.finish() } }
            }
        }
        runCatching { ContextCompat.registerReceiver(this, off, IntentFilter(Intent.ACTION_SHUTDOWN), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }
}
