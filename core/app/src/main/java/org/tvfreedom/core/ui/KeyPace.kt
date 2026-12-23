package org.tvfreedom.core.ui

/**
 * Keeps a held direction button in step with the screen.
 *
 * Android sends a repeat twenty times a second whether or not the last one has
 * been drawn. On a slow TV they pile up, and the highlight runs on after the
 * button is let go. So a repeat that comes too soon, or that has been waiting,
 * is dropped. A press of its own is always kept.
 */
class KeyPace(private val everyMs: Long = 90, private val staleMs: Long = 70) {
    private var last = 0L

    /** Whether to act on a press. [repeat] is zero for the first press, [at] is when it happened. */
    fun take(repeat: Int, at: Long, now: Long): Boolean {
        if (repeat > 0 && (now - at > staleMs || now - last < everyMs)) return false
        last = now
        return true
    }
}
