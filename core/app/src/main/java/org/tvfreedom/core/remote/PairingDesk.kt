package org.tvfreedom.core.remote

import java.security.MessageDigest

/**
 * Who may pair, and with what. Three rules, kept apart from Android so they can be tested:
 *
 *  - A code exists only while the TV shows it. It works once, and for [LIFE] at most.
 *  - Wrong codes are counted per address and for everyone together. A few and the TV shows a new one, many and pairing
 *    stops for a while.
 *  - A paired phone can ask for a pass, a long random key that pairs one more time within an hour. An iPhone keeps a page
 *    on its home screen apart from the browser, so without one it would have to be paired again.
 */
internal class PairingDesk(private val now: () -> Long, private val newCode: () -> String, private val newPass: () -> String) {
    enum class Answer { Paired, Wrong, WrongAndNew, Old, Closed, NotShown }

    /** The code on the TV's screen, or null when no page shows one. */
    @get:Synchronized var code: String? = null
        private set

    /** How often a code came up. The same number before and after something, and no code then, means none in between. */
    @get:Synchronized var shows = 0
        private set

    private var drawnAt = 0L
    private var pages = 0
    private val tries = HashMap<String, Pair<Int, Long>>()
    private val passes = HashMap<String, Long>()
    private var wrongForCode = 0
    private var wrongAll = 0
    private var wrongSince = 0L
    private var closedUntil = 0L

    private fun draw() {
        code = newCode()
        drawnAt = now()
        wrongForCode = 0
    }

    /** A page with the code on it came up. While one page takes over from another both count, so the code stays. */
    @Synchronized fun show() {
        shows++
        if (pages++ == 0 || code == null) draw()
    }

    @Synchronized fun hide() {
        pages = (pages - 1).coerceAtLeast(0)
        if (pages == 0) code = null
    }

    /** Called now and then while the code is on screen, so that the one shown is never an old one. */
    @Synchronized fun renew() {
        if (code != null && now() - drawnAt >= LIFE) draw()
    }

    @Synchronized fun pair(from: String, given: String): Answer {
        val t = now()
        if (t < closedUntil) return Answer.Closed
        tries[from]?.let { (count, since) -> if (t - since > WAIT) tries.remove(from) else if (count >= MAX_TRIES) return Answer.Closed }
        val shown = code ?: return Answer.NotShown
        if (t - drawnAt >= LIFE) {
            draw()
            return Answer.Old
        }
        if (MessageDigest.isEqual(given.toByteArray(), shown.toByteArray())) {
            tries.remove(from)
            draw()
            return Answer.Paired
        }
        tries[from] = ((tries[from]?.first ?: 0) + 1) to (tries[from]?.second ?: t)
        if (t - wrongSince > WAIT) { wrongAll = 0; wrongSince = t }
        wrongAll++
        wrongForCode++
        if (wrongAll >= MAX_WRONG) {
            // Guessing from many addresses: nobody pairs for a while, and the code they were after is gone.
            closedUntil = t + WAIT
            wrongAll = 0
            draw()
            return Answer.Closed
        }
        if (wrongForCode >= NEW_CODE_AFTER) {
            draw()
            return Answer.WrongAndNew
        }
        return Answer.Wrong
    }

    /** Only ever handed to a phone that is paired already. */
    @Synchronized fun pass(): String {
        val t = now()
        passes.values.removeAll { it < t }
        while (passes.size >= MAX_PASSES) passes.remove(passes.minBy { it.value }.key)
        return newPass().also { passes[it] = t + PASS_LIFE }
    }

    /** True once for each pass. */
    @Synchronized fun usePass(given: String): Boolean = passes.remove(given).let { it != null && it >= now() }

    @Synchronized fun forgetPasses() = passes.clear()

    companion object {
        const val LIFE = 10 * 60_000L
        const val WAIT = 10 * 60_000L
        const val PASS_LIFE = 60 * 60_000L
        const val MAX_TRIES = 6
        const val NEW_CODE_AFTER = 5
        const val MAX_WRONG = 20
        private const val MAX_PASSES = 8
    }
}
