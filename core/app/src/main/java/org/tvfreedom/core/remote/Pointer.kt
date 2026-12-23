package org.tvfreedom.core.remote

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Moves a pointer over the TV for the phone's touch pad.
 *
 * `m <dx> <dy> <wheel>` moves it and turns the wheel. `b click`, `b down` and
 * `b up` press its button, always after the moves that came before. `b show`
 * brings the pointer into view where it was, `v` puts it out of sight.
 *
 * Moves arrive from the phone in lumps, some close together and some late. Each
 * is spread evenly over the time until the next one is due, so the pointer
 * keeps going at the speed of the finger instead of darting and waiting. A
 * pressed button never outlives its finger: with no line for [LEASE] it is
 * let go. A pointer nobody moves goes out of sight after [IDLE].
 */
internal class PointerLoop(private val clock: () -> Long, private val look: (Boolean) -> Unit = {}, private val report: (ByteArray) -> Unit) {
    private val lines = LinkedBlockingQueue<String>()
    private var x = 0
    private var y = 0
    private var down = false
    private var seen = false

    /** The longest wait between lumps of late, and when what is left of them should have been carried out. */
    private var every = USUAL
    private var lumpAt = 0L
    private var due = 0L

    fun add(line: String) = lines.put(line)

    /** Stops the pointer where it was going and returns when it stands still. */
    fun settle() {
        val still = CountDownLatch(1)
        settling = still
        lines.put("b")
        still.await(200, TimeUnit.MILLISECONDS)
    }
    @Volatile private var settling: CountDownLatch? = null

    fun run() {
        var heard = clock()
        var next = heard
        while (true) {
            val moving = x != 0 || y != 0
            val line = when {
                moving -> lines.poll((next - clock()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                down -> lines.poll((heard + LEASE - clock()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                seen -> lines.poll((heard + IDLE - clock()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                else -> lines.take()
            }
            if (line == "q") return button(false)
            if (line != null) {
                heard = clock()
                if (!moving) next = heard
                carryOut(line)
            } else if (down && clock() - heard >= LEASE) button(false)
            else if (!moving && !down && clock() - heard >= IDLE) see(false)
            val now = clock()
            if ((x != 0 || y != 0) && now >= next) {
                val steps = ((due - now) / STEP + 1).coerceAtLeast(1).toInt()
                move(part(x, steps), part(y, steps))
                // On a steady beat. After a hold-up it starts again from now.
                next = maxOf(next + STEP, now + STEP / 2)
            }
        }
    }

    private fun carryOut(line: String) {
        val words = line.split(' ')
        fun number(i: Int) = words.getOrNull(i)?.toIntOrNull()?.coerceIn(-FAR, FAR) ?: 0
        when (words[0]) {
            "v" -> if (!down) see(false)
            "m" -> {
                see(true)
                x += number(1)
                y += number(2)
                val now = clock()
                val gap = now - lumpAt
                lumpAt = now
                // The longest wait of late is what has to be bridged. It is forgotten little by little as the network gets better.
                every = maxOf(if (gap > PAUSE) USUAL else gap.toFloat().coerceAtMost(LONGEST), every * 0.985f, SHORTEST)
                due = now + (every * 1.4f).toLong()
                val wheel = number(3).coerceIn(-10, 10)
                if (wheel != 0) send(0, 0, wheel)
            }
            "b" -> {
                while (x != 0 || y != 0) move(x.coerceIn(-MOST, MOST), y.coerceIn(-MOST, MOST))
                if (words.size > 1) see(true)
                when (words.getOrNull(1)) {
                    // Android itself hides a pointer that stood still for long, until it moves.
                    "show" -> if (!down) { send(1, 0, 0); send(-1, 0, 0) }
                    "down" -> button(true)
                    "up" -> button(false)
                    "click" -> {
                        button(true)
                        Thread.sleep(40)
                        button(false)
                    }
                    null -> settling?.countDown()
                }
            }
        }
    }

    /** An even share of what is left to go. */
    private fun part(rest: Int, steps: Int): Int = (rest.toFloat() / steps).roundToInt().coerceIn(-MOST, MOST)

    private fun see(on: Boolean) {
        if (seen == on) return
        seen = on
        look(on)
    }

    private fun move(dx: Int, dy: Int) {
        x -= dx
        y -= dy
        send(dx, dy, 0)
    }

    private fun button(pressed: Boolean) {
        if (down == pressed) return
        down = pressed
        send(0, 0, 0)
    }

    private fun send(dx: Int, dy: Int, wheel: Int) = report(byteArrayOf(if (down) 1 else 0, dx.toByte(), dy.toByte(), wheel.toByte()))

    private companion object {
        const val LEASE = 800L
        const val IDLE = 4_000L
        const val USUAL = 24f
        const val SHORTEST = 16f
        const val LONGEST = 80f
        const val PAUSE = 160L
        const val STEP = 8L
        const val MOST = 127
        const val FAR = 4000
    }
}
