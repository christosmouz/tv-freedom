package org.tvfreedom.core.remote

import android.os.SystemClock

/**
 * One phone watching the live screen, and what is known about its link.
 *
 * Each packet has a number, and the phone keeps saying which one it got last.
 * What was sent and not yet confirmed is what sits in buffers along the way:
 * when that grows old, new frames are left out until the link has caught up,
 * so a slow link shows fewer pictures and never older ones. The same answers
 * set how many bits the film may use.
 */
internal class Viewer(val id: String, asked: Int, val film: Boolean, val hangUp: () -> Unit) {
    private class Sent(val number: Int, val at: Long)

    private val waiting = ArrayDeque<ScreenPacket>()
    private val under = ArrayDeque<Sent>() // on its way, not confirmed yet
    private var number = 0
    private var trips = ArrayDeque<Pair<Long, Long>>() // when, and how long it took
    private var heardAt = SystemClock.uptimeMillis()
    private var changedAt = heardAt
    private var asked = asked.coerceIn(160, MAX_WIDTH)
    private var small = false
    private var limit = Int.MAX_VALUE // a rate the link could not carry a while ago
    private var limitAt = 0L
    @Volatile var gone = false
    @Volatile var kbps = start()
        private set

    /** True while this phone cannot use a frame unless it is a whole one. */
    @Volatile var wantsWhole = true
        private set

    val width get() = if (small) minOf(asked, SMALL) else asked
    val silent get() = SystemClock.uptimeMillis() - heardAt > SILENCE

    private fun start() = if (width > SMALL) 2_500 else 1_200
    private fun most() = if (width > SMALL) 5_000 else 2_000

    @Synchronized
    fun wide(width: Int) {
        val w = width.coerceIn(160, MAX_WIDTH)
        if (w == asked) return
        // More room needs more bits at once; how many the link carries shows soon enough.
        if (w > asked && !small) kbps = maxOf(kbps, 2_000)
        asked = w
        kbps = minOf(kbps, most())
    }

    @Synchronized
    fun lost() {
        wantsWhole = true
    }

    @Synchronized
    fun offer(p: ScreenPacket) {
        if (p.type == ScreenPacket.PICTURE) {
            // Only the newest picture is worth sending.
            waiting.clear()
        } else if (p.whole) {
            if (behind()) return
            waiting.clear()
            wantsWhole = false
        } else {
            if (wantsWhole) return
            if (behind() || waiting.size > 8) {
                // A frame left out makes the ones after it useless, up to the next whole one.
                waiting.clear()
                wantsWhole = true
                slower(0.6)
                return
            }
        }
        waiting += p
        (this as Object).notifyAll()
    }

    /** The next packet for the phone, or a sign of life after a quiet second. Null when there is nothing to say. */
    @Synchronized
    fun next(): ByteArray? {
        val until = SystemClock.uptimeMillis() + 1_000
        while (!gone) {
            // JPEGs are large and stand alone: two on their way are enough to keep the link busy.
            val full = waiting.firstOrNull()?.type == ScreenPacket.PICTURE && under.size >= 2
            if (waiting.isNotEmpty() && !full) break
            val left = until - SystemClock.uptimeMillis()
            if (left <= 0) break
            (this as Object).wait(left)
        }
        if (gone) return null
        val now = SystemClock.uptimeMillis()
        if (waiting.isEmpty() && under.size > 4) return null
        val p = if (waiting.isEmpty() || waiting.first().type == ScreenPacket.PICTURE && under.size >= 2) ScreenPacket(ScreenPacket.STILL, 0, now, ByteArray(0)) else waiting.removeFirst()
        number = (number + 1) and 0xffff
        under += Sent(number, now)
        return ScreenPacket.pack(p.type, p.flags, number, p.time, p.body)
    }

    @Synchronized
    fun heard(n: Int) {
        val now = SystemClock.uptimeMillis()
        heardAt = now
        if (under.none { it.number == n }) return
        var sent = now
        while (true) {
            val s = under.removeFirst()
            sent = s.at
            if (s.number == n) break
        }
        (this as Object).notifyAll()
        trips += now to now - sent
        while (now - trips.first().first > 20_000) trips.removeFirst()
        val late = now - sent - best()
        if (late > 120) slower(0.75) else if (late < 60 && now - changedAt > 2_000) faster(now)
    }

    /** The quickest answer lately: what the way there and back takes when nothing is queued. */
    private fun best() = trips.minOfOrNull { it.second } ?: 200L

    private fun behind(): Boolean {
        val oldest = under.firstOrNull() ?: return false
        return SystemClock.uptimeMillis() - oldest.at > best() * 2 + 300
    }

    private fun slower(by: Double) {
        val now = SystemClock.uptimeMillis()
        if (now - changedAt < 700) return
        changedAt = now
        limit = kbps
        limitAt = now
        kbps = (kbps * by).toInt().coerceAtLeast(LEAST)
        if (kbps < 700) small = true
    }

    private fun faster(now: Long) {
        changedAt = now
        // Up to just below what was too much last time, and past it only once in a while.
        if (now - limitAt > 20_000) limit = Int.MAX_VALUE
        kbps = maxOf(kbps, minOf(kbps * 5 / 4, most(), if (limit == Int.MAX_VALUE) limit else limit * 85 / 100))
        if (small && kbps >= 1_500) small = false
    }

    private companion object {
        const val MAX_WIDTH = 1280
        const val SMALL = 640
        const val LEAST = 250
        const val SILENCE = 10_000L
    }
}
