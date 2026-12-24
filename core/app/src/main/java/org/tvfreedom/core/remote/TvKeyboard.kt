package org.tvfreedom.core.remote

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Decides which keyboard the TV uses. While a phone has the turn it is
 * [PhoneKeyboard], which shows nothing; otherwise it is the owner's own.
 *
 * The turn begins with a press on a phone. It ends with a press on the TV's
 * own remote, when the phone is gone, and with the app: whenever the app
 * starts, for whatever reason, it first puts the owner's keyboard back
 * ([start]). If it never starts again because it was removed or stopped by
 * force, Android itself goes back to the TV's keyboard.
 *
 * Android's other way, a wish for "no keyboard for now", is not used: with it
 * Google's keyboard waits for a screen it never gets, and holds back every
 * button of every remote meanwhile.
 */
object TvKeyboard {
    private const val TAG = "tvf-keyboard"
    private const val PLACE_MS = 500L
    private const val WATCH_MS = 5_000L

    @Volatile private var keyboard: PhoneKeyboard? = null
    @Volatile private var app: Context? = null
    private val turns = Turns { SystemClock.elapsedRealtime() }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Android did not take this keyboard, so it is not asked again until the app starts anew. */
    @Volatile private var refused = false

    /** The phone's turn, with the TV's keyboard out of the way. */
    internal val away get() = turns.phones

    /** A text box is open and waits for the phone. */
    internal val box get() = turns.phones && keyboard?.box == true

    /** The highlight is in something to type into, whether its app asked for a keyboard yet or not. */
    internal val takesText get() = turns.phones && keyboard?.takesText == true

    // Whether it worked. Each does something only there.
    internal fun type(text: String) = tell { it.type(text) }
    internal fun delete() = tell { it.delete() }
    internal fun enter() = tell { it.enter() }

    private fun tell(what: (PhoneKeyboard) -> Boolean): Boolean {
        if (!takesText) return false
        return runBlocking { withContext(Dispatchers.Main) { keyboard?.let(what) ?: false } }
    }

    /**
     * A phone is about to press [key]. True when that press is used up: the TV's own keyboard was open, and the press
     * only took it away and kept the text box. Otherwise an arrow meant for its letters would leave the box.
     */
    internal fun phone(context: Context, key: String): Boolean {
        if (refused || !turns.phone(key)) return false
        if (!take(context.applicationContext)) {
            turns.end()
            putBack(context.applicationContext)
            return false
        }
        main.removeCallbacks(watch)
        main.postDelayed(watch, WATCH_MS)
        return key in Turns.ARROWS && box
    }

    /** The page of a paired phone is open. */
    internal fun phoneThere() = turns.heard()

    /** The phone remote was switched off or its phones forgotten, or nothing from them gets through any more. */
    internal fun phoneGone() { if (turns.end()) giveBack() }

    /**
     * Whether a press the TV sees was made by a phone: by the buttons plugged in for it, or by nothing that is plugged
     * in just after a phone asked for something. A soundbar's or a receiver's remote comes the second way too.
     */
    fun fromPhone(event: KeyEvent): Boolean =
        event.device?.name == VirtualRemote.NAME || event.device?.isVirtual != false && RemoteServer.pressedJustNow()

    /**
     * A button on the TV's own remote went down, before the app on screen hears of it. True when the press is used up:
     * a text box is open, and what the press does is bring the TV's keyboard to it.
     */
    fun remote(code: Int): Boolean = when (turns.remote(code, box)) {
        Turns.Answer.Pass -> false
        Turns.Answer.Over -> false.also { giveBack() }
        Turns.Answer.Used -> true.also { giveBack() }
        // With the keyboard back first, Back would only close it again. The page goes first.
        Turns.Answer.Later -> false.also { main.postDelayed({ if (turns.endAfterBack()) giveBack() }, 500) }
    }

    private val watch = object : Runnable {
        override fun run() {
            if (!turns.phones) return
            if (turns.silent()) giveBack() else main.postDelayed(this, WATCH_MS)
        }
    }

    internal fun came(now: PhoneKeyboard) { keyboard = now }
    internal fun went(now: PhoneKeyboard) { if (keyboard === now) keyboard = null }

    /** Android put this keyboard in place. If no phone asked for it, it goes straight away again. */
    internal fun placed() { if (!turns.phones) main.post { if (!turns.phones) giveBack() } }

