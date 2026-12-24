package org.tvfreedom.core.dream

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.ui.TvfTheme
import org.tvfreedom.core.weather.Weather

/**
 * Shows the chosen screensaver at once, for a TV where Android's own
 * screensaver is still another app. The buttons do what they do in the real one.
 */
class ScreensaverActivity : ComponentActivity() {
    private lateinit var media: NowPlaying

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        media = NowPlaying(this)
        val prefs = Prefs.of(this)
        Weather.refresh(prefs)
        setContent { TvfTheme { Screensaver(prefs, media) } }
        window.setBackgroundDrawable(null)
    }

    override fun onStart() {
        super.onStart()
        media.start()
    }

    override fun onStop() {
        media.stop()
        super.onStop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return super.dispatchKeyEvent(event)
        }
        val command = media.commandFor(event)
        // The press that opened this ends here too, and must not close it again.
        if (event.action == KeyEvent.ACTION_UP && event.downTime >= openedAt) if (command != null) media.send(command) else finish()
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) finish()
        return true
    }

    private val openedAt = android.os.SystemClock.uptimeMillis()

    companion object {
        private const val COMPONENTS = "screensaver_components"

        /** Whether this app is the TV's screensaver. */
        fun isOurs(context: Context): Boolean = runCatching {
            Settings.Secure.getString(context.contentResolver, COMPONENTS).orEmpty().split(',').firstOrNull()?.let(ComponentName::unflattenFromString) ==
                ComponentName(context, AmbientDream::class.java)
        }.getOrDefault(false)

        /** Makes this app the TV's screensaver, on a TV that allowed it to change such things during setup. */
        fun claim(context: Context) {
            if (isOurs(context) || context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
            runCatching {
                val to = context.contentResolver
                Settings.Secure.putString(to, COMPONENTS, ComponentName(context, AmbientDream::class.java).flattenToShortString())
                Settings.Secure.putInt(to, "screensaver_enabled", 1)
            }
        }

        /** Starts the TV's screensaver when it is this one, through the small system screen made for it. */
        fun start(context: Context) {
            val real = Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // On Android 13 and later that screen opens and closes without starting anything.
            val started = Build.VERSION.SDK_INT < 33 && isOurs(context) && runCatching { context.startActivity(real) }.isSuccess
            if (!started) context.startActivity(Intent(context, ScreensaverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
