package org.tvfreedom.core.remote

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.BufferedReader
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Presses buttons on the TV for the phone remote.
 *
 * Android lets no ordinary app press keys in another app. The debugging
 * shell may. So this class is not run inside the app: the app starts it from
 * its debugging link with `app_process`, straight out of the app's own
 * package file, and feeds it one line per press. It stays running, which is
 * what makes a press arrive at once and not after a second.
 *
 * The lines it takes are listed at [KeyLoop] and [PointerLoop]. It only answers
 * once, with "ready", and "mouse" after it when this TV can have a pointer.
 */
class Injector {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val instance = firstToAnswer(INPUT)
            val manager = instance.javaClass
            val inject = manager.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            // Its own way in is a little longer than the one for injected events, so nothing may follow it too closely.
            var plugged: VirtualRemote? = null
            var pluggedAt = 0L
            fun send(event: InputEvent, wait: Boolean = false) {
                (pluggedAt + 25 - SystemClock.uptimeMillis()).let { if (it > 0) Thread.sleep(it) }
                runCatching { inject.invoke(instance, event, if (wait) 2 else 0) } // 2: until the app has dealt with it
            }
            fun event(downAt: Long, action: Int, code: Int, repeat: Int, flags: Int) =
                KeyEvent(downAt, SystemClock.uptimeMillis(), action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD)
            val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            // The mouse is made the first time it is wanted: with none, no TV shows a pointer.
            val pointer = lazy {
                val mouse = runCatching { VirtualMouse() }.getOrNull()
                PointerLoop({ SystemClock.uptimeMillis() }, { on ->
                    // 1000 is the arrow, 0 is no picture at all. The place stays the same. Where Android does not know the call, its own fading is left.
                    runCatching { manager.getMethod("setPointerIconType", Int::class.javaPrimitiveType).invoke(instance, if (on) 1000 else 0) }
                }) { data -> runCatching { mouse?.report(data) } }
                    .also { thread(isDaemon = true, name = "pointer") { it.run() } }
            }
            val keys = object : KeyLoop.Keys {
                override fun tap(code: Int): Boolean {
                    val remote = plugged
                    if (remote == null || code !in VirtualRemote.KEYS) return false
                    return runCatching { remote.press(code) }.isSuccess.also { if (it) pluggedAt = SystemClock.uptimeMillis() else plugged = null }
                }

                override fun down(code: Int, downAt: Long, repeat: Int, long: Boolean) =
                    // A repeat waits for the app to finish with it, so a slow app never has steps left over when the finger lifts.
                    send(event(downAt, KeyEvent.ACTION_DOWN, code, repeat, if (long && repeat > 0) KeyEvent.FLAG_LONG_PRESS else 0), wait = repeat > 0)

                override fun up(code: Int, downAt: Long, cancelled: Boolean) =
                    send(event(downAt, KeyEvent.ACTION_UP, code, 0, if (cancelled) KeyEvent.FLAG_CANCELED else 0))

                override fun touch(x: Int, y: Int) {
                    // A mouse still gliding takes the screen away from the touch.
                    if (pointer.isInitialized()) {
                        pointer.value.settle()
                        Thread.sleep(60)
                    }
                    val at = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val e = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
                        e.source = InputDevice.SOURCE_TOUCHSCREEN
                        send(e, wait = true)
                        e.recycle()
                        if (action == MotionEvent.ACTION_DOWN) Thread.sleep(50)
                    }
                }

                override fun text(text: String) {
                    val events = map.getEvents(text.toCharArray())
                    if (events != null) return events.forEach { send(it) }
                    // Greek, accents, emoji: no key types these, so the whole text is pasted.
                    if (Clipboard.set(text)) {
                        Thread.sleep(60)
                        val now = SystemClock.uptimeMillis()
                        send(event(now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PASTE, 0, 0), wait = true)
                        send(event(now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PASTE, 0, 0), wait = true)
                        // What was typed may be a password, so it does not stay behind.
                        Clipboard.clear()
                        return
                    }
                    // One character at a time: a letter the key map does not know is skipped, the rest still arrives.
                    for (ch in text) map.getEvents(charArrayOf(ch))?.forEach { send(it) }
                }
            }
            if (PluggedIn.possible()) plugged = VirtualRemote.plug {
                (manager.getMethod("getInputDeviceIds").invoke(instance) as IntArray).toList().mapNotNull { manager.getMethod("getInputDevice", Int::class.javaPrimitiveType).invoke(instance, it) as? InputDevice }
            }
            println(if (PluggedIn.possible()) "ready mouse" else "ready")
            System.out.flush()
            KeyLoop(keys, { if (it != "v" || pointer.isInitialized()) pointer.value.add(it) }) { SystemClock.uptimeMillis() }.run(System.`in`.bufferedReader())
        }
    }
}

/** From Android 14 on the older of the two only answers inside an app, and this runs outside of any. */
private val INPUT = listOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")

/** The one instance of the first of these classes that this Android has and that gives it. */
internal fun firstToAnswer(classes: List<String>): Any =
    classes.firstNotNullOfOrNull { runCatching { Class.forName(it).getMethod("getInstance").invoke(null) }.getOrNull() }
        ?: error("none of $classes is there")

