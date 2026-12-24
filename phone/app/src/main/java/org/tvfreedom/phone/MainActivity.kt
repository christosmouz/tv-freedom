package org.tvfreedom.phone

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import org.tvfreedom.phone.tv.IdentityStore
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Memory
import org.tvfreedom.phone.tv.NetworkFinder
import org.tvfreedom.phone.tv.PhoneKeys
import org.tvfreedom.phone.tv.Vault
import org.tvfreedom.phone.ui.App
import org.tvfreedom.phone.ui.Looks
import org.tvfreedom.phone.ui.ModelActions
import org.tvfreedom.phone.ui.OldPhone
import org.tvfreedom.phone.web.PageView
import org.tvfreedom.phone.web.Reader
import org.tvfreedom.phone.web.Recorder
import java.io.File
import kotlin.math.roundToInt

class PhoneModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("remote", Context.MODE_PRIVATE)
    private val identity = IdentityStore(app)
    private val keys = Vault(File(app.noBackupFilesDir, "keys.bin"), "keys-wrap")
    private val vibrator = app.getSystemService(Vibrator::class.java)

    val app = AppModel(
        viewModelScope,
        Memory({ prefs.getString(it, null) }, { name, value -> prefs.edit().putString(name, value).apply() }),
        NetworkFinder(app),
        ::tick,
        keys = PhoneKeys({ keys.read()?.decodeToString() }, { keys.write(it.toByteArray()) }),
        identity = identity::get,
    )

    private fun tick() {
        if (vibrator?.hasVibrator() != true) return
        val effect = if (Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        else VibrationEffect.createOneShot(8, VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        else vibrator.vibrate(effect)
    }

    override fun onCleared() = app.close()
}

class MainActivity : ComponentActivity() {
    private val model by lazy { viewModels<PhoneModel>().value.app }
    private var volumeDown: Int? = null

    private var page: PageView? = null
    private val reader by lazy { Reader(this) }
    private var recorder: Recorder? = null
    private var full: Pair<View, () -> Unit>? = null

    private val askMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        model.note(if (yes) "Now hold the button while you talk." else "Android did not allow the microphone.")
    }
    private var picked: ValueCallback<Array<Uri>>? = null
    private val pick = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        picked?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(it.resultCode, it.data))
        picked = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        // Not from the screen, which is not drawn any more once the app has left it.
        lifecycleScope.launch { model.ui.collect { live(it) } }
        setContent {
            val ui by model.ui.collectAsState()
            val actions = remember { ModelActions(model) }
            Looks { App(ui, actions, ::pageBack) { Page(ui) } }
        }
        if (savedInstanceState == null) take(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); take(intent) }

    private fun take(intent: Intent?) {
        when (val handed = Handed.of(this, intent)) {
            is Handed.ToShow -> model.share(handed.what)
            is Handed.Join -> model.accept(handed.invitation)
            is Handed.StartApp -> model.startApp(handed.pin, handed.app)
            null -> {}
        }
    }

    // The TV's own page

    @Composable
    private fun Page(ui: Ui) {
        val at = ui.page.address ?: return
        val pin = ui.tv?.pin
        if (!PageView.works) return OldPhone(ui.tv?.name ?: "TV") { hands.browse("$at/") }
        val density = LocalDensity.current
        val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val typing = WindowInsets.ime.getBottom(density) > 0
        fun css(pixels: Int) = (pixels / density.density).roundToInt()
        val bottom = css(bars.getBottom(density))
        // The page goes a little way into the bottom edge, as under the thin line of a phone steered by gestures. Buttons need all of it.
        val buttons = WindowInsets.tappableElement.getBottom(density) > 0
        val edges = listOf(
            css(bars.getTop(density)), css(bars.getRight(density, LayoutDirection.Ltr)),
            if (typing) 0 else if (buttons) (bottom / .6f).roundToInt() else bottom, css(bars.getLeft(density, LayoutDirection.Ltr)),
        )
        key(at, pin) {
            AndroidView(
                factory = { context ->
                    // The key went while this was about to be drawn: an empty place, for the moment until the screen changes.
                    val key = model.pageKey() ?: return@AndroidView View(context)
                    PageView(context, at, key, hands).also { it.edges(edges); page = it; model.hands = it; live(model.ui.value) }
                },
                modifier = Modifier.fillMaxSize().imePadding(),
                onRelease = {
                    if (page === it) { page = null; model.hands = null; recorder?.drop(); recorder = null; showFull(null) {} }
                    (it as? PageView)?.close()
                },
                update = { (it as? PageView)?.edges(edges) },
            )
        }
    }

    private fun live(ui: Ui) {
        val on = ui.screen == Screen.PAGE && ui.page.live
        if (!on) { recorder?.drop(); recorder = null; reader.hush() }
        page?.live(on)
    }

    private fun pageBack() {
        full?.let { (_, leave) -> return leave() }
        // As Home does: the app stays, ready to come back.
        val open = page ?: return leaveApp()
        open.back(::leaveApp)
    }

    private fun leaveApp() { moveTaskToBack(true) }

    private fun showFull(view: View?, leave: () -> Unit) {
        val screen = window.decorView as ViewGroup
        full?.let { (old, _) -> screen.removeView(old) }
        full = view?.let { it to leave }
        view?.setBackgroundColor(android.graphics.Color.BLACK) // around a film
        if (view != null) screen.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** What the page can ask for, each only from the paired TV's own page, see PageBridge. */
    private val hands = object : PageView.App {
        override fun refused() = model.pageRefused()
        override fun lost(on: Boolean) = model.pageLost(on)
        override fun failed() = model.pageFailed()
        override fun tick() = model.feel()
        override fun say(words: String, language: String) = reader.say(words, language)
        override fun hush() = reader.hush()
        override fun tvs() = model.sheet(true)

        override fun record() {
            val on = page ?: return
            // Only for a finger that is on the screen now.
            if (!on.touched) return on.heard(null, "Hold the button while you talk")
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                on.heard(null, " ")
                return askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }
            recorder?.drop()
            recorder = Recorder { sound -> runOnUiThread { page?.heard(sound, "The microphone is not free") } }.also { it.start() }
        }

        override fun heard() { recorder?.stop(); recorder = null }

        override fun browse(url: String) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
            catch (e: ActivityNotFoundException) { model.note("This phone has no browser to open that.") }
        }

        override fun appIcon(id: String) = model.appIcon(id) { pin, name, picture ->
            if (!addAppIcon(this@MainActivity, pin, id, name, picture)) model.note("This phone's home screen takes no icons from apps.")
        }

        override fun pick(params: WebChromeClient.FileChooserParams, take: ValueCallback<Array<Uri>>): Boolean {
            picked?.onReceiveValue(null)
            picked = take
            return try { pick.launch(params.createIntent()); true } catch (e: ActivityNotFoundException) { picked = null; false }
        }

        override fun fullScreen(view: View?, leave: () -> Unit) = showFull(view, leave)
    }

    override fun onDestroy() { reader.close(); super.onDestroy() }

    override fun onStart() { super.onStart(); model.start() }

    override fun onStop() { model.stop(); super.onStop() }

    /** A call, the notifications, another app: a finger or a volume key lifted now would not be heard here. */
    override fun onPause() { letGo(); super.onPause() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) letGo()
    }

    private fun letGo() { volumeDown = null; model.volumeKey(null) }

    /** The phone's own volume keys are the TV's while its remote is on the screen. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> Key.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> Key.VOLUME_DOWN
            KeyEvent.KEYCODE_VOLUME_MUTE -> Key.MUTE
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (!model.steersVolume) return super.dispatchKeyEvent(event)
            volumeDown = event.keyCode
            model.volumeKey(key)
            return true
        }
        if (volumeDown != event.keyCode) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) letGo()
        return true
    }
}
