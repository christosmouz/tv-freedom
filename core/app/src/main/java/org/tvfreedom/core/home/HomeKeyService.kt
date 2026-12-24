package org.tvfreedom.core.home

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.tvfreedom.core.dream.AmbientDream
import org.tvfreedom.core.remote.RemoteServer
import org.tvfreedom.core.remote.TvKeyboard
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupEngine

/**
 * Makes the remote's Home button open this home screen.
 *
 * Some TVs keep their own home screen on the Home button whatever the owner
 * picks, and switching that home screen off leaves them with nothing to show.
 * So nothing is switched off: this only listens for the button and opens Home
 * when it is pressed. The buttons for settings and for an app do what [Buttons]
 * says. Any button on the TV's own remote also tells [TvKeyboard] who is
 * pressing. It reads nothing from the screen. Switching it off
 * in Android's accessibility settings gives the button back to the TV.
 */
class HomeKeyService : AccessibilityService() {
    /** Whether an app is one of the TV's other home screens. Looked up once each. */
    private val homes = HashMap<String, Boolean>()
    private var openedAt = 0L

    /** Whether a screensaver is on, of any app. Android says so itself. */
    private var dreaming = false
    private val dreams = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { dreaming = intent.action == Intent.ACTION_DREAMING_STARTED }
    }

    /** Another app's screensaver covers what opens. It only ends when the button reaches it, so then the button is passed on. */
    private fun behindAnother() = dreaming && !AmbientDream.isShowing

    override fun onServiceConnected() {
        homes.clear()
        registerReceiver(dreams, IntentFilter(Intent.ACTION_DREAMING_STARTED).apply { addAction(Intent.ACTION_DREAMING_STOPPED) })
        Buttons.load(this)
        // Android keeps this service alive, so the phone remote comes back with it after a restart or an update.
        runCatching { org.tvfreedom.core.remote.RemoteService.sync(this) }
        // Just after the TV starts, show this home screen instead of the TV's own.
        if (SystemClock.elapsedRealtime() < 3 * 60_000) open(byButton = false)
    }

    /** The button that brought the TV's keyboard back, until it is let go. */
    private var brought = 0

    /** Buttons whose press was taken. Letting go of them is not the TV's business either. */
    private val taken = HashSet<Int>()

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!TvKeyboard.fromPhone(event)) {
            if (event.action == KeyEvent.ACTION_UP) { if (event.keyCode == brought) { brought = 0; return true } }
            else if (event.repeatCount > 0) { if (event.keyCode == brought) return true }
            else {
                RemoteServer.remotePressed()
                brought = if (TvKeyboard.remote(event.keyCode)) event.keyCode else 0
                if (brought != 0) return true
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_HOME) {
            if (Cleanup.standsBack(this)) return false
            if (event.action == KeyEvent.ACTION_UP) { open(); AmbientDream.leave() }
            return !behindAnother()
        }
        if (Buttons.fixed(event.keyCode)) return false
        val which = if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN) -event.scanCode else event.keyCode
        if (event.action == KeyEvent.ACTION_UP) return taken.remove(which)
        if (which in taken && event.repeatCount > 0) return true
        val waiting = Buttons.asking()
        if (waiting != null) waiting(Buttons.of(event))
        else {
            val opens = runCatching { Buttons.target(this, event) }.getOrNull() ?: return false
            // The TV's settings are not its home screen, but on some TVs both are the same app.
            openedAt = SystemClock.elapsedRealtime()
            if (runCatching { startActivity(opens) }.isFailure) return false
            AmbientDream.leave()
            if (behindAnother()) return false
        }
        taken += which
        return true
    }

    /** Every other home screen on the TV: the maker's own, and any stand-in Android falls back to. */
    private fun isOtherHome(pkg: String) = homes.getOrPut(pkg) {
        pkg != packageName && !staysOpen(pkg) && runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(pkg), 0).isNotEmpty()
        }.getOrDefault(false)
    }

    private fun open(byButton: Boolean = true) {
        // This app kept stopping, so the TV's own home screen is what the owner gets for now.
        if (Cleanup.standsBack(this)) return
        openedAt = SystemClock.elapsedRealtime()
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClass(this, HomeActivity::class.java)
                    .putExtra(HomeActivity.UNASKED, !byButton)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            )
        }
    }

    /**
     * Some TVs handle the Home button before any app can see it. There the
     * TV's own home screen does open, and this sends the owner on to theirs
     * the moment it appears.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // Keyboards and small windows send this too. Only a page of an app counts as what is on screen.
        val pkg = event.packageName?.toString() ?: return
        if (runCatching { packageManager.getActivityInfo(ComponentName(pkg, event.className.toString()), 0) }.isSuccess) front = pkg
        if (!isOtherHome(pkg)) return
        if (SystemClock.elapsedRealtime() - openedAt >= 800) {
            again = 0
            open()
            return
        }
        // Ours is opening already, and this one may only be passing. On a busy TV it can also come last and stay,
        // so it is looked at once more. A few times at most: two home screens never take turns for ever.
        main.removeCallbacks(stillThere)
        if (again < 3) main.postDelayed(stillThere, 900)
    }

    private val main = Handler(Looper.getMainLooper())
    private var again = 0
    private val stillThere = Runnable {
        if (isOtherHome(front)) {
            again++
            open()
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(stillThere)
        runCatching { unregisterReceiver(dreams) }
        super.onDestroy()
    }

    override fun onInterrupt() {}

    /** Switched off while the app runs: that is the owner in Android's settings, and it stays off. */
    override fun onUnbind(intent: Intent?): Boolean {
        if (!enabled(this)) state(this).edit().putBoolean(NO, true).apply()
        return super.onUnbind(intent)
    }

    companion object {
        /** The app on screen, as far as it is known. Kept for the phone remote and never written down. */
        @Volatile var front = ""
            private set

        /** Whether the TV has this service switched on, which is what makes the Home button open this app. */
        fun enabled(context: Context): Boolean = runCatching {
            val me = ComponentName(context, HomeKeyService::class.java)
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == me }
        }.getOrDefault(false)

        private const val NO = "home_key_no"
        private fun state(context: Context) = context.getSharedPreferences("tvf_home_key", Context.MODE_PRIVATE)

        /**
         * Answer Home on some TVs and are pages of their own as well. Sending the owner on would close them:
         * the TV's settings, and Google's setup.
         */
        internal fun staysOpen(pkg: String) = pkg in CleanupEngine.STAND_INS

        /** Switches the service on again after Android dropped it, unless the owner has switched it off. */
        fun keepOn(context: Context) {
            if (!state(context).getBoolean(NO, false)) enable(context)
        }

        /** Switches the service on, where the owner's setup allowed this app to change the TV's settings. */
        fun enable(context: Context) {
            state(context).edit().remove(NO).apply()
            if (context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return
            runCatching {
                val me = ComponentName(context, HomeKeyService::class.java).flattenToString()
                val cr = context.contentResolver
                val now = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                val all = now.split(':').filter { it.isNotBlank() }
                if (all.none { ComponentName.unflattenFromString(it) == ComponentName.unflattenFromString(me) }) {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (all + me).joinToString(":"))
                }
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
        }
    }
}
