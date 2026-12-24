package org.tvfreedom.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.phone.tv.Key
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * One finger, and what it means. The same rules and numbers as FEEL in the TV's page,
 * core/app/src/main/assets/remote/index.html, so both remotes feel alike:
 *
 * On the surface a touch anywhere is OK, one that rests holds OK down, and a swipe steps along one axis. A key acts only
 * when a finger lifts from it that stayed on it. One that travels swipes, just as it would on the surface.
 *
 * Lengths are in dp, times in milliseconds. There is one finger at a time: a second one is a palm or a mistake.
 */
class Finger(private val scope: CoroutineScope, private val out: Out, private val hand: Hand = Hand()) {
    /** Shared by all that a hand could touch at once. */
    class Hand { internal var busy = false }

    interface Out {
        fun step(key: Key)
        fun ok()
        /** The finger rests: OK stays down until [release], which always comes. */
        fun hold()
        fun release()
        /** A swipe that began on the surface, so that it can be drawn. */
        fun swiping(on: Boolean)
    }

    /** A key under the finger. */
    interface Target {
        /** The finger came down on it. */
        fun touched() {}
        fun lit(on: Boolean)
        fun act()
        /** Louder and softer act while the finger stays, over and over. */
        val repeats: Boolean get() = false
    }

    private enum class Mode { NEW, HOLD, SWIPE, REPEAT }

    private var mode: Mode? = null
    private var on: Target? = null
    private var x0 = 0f; private var y0 = 0f; private var t0 = 0L
    private var far = 0f
    private var careful = false
    private var swiped = -1_000_000L
    private var holding: Job? = null

    // Swiping
    private var side = false; private var dir = 1
    private var from = 0f; private var peak = 0f
    private var sent = 0; private var last = -1_000_000L
    private var restAt = 0f
    private var next: Job? = null
    private var rest: Job? = null
    private var again = false

    /** False when another finger is down already, and this one means nothing. */
    fun down(x: Float, y: Float, time: Long, target: Target? = null): Boolean {
        if (mode != null || hand.busy) return false
        hand.busy = true
        mode = Mode.NEW
        on = target
        x0 = x; y0 = y; t0 = time; far = 0f
        careful = time - swiped < AFTER_SWIPE
        target?.touched()
        target?.lit(true)
        holding = scope.launch {
            if (target == null) {
                delay(OK_HOLD)
                mode = Mode.HOLD
                out.hold()
            } else if (target.repeats) {
                delay(VOLUME_SURE)
                mode = Mode.REPEAT
                target.act()
                delay(VOLUME_HOLD - VOLUME_SURE)
                while (true) { target.touched(); target.act(); delay(VOLUME_AGAIN) }
            }
        }
        return true
    }

    /** [inside]: whether the finger is still over what it came down on. */
    fun move(x: Float, y: Float, time: Long, inside: Boolean = true) {
        far = max(far, hypot(x - x0, y - y0))
        when (mode) {
            Mode.SWIPE -> travel(x, y, time)
            Mode.REPEAT -> if (!inside) end(time)
            Mode.NEW -> {
                if (on != null && far >= KEY_MOVE) { on?.lit(false); holding?.cancel() }
                if (far > TAP_MOVE && on == null) holding?.cancel()
                begin(x, y, time)
            }
            else -> {}
        }
    }

    fun up(x: Float, y: Float, time: Long, inside: Boolean = true) {
        if (mode == Mode.NEW) move(x, y, time, inside) // a flick so quick that only its end was seen
        val key = on
        val clean = mode == Mode.NEW &&
            if (key != null) inside && far < (if (careful) AFTER_MOVE else KEY_MOVE) else far <= TAP_MOVE && time - t0 <= TAP_TIME
        end(time)
        if (clean) if (key != null) key.act() else out.ok()
    }

    /** The system took the finger away, or the remote left the screen. */
    fun cancel(time: Long = t0) = end(time)

    private fun end(time: Long) {
        val was = mode ?: return
        mode = null
        hand.busy = false
        listOf(holding, next, rest).forEach { it?.cancel() }
        on?.lit(false)
        if (was == Mode.HOLD) out.release()
        if (was == Mode.SWIPE) { swiped = time; if (on == null) out.swiping(false) }
        on = null
    }

    /** The first step says which way the swipe goes. It stays on that axis until the finger lifts. */
    private fun begin(x: Float, y: Float, time: Long) {
        val dx = x - x0; val dy = y - y0
        val ax = abs(dx); val ay = abs(dy); val way = max(ax, ay)
        if (way < STEP || way < CLEAR && min(ax, ay) > way * SLANT) return
        holding?.cancel()
        mode = Mode.SWIPE
        side = ax > ay
        dir = if ((if (side) dx else dy) > 0) 1 else -1
        from = if (side) x0 else y0
        restAt = if (side) x else y
        peak = 0f; sent = 0; last = -1_000_000L; again = false
        if (on == null) out.swiping(true)
        travel(x, y, time)
        rested(time)
    }

    private fun travel(x: Float, y: Float, time: Long) {
        val at = if (side) x else y
        var d = (at - from) * dir
        if (peak - d >= TURN) {
            dir = -dir
            from = at - dir * STEP
            d = STEP
            peak = d; sent = 0; again = false
            rest?.cancel()
        }
        peak = max(peak, d)
        go(time)
        if (abs(at - restAt) > REST_MOVE) { restAt = at; if (!again) rested(time) }
    }

    /** The steps the finger has earned, kept apart in time. Lifting ends it all, whatever was still to come. */
    private fun go(time: Long) {
        next?.cancel()
        if (again) return
        while (sent < min(MOST, 1 + floor((peak - STEP) / MORE).toInt())) {
            val wait = last + APART - time
            if (wait > 0) { next = scope.launch { delay(wait); next = null; go(time + wait) }; return }
            sent++; last = time
            out.step(name())
        }
    }

    /** A finger that swiped and rests repeats the step, evenly, until it lifts. */
    private fun rested(time: Long) {
        rest?.cancel()
        rest = scope.launch {
            delay(REST)
            next?.cancel()
            again = true
            while (true) { out.step(name()); delay(AGAIN) }
        }
    }

    private fun name() = if (side) (if (dir > 0) Key.RIGHT else Key.LEFT) else (if (dir > 0) Key.DOWN else Key.UP)

    private companion object {
        const val TAP_MOVE = 10f; const val TAP_TIME = 300L // a tap on the surface: the finger moves and stays no more than this
        const val OK_HOLD = 450L                            // a finger that rests in place this long holds OK down
        const val STEP = 24f                                // a swipe is one step here, however fast it is
        const val MORE = 80f; const val MOST = 4; const val APART = 120L // each further step takes this much more way, up to so many, never closer in time
        const val SLANT = .7f; const val CLEAR = 48f        // a slanted start waits until it is clear, or has gone this far
        const val TURN = 40f                                // turning round takes this much
        const val REST_MOVE = 6f; const val REST = 450L; const val AGAIN = 200L
        const val KEY_MOVE = 12f                            // a key acts when the finger lifts from it, unless it moved this far
        const val AFTER_SWIPE = 250L; const val AFTER_MOVE = 6f // right after a swipe a key wants a touch this still
        const val VOLUME_SURE = 90L; const val VOLUME_HOLD = 400L; const val VOLUME_AGAIN = 200L
    }
}