    /** The app starts. A keyboard left behind by a run that was cut short ends here, before anything else can go wrong. */
    fun start(context: Context) {
        if (ours(context) in listOf(read(context, DEFAULT)) + entries(read(context, ENABLED)).map(::idOf)) putBack(context)
    }

    /** The owner's keyboard, as Android writes it, also while a phone types. Empty when the TV has none. */
    fun owners(context: Context): String {
        val now = read(context, DEFAULT)
        return if (now == ours(context)) before(context).orEmpty() else now
    }

    // The three settings Android keeps this in.
    private const val DEFAULT = Settings.Secure.DEFAULT_INPUT_METHOD
    private const val ENABLED = Settings.Secure.ENABLED_INPUT_METHODS
    private const val LANGUAGE = Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE

    private fun ours(context: Context) = ComponentName(context.packageName, PhoneKeyboard::class.java.name).flattenToShortString()
    private fun read(context: Context, name: String): String = runCatching { Settings.Secure.getString(context.contentResolver, name) }.getOrNull().orEmpty()
    private fun note(context: Context) = context.getSharedPreferences("tv_keyboard", Context.MODE_PRIVATE)

    /** Changes settings, in this order. By the app's own right to do so, or else over the debugging link. */
    private fun write(context: Context, vararg what: Pair<String, String>): Boolean {
        if (runCatching { what.all { (name, value) -> Settings.Secure.putString(context.contentResolver, name, value) } }.getOrDefault(false)) return true
        // Only where the link is up already: nothing here is worth a question on the TV.
        if (!RemoteInput.ready || Looper.myLooper() == Looper.getMainLooper()) return false
        val command = what.joinToString(" && ") { (name, value) -> "settings put secure $name '${value.replace("'", "")}'" }
        return runBlocking { RemoteInput.shell(context, command) }.also { if (!it) Log.w(TAG, "the TV's settings could not be changed") }
    }

    /** Puts [PhoneKeyboard] in place and waits until it is. The owner's keyboard is written down first. */
    @Synchronized
    private fun take(context: Context): Boolean {
        app = context
        main.removeCallbacks(tidy)
        val ours = ours(context)
        val now = read(context, DEFAULT)
        if (now != ours) {
            // A TV without a keyboard of its own has none to take away, and none to give back.
            if (now.isEmpty()) return false
            note(context).edit().putString("id", now).putString("language", read(context, LANGUAGE)).commit()
            val enabled = entries(read(context, ENABLED))
            if (!write(context, ENABLED to (enabled.filter { idOf(it) != ours } + ours).joinToString(":"), DEFAULT to ours)) return false
        }
        val end = SystemClock.elapsedRealtime() + PLACE_MS
        while (keyboard?.inPlace != true) {
            if (SystemClock.elapsedRealtime() > end) {
                // A screen that takes no keys needs no keyboard yet. Android then puts this one in place when one does.
                if (read(context, DEFAULT) == ours) return true
                Log.w(TAG, "the TV did not take the phone's keyboard")
                refused = true
                return false
            }
            Thread.sleep(10)
        }
        // The app on screen comes right after, and with it whether a text box is open. Not every screen has one to tell of.
        val soon = SystemClock.elapsedRealtime() + 200
        while (keyboard?.introduced != true && SystemClock.elapsedRealtime() < soon) Thread.sleep(10)
        runBlocking { withContext(Dispatchers.Main) {} }
        return true
    }

    /** The owner's keyboard again. A text box that is still open gets it at once. */
    private fun giveBack() {
        val context = app ?: keyboard?.applicationContext ?: return
        val id = before(context)
        if (id != null) runCatching { keyboard?.handOver(id, language(context, id)) }.onFailure { Log.w(TAG, "handing over: ${it.message}") }
        app = context
        // Looked at again a little later: whatever that did, from then on the owner's keyboard is the chosen one.
        main.removeCallbacks(tidy)
        main.postDelayed(tidy, if (id == null || keyboard == null) 0 else 1_500)
    }

    private val tidy = Runnable { app?.let { if (!turns.phones) kotlin.concurrent.thread(isDaemon = true) { putBack(it) } } }

    /** Leaves the settings as they were before the phone. */
    @Synchronized
    private fun putBack(context: Context) {
        if (turns.phones) return
        val ours = ours(context)
        val rest = entries(read(context, ENABLED)).filter { idOf(it) != ours }.joinToString(":")
        val done = if (read(context, DEFAULT) == ours) {
            val id = before(context) ?: return
            write(context, LANGUAGE to note(context).getString("language", null).orEmpty().ifEmpty { "-1" }, DEFAULT to id, ENABLED to rest)
        } else write(context, ENABLED to rest)
        if (done) note(context).edit().clear().apply() else Log.w(TAG, "the TV's keyboard could not be put back yet")
    }

    /** The keyboard to go back to: the one written down, or if that is gone the TV's own. */
    private fun before(context: Context): String? {
        val there = runCatching { context.getSystemService(InputMethodManager::class.java).inputMethodList }.getOrNull()
            // Speaking counts as a keyboard too, and is not one to be left with.
            ?.filter { k -> k.id == note(context).getString("id", null) || k.subtypeCount == 0 || (0 until k.subtypeCount).any { k.getSubtypeAt(it).mode == "keyboard" } }
        val noted = note(context).getString("id", null)
        // Early in a start Android may not say what there is. Then what was written down counts.
        if (there.isNullOrEmpty()) return noted
        return pick(noted, there.map { it.id to (it.serviceInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) }, entries(read(context, ENABLED)).map(::idOf), ours(context))
    }

    private fun language(context: Context, id: String): InputMethodSubtype? {
        val hash = note(context).getString("language", null)?.toIntOrNull() ?: return null
        val info = context.getSystemService(InputMethodManager::class.java).inputMethodList.firstOrNull { it.id == id } ?: return null
        return (0 until info.subtypeCount).map(info::getSubtypeAt).firstOrNull { it.hashCode() == hash }
    }

    internal fun entries(list: String) = list.split(':').filter { it.isNotBlank() }
    internal fun idOf(entry: String) = entry.substringBefore(';')

    /** [there] is every keyboard on the TV, and whether it came with it. */
    internal fun pick(noted: String?, there: List<Pair<String, Boolean>>, enabled: List<String>, ours: String): String? {
        if (noted != null && noted != ours && there.any { it.first == noted }) return noted
        val others = there.filter { it.first != ours }
        return (others.firstOrNull { it.second && it.first in enabled } ?: others.firstOrNull { it.first in enabled } ?: others.firstOrNull { it.second })?.first
    }
}

/**
 * Whose turn it is to type: the phone's or the TV remote's. The one who
 * pressed last has it, and when in doubt it is the TV's.
 */
internal class Turns(private val clock: () -> Long) {
    @Volatile var phones = false
        private set
    private var heardAt = 0L
    private var leaving = false

