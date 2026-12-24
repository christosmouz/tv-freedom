package org.tvfreedom.core.remote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Lets a phone turn the TV back on.
 *
 * With its screen off a TV soon stops altogether, Wi-Fi included, and then only its own remote can wake it. While a
 * phone is paired, the processor is kept going instead, so the remote's page still gets an answer.
 *
 * What the system may still do: some makers stop the TV whatever apps ask for, and the energy saver that Android 13
 * brought to TVs ("low power standby") cuts off every app the maker did not exempt. The page then says that the TV is
 * fully asleep. Doze only starts on a battery, and spares an app that shows a notice, as this one does.
 */
object Standby {
    private const val TAG = "tvf-remote"
    private const val WAKE = 224
    private const val SLEEP = 223
    private const val POWER = 26

    /** How long the TV gets to follow the key for on or off before the plain power key is tried. */
    private const val FOLLOWS = 2_000L

    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "tvf-standby").apply { isDaemon = true } }
    private val button = PowerButton { SystemClock.elapsedRealtime() }
    private var app: Context? = null
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var turningOff = false
    private var turn = 0

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = sync()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("tvf_remote", Context.MODE_PRIVATE)

    /** The owner's switch, "Turn on from the phone". */
    fun enabled(context: Context) = prefs(context).getBoolean("wake", true)
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("wake", on).apply()
        sync()
    }

    /** A TV that shows its screensaver is on. */
    fun asleep(context: Context) = !context.getSystemService(PowerManager::class.java).isInteractive

    /** Called with the service, also after a restart: a TV that updated itself at night may start with its screen off. */
    @Synchronized
    fun start(context: Context) {
        if (app == null) {
            app = context.applicationContext
            context.applicationContext.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) })
        }
        sync()
    }

    @Synchronized
    fun stop() {
        app?.let { runCatching { it.unregisterReceiver(screen) } }
        app = null
        release()
    }

    /** Holds or lets go, by how things are now. */
    @Synchronized
    fun sync() {
        val context = app ?: return
        if (staysReachable(enabled(context), RemoteServer.running, RemoteServer.paired, asleep(context), turningOff)) hold(context) else release()
    }

    @Suppress("DEPRECATION")
    private fun hold(context: Context) {
        if (cpu == null) cpu = runCatching {
            context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tv-freedom:remote").apply {
                setReferenceCounted(false)
                acquire() // no time limit: the phone should work the next morning too
            }
        }.onFailure { Log.w(TAG, "cannot stay awake: ${it.message}") }.getOrNull()
        // Keeps Wi-Fi out of its power saving, so the first press is not slow. From Android 14 on this kind only counts
        // while the screen is on, and none is left that does more.
        if (wifi == null && Build.VERSION.SDK_INT < 34) wifi = runCatching {
            context.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "tv-freedom:remote").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    private fun release() {
        runCatching { wifi?.release() }
        runCatching { cpu?.release() }
        wifi = null
        cpu = null
    }

    /** The phone's power button. False when the TV cannot be reached to press anything. */
    fun power(context: Context): Boolean {
        val on = synchronized(this) { button.press(!asleep(context)) } ?: return RemoteInput.ready
        return turn(context.applicationContext, on)
    }

    /** For the sleep timer. Never turns a TV on that is off already. */
    fun sleep() {
        worker.execute { app?.let { if (!asleep(it)) turn(it, false) } }
    }

    private fun turn(context: Context, on: Boolean): Boolean {
        val mine = synchronized(this) {
            // Before the key goes out: once the screen is off, the TV may stop before anyone gets to ask it not to.
            turningOff = !on
            sync()
            ++turn
        }
        val sent = RemoteInput.key(if (on) WAKE else SLEEP)
        worker.schedule({ check(context, on, mine, sent) }, if (sent) FOLLOWS else 0, TimeUnit.MILLISECONDS)
        return sent
    }

    private fun check(context: Context, on: Boolean, mine: Int, sent: Boolean) {
        if (synchronized(this) { mine != turn }) return
        if (!sent || !needsPowerKey(on, !asleep(context))) return settled(mine)
        Log.i(TAG, "this TV does not follow the key for ${if (on) "on" else "off"}, so the power key is pressed")
        RemoteInput.key(POWER)
        worker.schedule({ settled(mine) }, FOLLOWS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun settled(mine: Int) {
        if (mine != turn) return
        turningOff = false
        sync()
    }

    internal fun staysReachable(switchedOn: Boolean, remoteOn: Boolean, phones: Int, asleep: Boolean, turningOff: Boolean) =
        switchedOn && remoteOn && phones > 0 && (asleep || turningOff)

    /** The plain power key does the opposite of how things are, so it is only for a TV that did not follow. */
    internal fun needsPowerKey(wanted: Boolean, on: Boolean) = wanted != on
}

/**
 * What a press of power means: on for a TV that is off, off for one that is on.
 *
 * A TV takes a few seconds to show a picture, and people press again. So for a moment after a press, another one still
 * means the same thing, and does nothing once the TV is there.
 */
internal class PowerButton(private val clock: () -> Long) {
    private var wanted = false
    private var at: Long? = null

    /** True: turn it on. False: turn it off. Null: nothing to do. */
    fun press(on: Boolean): Boolean? {
        val now = clock()
        val before = at
        if (before == null || now - before >= if (wanted) COMING_ON else GOING_OFF) {
            wanted = !on
            at = now
        }
        return wanted.takeIf { it != on }
    }

    companion object {
        const val COMING_ON = 4_000L
        const val GOING_OFF = 1_200L
    }
}
