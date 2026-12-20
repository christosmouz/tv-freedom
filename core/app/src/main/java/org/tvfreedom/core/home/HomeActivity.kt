package org.tvfreedom.core.home

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.shield.CutOff
import org.tvfreedom.core.setup.SetupFlow
import org.tvfreedom.core.setup.SetupStatus
import org.tvfreedom.core.ui.TvfTheme

/** The home screen. Shows first-run setup until the owner has finished it. */
class HomeActivity : ComponentActivity() {

    private lateinit var prefs: Prefs
    private var apps by mutableStateOf<List<TvApp>>(emptyList())
    private var status by mutableStateOf(SetupStatus())
    private var resumes by mutableIntStateOf(0)
    private var homePresses by mutableIntStateOf(0)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    private var stopWatchingInputs: () -> Unit = {}

    private val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        status = readStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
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
        HomeKeyService.enable(this)
        setContent {
            TvfTheme {
                if (prefs.onboarded) {
                    HomeScreen(
                        apps = apps,
                        prefs = prefs,
                        resumes = resumes,
                        homePresses = homePresses,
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
                        status = status,
                        resumes = resumes,
                        onRequestMic = { requestMic.launch(Manifest.permission.RECORD_AUDIO) },
                        onTimeZone = { start(Intent(Settings.ACTION_DATE_SETTINGS), "date settings") },
                        onSwitchedOn = {
                            // The grants are in: take the Home button, and read again what is true.
                            HomeKeyService.enable(this)
                            status = readStatus()
                        },
                        onDone = { prefs.updateOnboarded(true) },
                    )
                }
            }
        }
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already here: go back to the home screen itself.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
    }

    override fun onResume() {
        super.onResume()
        status = readStatus()
        resumes++
        // Home is the first thing on screen after the TV starts, so this is
        // also what brings the cut-off back after a restart.
        CutOff.sync(this)
        // Twice a day at most: ask whether the apps from Get apps have newer releases.
        if (prefs.onboarded) org.tvfreedom.core.store.Updates.refresh(this)
        // An update of the TV can switch apps back on that were turned off. Notice it.
        if (prefs.onboarded) Thread { org.tvfreedom.core.tv.Cleanup.look(applicationContext) }.start()
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        stopWatchingInputs()
        super.onDestroy()
    }

    private fun refresh() {
        lifecycleScope.launch {
            apps = withContext(Dispatchers.Default) { loadApps(this@HomeActivity) + loadInputs(this@HomeActivity) }
        }
    }

    /** Reads what is actually true on this TV right now. Unknown counts as no. */
    private fun readStatus() = SetupStatus(
        isHome = runCatching {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == packageName
        }.getOrDefault(false) || HomeKeyService.enabled(this),
        isAssistant = runCatching {
            Settings.Secure.getString(contentResolver, "assistant")?.startsWith("$packageName/") == true
        }.getOrDefault(false),
        micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED,
    )

    private fun start(intent: Intent, what: String) {
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "launch $what failed", it) }
    }

    companion object {
        private const val TAG = "tvf-home"
    }
}
