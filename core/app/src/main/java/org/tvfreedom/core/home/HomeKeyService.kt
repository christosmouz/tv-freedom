package org.tvfreedom.core.home

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Makes the remote's Home button open this home screen.
 *
 * Some TVs keep their own home screen on the Home button whatever the owner
 * picks, and switching that home screen off leaves them with nothing to show.
 * So nothing is switched off: this only listens for the one button and opens
 * Home when it is pressed. It reads nothing from the screen. Switching it off
 * in Android's accessibility settings gives the button back to the TV.
 */
class HomeKeyService : AccessibilityService() {
    private var others: Set<String> = emptySet()
    private var openedAt = 0L

    override fun onServiceConnected() {
        // Every other home screen on the TV: the maker's own, and any stand-in Android falls back to.
        others = runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .mapNotNull { it.activityInfo?.packageName }.filter { it != packageName && it != "com.android.tv.settings" && it != "com.android.settings" }.toSet()
        }.getOrDefault(emptySet())
        // Android keeps this service alive, so the phone remote comes back with it after a restart or an update.
        runCatching { org.tvfreedom.core.remote.RemoteService.sync(this) }
        // Just after the TV starts, show this home screen instead of the TV's own.
        if (SystemClock.elapsedRealtime() < 3 * 60_000) open()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_UP) open()
        return true
    }

    private fun open() {
        openedAt = SystemClock.elapsedRealtime()
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClass(this, HomeActivity::class.java)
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
        if (pkg !in others) return
        if (SystemClock.elapsedRealtime() - openedAt < 800) return
        open()
    }
    override fun onInterrupt() {}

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

        /** Switches the service on, where the owner's setup allowed this app to change the TV's settings. */
        fun enable(context: Context) {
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