    enum class Answer { Pass, Over, Used, Later }

    /** A press on the phone. True when its turn begins with it. */
    @Synchronized fun phone(key: String): Boolean {
        heardAt = clock()
        if (key in ELSE) return false
        leaving = false
        // Back closes the TV's keyboard, as it does from any remote.
        if (phones || key == "back") return false
        phones = true
        return true
    }

    @Synchronized fun heard() { heardAt = clock() }

    /** A press on the TV's own remote, with a text box open or not. */
    @Synchronized fun remote(code: Int, box: Boolean): Answer {
        if (!phones || code in NOT_TYPING) return Answer.Pass
        if (code == KeyEvent.KEYCODE_BACK && box) {
            leaving = true
            return Answer.Later
        }
        phones = false
        return if (box && code in MOVES) Answer.Used else Answer.Over
    }

    /** True when it was the phone's turn until now. */
    @Synchronized fun end(): Boolean = phones.also { phones = false }

    @Synchronized fun endAfterBack(): Boolean = leaving && end()

    /** To be asked now and then. True when nothing came from the phone for so long that its turn is over. */
    @Synchronized fun silent(): Boolean = clock() - heardAt >= SILENT && end()

    companion object {
        /** A phone whose page is open asks the TV something every second or two. */
        const val SILENT = 45_000L
        val ARROWS = setOf("up", "down", "left", "right")

        /** Buttons on the phone that say nothing about who is typing. */
        private val ELSE = setOf("volup", "voldown", "mute", "power", "play", "next", "prev", "rewind", "forward", "screensaver")
        private val MOVES = (KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER).toSet() + setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

        /** The same on the TV's remote. */
        private val NOT_TYPING = setOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
        )
    }
}
