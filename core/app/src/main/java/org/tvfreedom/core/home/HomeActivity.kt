package org.tvfreedom.core.home

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.settings.Open
import org.tvfreedom.core.shield.CutOff
import org.tvfreedom.core.setup.SetupFlow
import org.tvfreedom.core.setup.fillFavorites
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupWork
import org.tvfreedom.core.ui.Effects
import org.tvfreedom.core.ui.KeyPace
import org.tvfreedom.core.ui.TvfTheme

/** The home screen. Shows first-run setup until the owner has finished it. */
class HomeActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private var apps by mutableStateOf<List<TvApp>>(emptyList())
    private var resumes by mutableIntStateOf(0)
    private var homePresses by mutableIntStateOf(0)
    private var asks by mutableIntStateOf(0)
    private var asked: Open? = null

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // One install or update sends several of these in a row: act once, after the last.
            refresh(after = 400)
            lookForReturned(after = 1_500)
        }
    }

    private var refreshing: Job? = null
    private var looking: Job? = null
    private var proving: Job? = null

    private var stopWatchingInputs: () -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs.of(this)
        Effects.measure(this)
        // First of all, so the tiles are being read while the screen is still being built.
        refresh()
        // A home screen has nowhere to go back to.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        // A console switched on or a cable pulled out shows on Home straight away.
        stopWatchingInputs = watchInputs(this) { refresh() }
        // The phone remote, when the owner has switched it on.
        org.tvfreedom.core.remote.RemoteService.sync(this)
        HomeKeyService.keepOn(this)
        // Read once, so that opening Home later does not lead there again.
        if (prefs.onboarded && savedInstanceState == null) asked = pageIn(intent)
        intent.removeExtra(AT_CONTROL)
        intent.removeExtra(AT_PAGE)
        setContent {
            TvfTheme(prefs.textSize.factor) {
                if (prefs.onboarded) {
                    HomeScreen(
                        apps = apps,
                        prefs = prefs,
                        resumes = resumes,
                        homePresses = homePresses,
                        asks = asks,
                        asked = { asked.also { asked = null } },
                        onLaunch = { start(it.launchIntent, it.packageName) },
                        // Android's own uninstaller: it asks to confirm, then removes the app and its data.
                        onUninstall = { start(Intent(Intent.ACTION_DELETE, Uri.parse("package:${it.packageName}")), "uninstall") },
                        onSystemSettings = { start(settingsIntent(), "settings") },
                        onRunSetup = { prefs.updateOnboarded(false) },
                    )
                } else {
                    SetupFlow(
                        prefs = prefs,
                        apps = apps.filter { it.input == null },
                        onDone = {
                            prefs.fillFavorites(apps)
                            prefs.updateOnboarded(true)
                            lookForReturned(after = 3_000)
                        },
                    )
                }
            }
        }
        // Every page has its own full picture behind it. A window colour under that would be painted for nothing.
        window.setBackgroundDrawable(null)
        if (prefs.onboarded) lookForReturned(after = 3_000)
    }

    private val pace = KeyPace()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // An app button nobody has given a meaning. Left alone, Android turns it into OK, and the highlighted app would open.
        if (Buttons.onlyNumbered(event.keyCode)) return true
        val direction = event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        if (direction && event.action == KeyEvent.ACTION_DOWN &&
            !pace.take(event.repeatCount, event.eventTime, SystemClock.uptimeMillis())
        ) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already here: go back to the home screen itself.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
        pageIn(intent)?.let {
            asked = it
            asks++
        }
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Buttons.inFront = true
        resumes++
        // Home is the first thing on screen after the TV starts, so this is
        // also what brings the cut-off back after a restart.
        CutOff.sync(this)
        // Twice a day at most: ask whether the apps from Get apps have newer releases.
        if (prefs.onboarded) org.tvfreedom.core.store.Updates.refresh(this)
        // Anything of a clean-up that is not finished, and the way back to Google's home after an uninstall.
        Cleanup.tend(this)
        proving?.cancel()
        proving = lifecycleScope.launch {
            // Opened by the Home button, or by Android as the TV's home screen, and still here a moment later.
            delay(2_000)
            if (intent.hasCategory(Intent.CATEGORY_HOME) && !intent.getBooleanExtra(UNASKED, false)) Cleanup.homeShown(applicationContext)
            delay(HOLDS_MS)
            Cleanup.homeHolds(applicationContext)
        }
        // A clean-up on trial may have ended while another app was in front.
        if (prefs.onboarded && Cleanup.trial != null) lookForReturned()
    }

    override fun onPause() {
        Buttons.inFront = false
        proving?.cancel()
        super.onPause()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Another app took the screen. Home then does nothing for hours, so what it no longer uses,
        // mostly files of the apps it looked at, would stay in memory that the other app could use.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) lifecycleScope.launch(Dispatchers.Default) { Runtime.getRuntime().gc() }
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        stopWatchingInputs()
        prefs.close()
        super.onDestroy()
    }

    /** Reads the apps and the TV's sockets again. The first time, what was there last time shows meanwhile. */
    private fun refresh(after: Long = 0) {
        val first = refreshing == null
        refreshing?.cancel()
        refreshing = lifecycleScope.launch {
            delay(after)
            if (first) apps = withContext(Dispatchers.Default) { AppShelf.remembered(applicationContext) }
            val now = withContext(Dispatchers.Default) { loadApps(applicationContext) + loadInputs(this@HomeActivity) }
            // The same as before: leave the screen alone.
            if (!sameTiles(now, apps)) apps = now
        }
    }

    /**
     * An update of the TV can switch apps back on that were turned off. That
     * asks Android about every app in the catalog, so it waits until Home has
     * settled, and runs again only when an app on the TV changed.
     */
    private fun lookForReturned(after: Long = 0) {
        if (!prefs.onboarded) return
        looking?.cancel()
        looking = lifecycleScope.launch {
            delay(after)
            CleanupWork.desk(applicationContext).look()
        }
    }

    /** The page of Settings that [intent] asks for. */
    private fun pageIn(intent: Intent): Open? =
        if (intent.getBooleanExtra(AT_CONTROL, false)) Open.Control else intent.getStringExtra(AT_PAGE)?.let { p -> Open.entries.firstOrNull { it.name == p } }

    private fun start(intent: Intent, what: String) {
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "launch $what failed", it) }
    }

    companion object {
        /** From another page of this app. */
        fun openControl(context: Context) =
            context.startActivity(Intent(context, HomeActivity::class.java).putExtra(AT_CONTROL, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        /** Asks for the page Control of this TV instead of Home, for the restart that page asks for. */
        const val AT_CONTROL = "tvf.control"

        /** The name of the page to show, one of [Open]. */
        const val AT_PAGE = "tvf.page"
        private const val TAG = "tvf-home"

        /** On the intent when this app opened Home by itself, right after the TV started. */
        const val UNASKED = "unasked"

        /** On screen for this long means it does not stop at its start. */
        private const val HOLDS_MS = 2 * 60_000L
    }
}
