package org.tvfreedom.core.remote

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * Presses buttons on the TV for the phone remote.
 *
 * Android lets no ordinary app press keys in another app. The debugging
 * shell may. So this class is not run inside the app: the app starts it from
 * its debugging link with `app_process`, straight out of the app's own
 * package file, and feeds it one line per press. It stays running, which is
 * what makes a press arrive at once and not after a second.
 *
 * Lines: `k <keycode>` presses a key, `t <text>` types text (URL-encoded),
 * `q` quits. It only answers once, with "ready".
 */
class Injector {
    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val manager = Class.forName("android.hardware.input.InputManager")
            val instance = manager.getDeclaredMethod("getInstance").invoke(null)
            val inject = manager.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            fun send(event: InputEvent) {
                runCatching { inject.invoke(instance, event, 0) }
            }
            fun key(code: Int) {
                val now = SystemClock.uptimeMillis()
                for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    send(KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD))
                }
            }
            val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            println("ready")
            System.out.flush()
            val input = System.`in`.bufferedReader()
            while (true) {
                val line = input.readLine() ?: break
                when {
                    line == "q" -> break
                    line.startsWith("k ") -> line.substring(2).trim().toIntOrNull()?.let { if (it in 1..400) key(it) }
                    line.startsWith("t ") -> {
                        val text = runCatching { java.net.URLDecoder.decode(line.substring(2), "UTF-8") }.getOrNull() ?: continue
                        // One character at a time: a letter the key map does not know is skipped, the rest still arrives.
                        for (ch in text) map.getEvents(charArrayOf(ch))?.forEach { send(it) }
                    }
                }
            }
        }
    }
}
