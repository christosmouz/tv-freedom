package org.tvfreedom.core.remote

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import java.text.BreakIterator

/**
 * The TV's keyboard while a phone types: one with nothing to see. The letters
 * are on the phone, and what is typed there goes into the text box from here,
 * in any language. Every button goes on to the app untouched.
 *
 * It is only ever chosen for as long as the phone has the turn. See
 * [TvKeyboard], which chooses it and puts the owner's own back. What is typed
 * is passed on and nothing else: not kept, not logged, not sent back.
 */
class PhoneKeyboard : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())

    /** The app on screen wants a keyboard. */
    private var asked = false

    /** What the highlight is in, by Android's numbers. 0 is something that takes no text. */
    @Volatile private var kind = 0
    val takesText get() = kind != 0

    /** Android has handed this keyboard its pass, without which it may do nothing. */
    @Volatile var inPlace = false
        private set

    /** The app on screen has been introduced. */
    @Volatile var introduced = false
        private set

    /** A text box is open: something to type into has the highlight, and its app asked for a keyboard. */
    @Volatile var box = false
        private set

    override fun onCreate() {
        super.onCreate()
        TvKeyboard.came(this)
    }

    override fun onDestroy() {
        TvKeyboard.went(this)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCreateInputMethodInterface() = object : InputMethodImpl() {
        override fun attachToken(token: IBinder?) {
            super.attachToken(token)
            inPlace = true
            TvKeyboard.placed()
        }

        override fun showSoftInput(flags: Int, resultReceiver: android.os.ResultReceiver?) {
            super.showSoftInput(flags, resultReceiver)
            asked = true
            look()
        }

        override fun hideSoftInput(flags: Int, resultReceiver: android.os.ResultReceiver?) {
            super.hideSoftInput(flags, resultReceiver)
            asked = false
            look()
        }
    }

    // Nothing to see, whatever is asked for.
    override fun onEvaluateInputViewShown() = false
    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        kind = attribute?.inputType ?: 0
        introduced = true
        look()
    }

    override fun onFinishInput() {
        kind = 0
        look()
    }

    private fun look() {
        box = asked && kind != 0
        main.removeCallbacks(over)
        // The highlight left the box and the app did not say it needs no keyboard any more. Said for it, or the next
        // keyboard would come up with nothing to type into. Not at once: between two boxes there is a moment with none.
        if (asked && kind == 0) main.postDelayed(over, 400)
    }
    private val over = Runnable { if (asked && kind == 0) requestHideSelf(0) }

    /** Android asks here before the app gets the button. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount > 0) return keyCode == brought
        brought = if (!TvKeyboard.fromPhone(event) && TvKeyboard.remote(keyCode)) keyCode else 0
        return brought != 0
    }
    private var brought = 0

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = (keyCode == brought).also { if (it) brought = 0 }

    fun type(text: String): Boolean = takesText && currentInputConnection?.commitText(text, 1) == true

    /** Takes away what is marked, or else the last letter. Not with the delete button: what is typed next would overtake it. */
    fun delete(): Boolean {
        val to = currentInputConnection
        if (!takesText || to == null) return false
        if (!to.getSelectedText(0).isNullOrEmpty()) return to.commitText("", 1)
        val length = lastLetter(to.getTextBeforeCursor(64, 0)?.toString().orEmpty())
        if (length > 0) to.deleteSurroundingText(length, 0) else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        return true
    }

    /** What the button at the end of the keyboard would do: search, go on, send. */
    fun enter(): Boolean {
        if (!takesText || currentInputConnection == null) return false
        if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        return true
    }

    /** Hands over to the keyboard called [id]. A keyboard may do this itself, with no right to change the TV's settings. */
    fun handOver(id: String, language: InputMethodSubtype?) {
        @Suppress("DEPRECATION")
        when {
            Build.VERSION.SDK_INT < 28 -> getSystemService(InputMethodManager::class.java).setInputMethod(window?.window?.attributes?.token, id)
            language != null -> switchInputMethod(id, language)
            else -> switchInputMethod(id)
        }
    }

    companion object {
        /** How long the last letter is as people count: an accent or a skin colour belongs to what it sits on. */
        internal fun lastLetter(text: String): Int {
            if (text.isEmpty()) return 0
            val letters = BreakIterator.getCharacterInstance()
            letters.setText(text)
            letters.last()
            return text.length - letters.previous().coerceAtLeast(0)
        }
    }
}