/** The TV's clipboard, as the debugging shell reaches it. The calls take different extras on each Android version. */
private object Clipboard {
    private val service: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "clipboard")
            Class.forName("android.content.IClipboard\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        }.getOrNull()
    }

    fun set(text: String) = call("setPrimaryClip", android.content.ClipData.newPlainText("", text))

    fun clear() = call("clearPrimaryClip", null) || set("")

    private fun call(name: String, clip: android.content.ClipData?): Boolean = runCatching {
        val s = service ?: return false
        val method = s.javaClass.methods.first { it.name == name }
        var named = false
        val args = method.parameterTypes.map { type ->
            when (type) {
                android.content.ClipData::class.java -> clip
                // The first text is who is calling, the one after it an attribution nobody needs.
                String::class.java -> if (named) null else "com.android.shell".also { named = true }
                else -> 0 // the owner's user, and the TV's own screen
            }
        }
        method.invoke(s, *args.toTypedArray())
        true
    }.getOrDefault(false)
}

/**
 * Turns lines into key presses, one at a time and in order.
 *
 * `k <keycode>` presses a key. `t <text>` types text (URL-encoded).
 * `h <keycode> <ms>` holds a key down and repeats it, faster and faster until
 * the steps are that far apart. `l <keycode>` holds a key down without
 * repeating it, for a long press. `r <ms>` lets go of the held key, `a` says
 * the finger is still there, `p <x> <y>` touches the screen there, `q` quits.
 *
 * A held key never outlives its finger: with no line for [LEASE] the key is
 * let go, whatever happened to the phone, the network or the app.
 */
internal class KeyLoop(private val keys: Keys, private val pointer: (String) -> Unit = {}, private val clock: () -> Long) {
    interface Keys {
        /** One short press, as a remote that is plugged in makes it. False when this TV has no such thing: then it is made with [down] and [up]. */
        fun tap(code: Int): Boolean = false
        fun down(code: Int, downAt: Long, repeat: Int, long: Boolean)
        fun up(code: Int, downAt: Long, cancelled: Boolean)
        fun text(text: String)
        fun touch(x: Int, y: Int)
    }

    private val lines = LinkedBlockingQueue<String>()
    @Volatile private var heard = 0L

    private var held = 0
    private var pressed = false
    private var long = false
    private var downAt = 0L
    private var repeats = 0
    private var gap = 0L
    private var fastest = 0L
    private var nextAt = 0L

    fun run(input: BufferedReader) {
        thread(isDaemon = true, name = "lines") {
            while (true) {
                val line = runCatching { input.readLine() }.getOrNull() ?: "q"
                heard = clock()
                // Whoever presses keys is done pointing.
                if (line.startsWith("k ") || line.startsWith("h ") || line.startsWith("l ")) pointer("v")
                if (line.startsWith("m ") || line.startsWith("b ") || line == "v") pointer(line) else if (line != "a") lines.put(line)
                if (line == "q") break
            }
        }
        while (true) {
            // A line that is already here goes first, so letting go always beats the next repeat.
            val line = if (held == 0) lines.take() else lines.poll((minOf(nextAt, heard + LEASE) - clock()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            when {
                line == "q" -> {
                    release(cancelled = long)
                    return
                }
                line != null -> carryOut(line)
                clock() - heard >= LEASE -> release(cancelled = long)
                clock() >= nextAt -> repeat()
            }
        }
    }

    private fun carryOut(line: String) {
        val words = line.split(' ')
        val number = words.getOrNull(1)?.toIntOrNull()
        val code = number?.takeIf { it in 1..400 }
        when (words[0]) {
            "k" -> {
                release()
                if (code == null || keys.tap(code)) return
                val now = clock()
                keys.down(code, now, 0, false)
                keys.up(code, now, false)
            }
            "h", "l" -> {
                release()
                if (code == null) return
                held = code
                long = words[0] == "l"
                downAt = clock()
                repeats = 0
                fastest = words.getOrNull(2)?.toLongOrNull()?.coerceIn(40, SLOWEST) ?: SLOWEST
                gap = SLOWEST
                // Android starts repeating a held key by itself after 400 ms. The first repeat from here comes before that and stops it.
                nextAt = downAt + if (long) LONG else gap
                // The first step may lead out of a text box, so it is a press of its own. The repeats start after it.
                pressed = long || !keys.tap(code)
                if (pressed) keys.down(code, downAt, 0, long)
            }
            "r" -> {
                // A long press lasts as long as the finger did, even when the network brought its start and end together.
                if (held != 0 && long) {
                    val until = downAt + (number ?: 0).coerceIn(0, 1500)
                    while (clock() < until) {
                        if (clock() >= nextAt) repeat()
                        Thread.sleep((minOf(until, nextAt) - clock()).coerceAtLeast(1))
                    }
                }
                release()
            }
            "p" -> {
                release()
                val y = words.getOrNull(2)?.toIntOrNull()
                if (number != null && y != null) keys.touch(number, y)
            }
            "t" -> {
                release()
                runCatching { java.net.URLDecoder.decode(line.substring(2), "UTF-8") }.getOrNull()?.let { keys.text(it) }
            }
        }
    }

    private fun repeat() {
        if (!pressed) {
            pressed = true
            downAt = clock()
            keys.down(held, downAt, 0, false)
        } else keys.down(held, downAt, ++repeats, long)
        if (long) {
            nextAt = Long.MAX_VALUE
            return
        }
        gap = (gap * 92 / 100).coerceAtLeast(fastest)
        // After a slow app the rhythm starts again from now, with no burst to catch up.
        nextAt = maxOf(nextAt + gap, clock() + gap / 2)
    }

    private fun release(cancelled: Boolean = false) {
        if (held == 0) return
        if (pressed) keys.up(held, downAt, cancelled)
        held = 0
    }

    private companion object {
        const val LEASE = 500L
        const val LONG = 380L
        const val SLOWEST = 160L
    }
}
