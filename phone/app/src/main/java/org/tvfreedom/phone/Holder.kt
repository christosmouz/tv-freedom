package org.tvfreedom.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.phone.tv.Key

/**
 * Repeats a key while a finger stays on it. The phone sends each step by itself, so when the phone goes away, for
 * whatever reason, no more steps come. OK is the exception: a long press on it means something else to the TV than
 * many short ones, so it goes down once, and up when the finger lifts.
 */
class Holder(
    private val scope: CoroutineScope,
    private val press: (Key) -> Unit,
    private val down: (Key) -> Unit,
    private val up: (Key) -> Unit,
) {
    var key: Key? = null
        private set
    private var job: Job? = null

    /** From now on [key] repeats, faster and faster. [each] runs along with every step. */
    fun start(key: Key, each: () -> Unit = {}) {
        stop()
        this.key = key
        if (key == Key.OK) return down(key)
        val fastest = if (key == Key.VOLUME_UP || key == Key.VOLUME_DOWN) 110.0 else 80.0
        job = scope.launch {
            var gap = 160.0
            while (true) {
                press(key)
                each()
                delay(gap.toLong())
                gap = maxOf(fastest, gap * .92)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        if (key == Key.OK) up(Key.OK)
        key = null
    }

    companion object {
        /** A finger that stays this long is holding. */
        const val AFTER_MS = 350L
    }
}
