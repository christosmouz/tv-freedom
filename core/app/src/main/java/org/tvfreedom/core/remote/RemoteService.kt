package org.tvfreedom.core.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.TvShell

/**
 * Keeps the phone remote answering while another app is on screen. Android
 * stops a background app's network listeners sooner or later; a service with
 * a notice does not get stopped.
 */
class RemoteService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Phone remote", NotificationManager.IMPORTANCE_MIN))
        val notice = Notification.Builder(this, CHANNEL)
            .setContentTitle("Phone remote is on")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, notice)
        }.onFailure { Log.w("tvf-remote", "could not stay in front: ${it.message}") }
        RemoteServer.start(this)
        if (RemoteServer.running) Announce.start(this)
        Standby.start(this)
        // Allowed before: get the key presser up now, so the first press is instant.
        if (TvShell.allowedBefore(this)) RemoteInput.wake(this)
        return START_STICKY
    }

    override fun onDestroy() {
        Announce.stop(this)
        Standby.stop()
        RemoteServer.stop()
        super.onDestroy()
    }

    /**
     * Brings the remote and the cut-off back as soon as the TV has restarted, before Home is first shown.
     * A clean-up that is not finished goes on too, also when only its own alarm rang.
     */
    class Boot : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Cleanup.tend(context)
            if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            runCatching { org.tvfreedom.core.shield.CutOff.sync(context) }
            sync(context)
        }
    }

    companion object {
        private const val CHANNEL = "remote"

        /** Starts or stops the service to match the owner's switch. */
        fun sync(context: Context) {
            val intent = Intent(context, RemoteService::class.java)
            runCatching {
                if (RemoteServer.enabled(context)) context.startForegroundService(intent) else context.stopService(intent)
            }.onFailure { Log.w("tvf-remote", "service: ${it.message}") }
        }
    }
}
