package org.tvfreedom.core.tv

import org.json.JSONObject

/** How a trial ended that nobody kept or stopped. */
enum class Ending { TimeUp, Restart }

class Ended(val how: Ending, /** The end by the clock on the wall. */ val at: Long, val count: Int)

/**
 * What the owner may want to know later: since when an app is off, and how the
 * last trial ended. Only for showing. What has to come back on is not decided
 * here, [CleanupEngine] keeps that itself.
 */
internal class Diary(private val tv: Tv) {
    private fun dates(): JSONObject = runCatching { JSONObject(tv.get(SINCE).orEmpty()) }.getOrDefault(JSONObject())

    /** Since when [pkg] is off. Null when that was not written down. */
    fun since(pkg: String): Long? = dates().optLong(pkg).takeIf { it > 0 }
    fun all(): Map<String, Long> = dates().let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }

    /** After every change, with what the TV said came of it, and the trial that runs now. */
    fun note(out: Outcome, trial: Trial?) {
        val dates = dates()
        out.back.forEach(dates::remove)
        val now = tv.wall()
        if (trial != null) {
            // A date set before stays until the owner keeps the app off anew.
            tv.put(LAST to "${tv.clock().boot} ${now + trial.left} ${trial.packages.size}")
        } else if (out.worked) {
            // A keep that came too late kept nothing: then the time ran out.
            out.turnedOff.forEach { dates.put(it, now) }
            if (!(out.turnedOff.isEmpty() && late())) tv.put(LAST to null)
        }
        tv.put(SINCE to dates.toString())
    }

    private fun late(): Boolean = tv.get(LAST)?.split(' ')?.getOrNull(1)?.toLongOrNull()?.let { it <= tv.wall() } == true

    /** Whether the TV went off and on before the time of the last trial was up. */
    private fun restarted(boot: String, end: Long): Boolean = tv.clock().let { boot != "${it.boot}" && tv.wall() - it.elapsed < end }

    /** At every start of the app. A restart that ended a trial is written down, because a later one would hide it. */
    fun woke() {
        val last = tv.get(LAST)?.split(' ')?.takeIf { it.size == 3 } ?: return
        if (restarted(last[0], last[1].toLongOrNull() ?: return)) tv.put(LAST to last.joinToString(" ") + " " + RESTART)
    }

    /** How the last trial ended, until [seen]. Null while one runs, and while [settled] is false: then not every app is on again yet. */
    fun ended(trial: Trial?, settled: Boolean): Ended? {
        if (trial != null || !settled) return null
        val last = (tv.get(LAST) ?: return null).split(' ').takeIf { it.size >= 3 } ?: return null
        val (boot, end, count) = last
        val at = end.toLongOrNull() ?: return null
        return Ended(if (last.getOrNull(3) == RESTART || restarted(boot, at)) Ending.Restart else Ending.TimeUp, at, count.toIntOrNull() ?: return null)
    }

    fun seen() {
        if (tv.get(LAST) != null) tv.put(LAST to null)
    }

    private companion object {
        const val SINCE = "off_since"
        const val LAST = "last_trial"
        const val RESTART = "restart"
    }
}
