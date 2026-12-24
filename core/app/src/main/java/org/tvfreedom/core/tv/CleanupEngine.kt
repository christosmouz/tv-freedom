package org.tvfreedom.core.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether a package runs, as read from the TV. [Unknown] is no answer, and never counts as on or as off. */
enum class Power { On, Off, Gone, Unknown }

/** Time that nobody can set: since the TV started, and which start that was. */
class Clock(val elapsed: Long, val boot: Int)

/** What the clean-up needs from a TV. Tests stand in for it. */
internal interface Tv {
    /** This app. */
    val me: String
    val sdk: Int

    /** True while the last command got through. */
    val linked: Boolean

    /** True when linking to the TV asks the owner nothing. */
    val quiet: Boolean

    /** Why the TV cannot be reached, as far as the app can see. */
    val debuggingOff: Boolean

    /** True when Home is known to open this app: it has shown there, and the button leads to it now. */
    val homeWorks: Boolean

    suspend fun run(command: String): TvShell.Out

    /** Links to the TV if it can. With [ask], Android may put its question to the owner. */
    suspend fun reach(ask: Boolean): Boolean
    fun power(pkg: String): Power

    /** The package that answers Home. Null when there is none. */
    fun home(): String?
    fun clock(): Clock
    fun wall(): Long
    suspend fun pause(ms: Long)

    /** Calls the guard with this [id] without the link, or takes the call back. False when Android does not let this app. */
    fun signal(id: String?): Boolean
    fun get(key: String): String?

    /** Writes all of it, or false. On disk when it returns. Null removes. */
    fun put(vararg values: Pair<String, String?>): Boolean
}

/** A change that is on trial: the TV undoes it when no time is [left], unless the owner keeps it. */
class Trial(val id: String, val pid: String, val packages: List<String>, private val time: () -> Long) {
    /** Milliseconds, below zero once the time is up. */
    val left: Long get() = time()

    /** The end by the clock on the wall, for showing. */
    val deadline: Long get() = System.currentTimeMillis() + left
}

enum class Why(val text: String) {
    OnTrial("An earlier change is still on trial. Keep it or put it back first"),
    Elsewhere("Another clean-up is still on trial, perhaps from a computer. Keep it or undo it there, or wait until it ends"),
    Earlier("An earlier clean-up is still being put back. Try again in a minute"),
    Needed("The list holds something the TV needs, so nothing was changed"),
    HomeFirst("Press Home once to see that it opens tv-freedom, then try again. Nothing was changed"),
    LinkFirst("Google\u2019s home screen can go after the next restart of this TV. Nothing was changed"),
    NoGuard("The TV could not promise to bring Google\u2019s home screen back after an uninstall, so nothing was changed"),
    NoTimer("The safety timer did not start on the TV, so nothing was changed"),
    NoAnswer("The TV could not be reached"),
    Lost("Lost contact with the TV"),
    NoHome("The TV had no home screen left"),
    HomeButton("The Home button would not have opened tv-freedom"),
    NotKept("The TV could not be told to keep them, so they go back on when the time is up. Press Keep again to keep them"),
}

/**
 * What a change came to. Every list was read back from the TV afterwards, and
 * a package is in one of them only.
 */
class Outcome(
    /** Off, as asked. */
    val turnedOff: List<String> = emptyList(),
    /** Asked to go off, and the TV left them on. */
    val refused: List<String> = emptyList(),
    /** On again. */
    val back: List<String> = emptyList(),
    /** Should be on, and are not. */
    val stillOff: List<String> = emptyList(),
    /** The TV did not say. */
    val unknown: List<String> = emptyList(),
    /** What went wrong. Null when nothing did. */
    val why: Why? = null,
    private val wasClean: Boolean = false,
) {
    val worked get() = why == null && stillOff.isEmpty() && unknown.isEmpty()

    /** For the owner. Null when it worked. */
    val problem: String?
        get() {
            val open = stillOff.size + unknown.size
            val apps = if (open == 1) "1 app" else "$open apps"
            return when {
                worked -> null
                wasClean && open > 0 -> "${why?.text}. $apps may still be off. They go back on by themselves as soon as the TV can be reached"
                wasClean -> "${why?.text}. Everything was put back"
                why == Why.NoAnswer -> "The TV could not be reached, so some apps may still be off. They go back on by themselves as soon as it can be"
                why != null -> why.text
                else -> "$apps did not come back on yet. tv-freedom tries again by itself"
            }
        }

    /** How many the TV would not turn off. Null when it did as asked. */
    val refusal: String?
        get() = when (refused.size) {
            0 -> null
            1 -> "The TV refused to turn off 1 app, so it stays on"
            else -> "The TV refused to turn off ${refused.size} apps, so they stay on"
        }
}

/** What keeps an undo from being finished. */
enum class Hold { None, DebuggingOff, NotLinked, Refused }

/**
 * Turns packages off on trial, and makes sure they come back. It holds no
 * Android class, so all of it runs in tests against a TV that drops the link,
 * lies, restarts or changes its clock.
 *
 * Three things on the TV matter: the list of every package turned off, one
 * file for each trial nobody has kept, and the timer that ends the trial. The
 * timer comes first and the file second, so a file without a timer always is a
 * trial that lost its timer, whoever started it. The computer tool keeps to
 * the same (installer/internal/debloat/apply.go).
 *
 * What has to come back on is written down in the app first ("want"), and
 * crossed off only once it was read back as on. [tend] works that list off.
 */
internal class CleanupEngine(private val tv: Tv, private val critical: (String) -> Boolean) {
    private val work = Mutex()

    var trial by mutableStateOf<Trial?>(null)
        private set

    /** Counts trials that ran out and were seen to be undone. */
    var ranOut by mutableIntStateOf(0)
        private set

    /** Set while apps that should be on again are not, and why. */
    var hold by mutableStateOf(Hold.None)
        private set

    /** Whether an uninstall brings the TV's own home screen back. Null when none is off, so there is nothing to bring back. */
    var guarded by mutableStateOf<Boolean?>(null)
        private set

    private var tries = 0
    private var othersSeen = false
    private var guardSeen = Long.MIN_VALUE
    private var marked = false

    // The trial, as kept in the app.

    /** Reads the trial from disk, and closes one that has run out and left nothing off. Needs no link. */
    fun load(): Trial? {
        val id = tv.get("trial_id")
        val pkgs = names(tv.get("trial_pkgs"))
        if (id == null) return null.also { trial = null }
        val now = tv.clock()
        if (tv.get("trial_ends") == null) {
            // Written by a version that went by the clock on the wall.
            val left = ((tv.get("trial_deadline")?.toLongOrNull() ?: 0) - tv.wall()).coerceIn(0, TRIAL_MS)
            tv.put("trial_ends" to "${now.elapsed + left}", "trial_boot" to "${now.boot}")
        }
        val ends = tv.get("trial_ends")?.toLongOrNull() ?: 0
        val boot = tv.get("trial_boot")?.toIntOrNull() ?: -1
        val t = Trial(id, tv.get("trial_pid").orEmpty(), pkgs) {
            // Another start of the TV: the timer is gone, and the time with it.
            tv.clock().let { if (it.boot == boot) ends - it.elapsed else -GRACE_MS }
        }
        if (t.left <= 0 && pkgs.all { on(it) } && tv.get(WANT) == null && forget()) {
            ranOut++
            return null
        }
        return t.also { trial = it }
    }

    private fun save(id: String, pid: String, ends: Long, boot: Int, pkgs: List<String>) = tv.put(
        "trial_id" to id, "trial_pid" to pid, "trial_ends" to "$ends", "trial_boot" to "$boot", "trial_pkgs" to pkgs.joinToString(" "),
    )

    private fun forget(): Boolean =
        tv.put("trial_id" to null, "trial_pid" to null, "trial_ends" to null, "trial_boot" to null, "trial_pkgs" to null, "trial_deadline" to null)
            .also { if (it) trial = null }

    /** On, or no longer on this TV at all. */
    private fun on(pkg: String) = tv.power(pkg).let { it == Power.On || it == Power.Gone }

    /** The state of [pkg] once it is [wanted], or what it still is after a moment. Android can take that long to tell. */
    private suspend fun settled(pkg: String, wanted: Power): Power {
        repeat(3) {
            if (tv.power(pkg) == wanted) return wanted
            tv.pause(200)
        }
        return tv.power(pkg)
    }

    // What the TV has written down.

    /** Every package turned off on this TV by tv-freedom. Null when the TV did not answer, which is not the same as none. */
    suspend fun listed(): List<String>? =
        tv.run("cat $LIST 2>/dev/null || true").takeIf { it.ok }?.let { names(it.text) }?.also { all ->
            val copy = all.joinToString(" ").ifEmpty { null }
            if (tv.get(SEEN) != copy) tv.put(SEEN to copy)
        }

    /** What tv-freedom turned off and is off now. Without the link it goes by the list as it was last read. */
    suspend fun offByUs(): List<String> =
        (listed() ?: (names(tv.get(SEEN)) + load()?.packages.orEmpty())).distinct().filter { tv.power(it) == Power.Off }

    /** Makes the list on the TV [left], and reads it back. */
    private suspend fun list(left: List<String>): Boolean {
        tv.run(if (left.isEmpty()) "rm -f $LIST" else "printf '%s\\n' ${left.joinToString(" ")} > $LIST.new && mv $LIST.new $LIST")
        return listed() == left
    }

    /** Trials on the TV nobody has kept, by id, with their packages. */
    private suspend fun open(): Map<String, List<String>>? {
        val out = tv.run("for f in $TRIAL-*; do [ -f \"\$f\" ] && echo \"\$f \$(cat \"\$f\")\"; done; true")
        if (!out.ok) return null
        return out.text.lines().map { it.trim() }.filter { it.startsWith("$TRIAL-") }
            .associate { line -> line.substringBefore(' ').removePrefix("$TRIAL-") to names(line.substringAfter(' ', "")) }
            .filterKeys { ID.matches(it) }
    }

    /** Whether a process with [id] in its command line runs. Null when the TV did not answer. */
    private suspend fun running(id: String): Boolean? {
        val out = tv.run("if grep -lq ${pattern(id)} /proc/[0-9]*/cmdline 2>/dev/null; then echo alive; else echo dead; fi")
        return when (out.text.trim().takeIf { out.ok }) { "alive" -> true; "dead" -> false; else -> null }
    }

    /** Ends a trial's claim on its packages, and reads back that it is gone. */
    private suspend fun close(id: String): Boolean {
        tv.run("rm -f $TRIAL-$id; [ \"\$(cat $TRIAL 2>/dev/null)\" = \"$id\" ] && rm -f $TRIAL; true")
        val out = tv.run("if [ -e $TRIAL-$id ] || [ \"\$(cat $TRIAL 2>/dev/null)\" = \"$id\" ]; then echo open; else echo closed; fi")
        return out.ok && out.text.trim() == "closed"
    }

    /** Ends the timer and the wait it sits in. After a restart its number can be another process, so the id is checked. */
    private suspend fun stop(id: String, pid: String) {
        if (pid.toIntOrNull() == null) return
        tv.run("grep -q ${pattern(id)} /proc/$pid/cmdline 2>/dev/null && { pkill -P $pid; kill $pid; }; true")
    }

    // Turning off.

    /** Turns packages off, on trial. When something goes wrong, everything from this run goes back on. */
    suspend fun turnOff(wanted: List<String>): Outcome = work.withLock {
        load()
        // Off already, and not by tv-freedom: it never goes on the list, so nothing here ever turns it on.
        val mine = listed()
        val pkgs = wanted.distinct().filterNot { mine != null && it !in mine && tv.power(it) == Power.Off }
        if (pkgs.isEmpty()) return Outcome()
        if (trial != null) return Outcome(why = Why.OnTrial)
        if (pkgs.any { !NAME.matches(it) || it == tv.me || critical(it) || wired(it) }) return Outcome(why = Why.Needed)
        val home = pkgs.any { it in HOMES }
        if (home && !tv.homeWorks) return Outcome(why = Why.HomeFirst)
        // Without a link that comes back after a restart there is no guard, and an uninstall would leave a black screen.
        if (home && !proven) return Outcome(why = Why.LinkFirst)
        ground(pkgs)?.let { return Outcome(why = it) }
        if (home) {
            tv.put(REST to null)
            // The way back first, then the change.
            if (!guardRuns(pkgs.filter { it in HOMES })) return Outcome(why = if (tv.linked) Why.NoGuard else Why.NoAnswer)
        }

        // The timer first. Without it nothing is changed.
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        val all = pkgs.joinToString(" ")
        val script = "sleep ${TRIAL_MS / 1000}; [ -f $TRIAL-$id ] || exit 0; " +
            "for p in $all; do ${turnOn("\$p")}; done; " +
            "for p in $all; do pm list packages -e | grep -qx package:\$p || exit 0; done; " +
            "rm -f $TRIAL-$id; [ \"\$(cat $TRIAL 2>/dev/null)\" = \"$id\" ] && rm -f $TRIAL; true"
        // Counted from before the start, so the app never thinks there is more time than there is.
        val start = tv.clock()
        val pid = tv.run("nohup sh -c '$script' >/dev/null 2>&1 & echo \$!").text.trim()
        if (pid.toIntOrNull() == null || running(id) != true) {
            if (home) guard()
            return Outcome(why = Why.NoTimer)
        }
        val armed = tv.run("echo $all > $TRIAL-$id").ok &&
            tv.run("cat $TRIAL-$id 2>/dev/null || true").let { it.ok && it.text.trim() == all } &&
            tv.run("echo $id > $TRIAL").ok
        if (!armed || !save(id, pid, start.elapsed + TRIAL_MS, start.boot, pkgs)) {
            close(id)
            stop(id, pid)
            if (home) guard()
            return Outcome(why = Why.NoTimer)
        }
        load()
        if (home) tv.put(OURS to "1")

        var why: Why? = null
        for (p in pkgs) {
            // Written down on the TV first, then done.
            if (!tv.run("echo $p >> $LIST").ok) { why = Why.Lost; break }
            tv.run("pm disable-user --user 0 $p")
            if (!tv.linked) { why = Why.Lost; break }
        }
        // What the TV says counts, not what the command said.
        val state = if (why == null) pkgs.associateWith { settled(it, Power.Off) } else emptyMap()
        val off = pkgs.filter { state[it] == Power.Off }
        val unknown = pkgs.filter { state[it] == Power.Unknown }
        if (why == null && home) why = homeProblem(off.any { it in HOMES })
        else if (why == null && off.isNotEmpty()) why = homeProblem(false)
        if (why != null) {
            val undone = putBackNow(pkgs)
            return Outcome(back = undone.back, stillOff = undone.stillOff, unknown = undone.unknown, why = why, wasClean = true)
        }
        val refused = pkgs - off.toSet() - unknown.toSet()
        if (refused.isNotEmpty()) {
            // Never went off, so neither the trial nor the list has to remember them.
            listed()?.let { list(it - refused.toSet()) }
            if (off.isEmpty() && unknown.isEmpty()) {
                if (close(id)) {
                    stop(id, pid)
                    forget()
                }
                guard()
                return Outcome(refused = refused)
            }
            save(id, pid, start.elapsed + TRIAL_MS, start.boot, off + unknown)
            load()
        }
        guard()
        return Outcome(turnedOff = off, refused = refused, unknown = unknown)
    }

    /** Makes sure no earlier trial is in the way. Says what is, or null. */
    private suspend fun ground(next: List<String>): Why? {
        val mark = tv.run("cat $TRIAL 2>/dev/null || true").takeIf { it.ok }?.text?.trim() ?: return Why.NoAnswer
        val open = open() ?: return Why.NoAnswer
        for (id in open.keys + mark) {
            if (ID.matches(id)) when (running(id)) { true -> return Why.Elsewhere; null -> return Why.NoAnswer; false -> Unit }
        }
        if (!others()) return Why.Earlier
        val want = tv.get(WANT) ?: return null
        // The owner now wants these off, whatever was still to come back before.
        val rest = (if (want == ALL) listed() ?: return Why.NoAnswer else names(want)) - next.toSet()
        if (rest.isNotEmpty()) putBackNow(rest, asked = false)
        tv.put(WANT to rest.filterNot { on(it) }.joinToString(" ").ifEmpty { null })
        return null
    }

    /** What is wrong with Home now. After a home screen went off it has to be this app, or another real one, that answers. */
    private fun homeProblem(homeOff: Boolean): Why? {
        val home = tv.home()
        return when {
            home == null || home in STAND_INS -> Why.NoHome
            // Android's own chooser. The button still leads here when this app catches it.
            homeOff && home == "android" && !tv.homeWorks -> Why.HomeButton
            else -> null
        }
    }

    // Keeping.

    /** Keeps what is on trial. Says so only when the TV has let go of the trial. */
    suspend fun keep(): Outcome = work.withLock {
        val t = load() ?: return Outcome()
        // An undo that was cut short can still be waiting to bring these back. The owner's last word counts.
        val waiting = when (val want = tv.get(WANT)) { null -> emptyList(); ALL -> listed() ?: return Outcome(why = Why.NotKept); else -> names(want) }
        if (!close(t.id)) return Outcome(stillOff = t.packages.filterNot { on(it) }, why = Why.NotKept)
        stop(t.id, t.pid)
        // The timer may have been at work in this very moment.
        tv.pause(300)
        val state = t.packages.groupBy { tv.power(it) }
        if (!tv.put(WANT to (waiting - t.packages.toSet()).joinToString(" ").ifEmpty { null }) || !forget()) return Outcome(stillOff = state[Power.Off].orEmpty(), why = Why.NotKept)
        hold = Hold.None
        return Outcome(turnedOff = state[Power.Off].orEmpty(), back = state[Power.On].orEmpty(), unknown = state[Power.Unknown].orEmpty())
    }

    // Undoing.

    /** Switches packages back on. With no list, everything tv-freedom ever turned off on this TV. */
    suspend fun putBack(packages: List<String>? = null): Outcome = work.withLock {
        load()
        putBackNow(packages)
    }

    /** [asked] writes down first what has to come back, so it is finished later if this is cut short. */
    private suspend fun putBackNow(packages: List<String>?, asked: Boolean = true): Outcome {
        val t = trial
        if (asked) {
            val before = tv.get(WANT)
            tv.put(WANT to if (packages == null || before == ALL) ALL else (names(before) + packages).distinct().joinToString(" "))
        }
        // On for good now, not only while the TV restarts.
        if (tv.get(REST) != null && (packages == null || packages.any { it in HOMES })) tv.put(REST to null)
        val listed = listed()
        val pkgs = (packages ?: (listed.orEmpty() + t?.packages.orEmpty())).distinct().filter { NAME.matches(it) }.sortedBy { it !in HOMES }
        if (listed == null) return report(pkgs, Why.NoAnswer)

        for (p in pkgs) {
            if (on(p)) continue
            tv.run(turnOn(p))
            settled(p, Power.On)
            if (!tv.linked) break
        }
        val out = report(pkgs, if (tv.linked) null else Why.NoAnswer)
        // The list on the TV keeps only what is still off.
        val left = listed.filter { it !in out.back }
        var done = list(left)
        if (t != null && t.packages.all { on(it) }) {
            if (close(t.id)) {
                stop(t.id, t.pid)
                forget()
            } else done = false
        }
        if (done && out.worked) {
            val want = tv.get(WANT)
            // Everything also covers what came on the list since it was asked for.
            val rest = if (want == ALL) (if (packages == null) emptyList() else listed.filterNot { on(it) }) else names(want).filterNot { on(it) }
            tv.put(WANT to rest.joinToString(" ").ifEmpty { null })
            if (rest.isEmpty()) hold = Hold.None
        }
        guard()
        return out
    }

    /** Where [pkgs] stand now. With the link lost, one that reads as on is still on: Android itself says so. */
    private fun report(pkgs: List<String>, why: Why?): Outcome {
        val state = pkgs.groupBy { tv.power(it) }
        val back = state[Power.On].orEmpty() + state[Power.Gone].orEmpty()
        // The whole list was asked for and could not be read: nobody knows what else is off.
        val blind = why == Why.NoAnswer && (tv.get(WANT) == ALL || back.size < pkgs.size)
        return Outcome(back = back, stillOff = state[Power.Off].orEmpty(), unknown = state[Power.Unknown].orEmpty(), why = why.takeIf { blind })
    }

    /** Google's home screen, where TVs crash without it. */
    private fun wired(pkg: String) = Cleanup.homeIsWired(pkg, tv.sdk)

    /** Ends trials that lost their timer, whoever started them. False when one is not done. */
    private suspend fun others(): Boolean {
        var all = true
        for ((id, pkgs) in open() ?: return false) {
            if (id == trial?.id) continue
            when (running(id)) { true -> continue; null -> return false; false -> Unit }
            if (putBackNow(pkgs).worked && close(id)) continue
            all = false
        }
        return all
    }

    /** The home screens this app turned off, on again before anything else, and on screen. For an app that keeps crashing. */
    suspend fun homesBack(): Boolean = work.withLock {
        load()
        tv.put(REST to null)
        rescued()
        val off = HOMES.filter { tv.power(it) == Power.Off }
        if (off.isEmpty()) return true
        if (!tv.reach(ask = true)) return false
        val ours = off.filter { it in (listed() ?: return false) }
        (ours.isNotEmpty() && putBackNow(ours).worked).also {
            if (it) tv.run(toFront(tv.me))
            rescued()
        }
    }

    // Finishing.

    /** Look again at who else started a trial, and at the guard: the link is new. */
    fun relinked() {
        othersSeen = false
        guardSeen = Long.MIN_VALUE
        marked = false
        tries = 0
    }

    // Whether the link comes back by itself.

    /** The TV has shown that after a restart it lets tv-freedom in again without asking anybody. */
    val proven get() = tv.get(PROVEN) != null

    /** It has shown the opposite: it asked again after a restart. */
    val forgets get() = tv.get(FORGETS) != null

    /** A home screen the TV came with is off, or on only until the TV has restarted. */
    val homeAway get() = tv.get(REST) != null || HOMES.any { tv.power(it) == Power.Off }

    /**
     * How the TV answered when tv-freedom connected: whether it [asked] the owner, and whether the link is [up]. Only
     * a first connection after a restart proves anything, and any question takes the proof away. A home screen that is
     * off then goes back on with the link, and stays on until the TV has proven itself again.
     */
    fun answered(asked: Boolean, up: Boolean) {
        val boot = "${tv.clock().boot}"
        val before = tv.get(LINK_BOOT)
        val again = before != null && before != boot
        val owed = tv.get(FORGOT)
        if (asked) {
            tv.put(PROVEN to null, FORGETS to if (again) "1" else tv.get(FORGETS), FORGOT to if (owed == null && homeAway) NOTE_LINK else owed)
        } else if (up && again) tv.put(PROVEN to "1", FORGETS to null, FORGOT to owed.takeIf { it == NOTE_CRASH })
        if (up) tv.put(LINK_BOOT to boot)
    }

    /**
     * This app keeps stopping at its start. Writes down that the TV's own home screen has to come on and stay on, and
     * calls the guard, which needs no link and so no question from Android. True while the guard has yet to answer.
     */
    fun distress(): Boolean {
        val id = tv.get(GUARD_ID)
        val now = tv.clock().elapsed
        val since = tv.get(CALLED)?.split(' ')?.takeIf { it.size == 2 && it[0] == id }?.get(1)?.toLongOrNull()?.takeIf { it <= now }
        tv.put(REST to null, FORGOT to NOTE_CRASH)
        if (id == null || !tv.signal(id)) return false
        if (since == null) tv.put(CALLED to "$id $now")
        return since == null || now - since < ANSWER_MS
    }

    /** The guard has answered [distress], or the link was quicker: all is on, and the owner hears why. Needs no link. */
    private fun rescued() {
        if (tv.get(FORGOT) != NOTE_CRASH || HOMES.any { tv.power(it) == Power.Off || tv.power(it) == Power.Unknown }) return
        tv.put(REST to null, FORGOT to null, NOTE to NOTE_CRASH)
        hush()
    }

    private fun hush() {
        if (tv.get(CALLED) != null && tv.signal(null)) tv.put(CALLED to null)
    }

    /** The TV forgot tv-freedom, or it kept stopping: the home screen goes on, off the list, and the owner hears why. */
    private suspend fun recall(): Boolean {
        val listed = listed() ?: return false
        val ours = HOMES.filter { it in listed || it in trial?.packages.orEmpty() }
        if (ours.isNotEmpty() && !putBackNow(ours).worked) return false
        val why = tv.get(FORGOT) ?: NOTE_LINK
        hush()
        return tv.put(FORGOT to null, REST to null, NOTE to if (ours.isEmpty()) tv.get(NOTE) else why)
    }

    /** For the computer tool: in this start of the TV the link came back by itself, or this TV asks after every one. */
    private suspend fun mark() {
        val boot = tv.clock().boot
        if (!marked) marked = tv.run(if (proven && boot > 0) "echo $boot > $LINK" else if (forgets) "echo asks > $LINK" else "rm -f $LINK").ok
    }

    // The way through a restart.

    /**
     * The TV is about to restart or switch off, which ends the guard. Its own home screen goes on for that long, so
     * that an uninstall before the link is back finds it there. Android gives this ten seconds, and writes the change
     * to disk before it stops (from version 10 on; on an older one it can be lost, and the home screen just stays off).
     */
    suspend fun goingDown(): Unit = work.withLock {
        load()
        if (!tv.linked) return
        val pending = names(tv.get(WANT))
        val seen = names(tv.get(SEEN))
        val ours = HOMES.filter { tv.power(it) == Power.Off && (it in seen || it in trial?.packages.orEmpty()) }
        if (ours.isEmpty()) return
        // What is on trial, or was to come back on anyway, stays on.
        val again = ours.filter { it !in trial?.packages.orEmpty() && it !in pending && tv.get(WANT) != ALL && tv.get(FORGOT) == null }
        val now = tv.clock()
        // Written down first: a home screen that is on without this is one the owner wants on.
        if (!tv.put(REST to if (again.isEmpty()) null else "${now.boot} ${now.elapsed} ${again.joinToString(" ")}")) return
        for (p in ours) tv.run(turnOn(p))
    }

    /** How long until the restart that [goingDown] was for is surely over. Null when there was none. */
    private fun restLeft(): Long? {
        val (boot, at) = (tv.get(REST) ?: return null).split(' ').map { it.toLongOrNull() ?: 0 }
        val now = tv.clock()
        return if (boot != now.boot.toLong() || now.elapsed < at) 0 else (at + REST_MS - now.elapsed).coerceAtLeast(0)
    }

    /** After the restart: the guard first, and only then the home screen off again, as the owner had it. */
    private suspend fun rest(): Boolean {
        val listed = listed() ?: return false
        // Taken off the list meanwhile, from a computer for example: the owner wants it on.
        val pkgs = names(tv.get(REST)).filter { it in listed && !wired(it) && tv.power(it) != Power.Gone }
        if (pkgs.isEmpty()) return tv.put(REST to null)
        if (!proven) return recall()
        if (!guardRuns(pkgs)) return false
        for (p in pkgs) if (tv.power(p) != Power.Off) {
            tv.run("pm disable-user --user 0 $p")
            settled(p, Power.Off)
        }
        if (homeProblem(true) != null) {
            // Cut short here, it is finished like any undo, and only what was read back as on is told.
            return putBackNow(pkgs).worked.also { if (it) tv.put(NOTE to NOTE_HOME) }
        }
        if (!tv.linked || pkgs.any { tv.power(it) != Power.Off }) return false
        guarded = true
        guardSeen = tv.clock().elapsed
        return tv.put(REST to null, OURS to "1", UNGUARDED to null)
    }

    /**
     * Does whatever is left to do and can be done now. Returns how long to
     * wait before the next look, or null when nothing is left to wait for.
     */
    suspend fun tend(): Long? = work.withLock {
        val t = load()
        rescued()
        val due = t != null && t.left <= -GRACE_MS
        val want = tv.get(WANT) != null
        val homeOff = HOMES.any { tv.power(it) == Power.Off }
        // The wait for a trial that still runs. The TV's own timer goes first.
        val next = t?.takeIf { !due }?.let { it.left + GRACE_MS }
        if (!homeOff) {
            guarded = null
            if (tv.get(OURS) != null) tv.put(OURS to null)
        }
        val forgot = tv.get(FORGOT) != null
        val resting = restLeft()
        val back = resting == 0L
        if (!due && !want && !forgot) hold = Hold.None
        val look = !othersSeen && (tv.quiet || tv.linked)
        val ours = homeOff && tv.get(OURS) == "1"
        // Off, and nobody has looked yet at whose doing that is. It can have been the computer tool.
        val unsure = homeOff && tv.get(OURS) == null
        val watch = (ours || unsure) && (guardSeen == Long.MIN_VALUE || guarded != true || tv.clock().elapsed - guardSeen > GUARD_LOOK_MS)
        // Other apps are off: a guard is wanted as well, and waits until there is a link that asks nobody.
        // With nothing off as far as this app knows, it still looks now and then: the computer tool uses the same list.
        val off = names(tv.get(SEEN)).isNotEmpty()
        val apps = !homeOff && (tv.quiet || tv.linked) &&
            if (guardSeen == Long.MIN_VALUE) off else tv.clock().elapsed - guardSeen > if (off) GUARD_LOOK_MS else LIST_LOOK_MS
        if (!due && !want && !forgot && !back && !watch && !look && !apps) return listOfNotNull(next, resting).minOrNull()

        if (!tv.reach(ask = due || want || forgot || back || ours)) {
            tries++
            if (ours) guarded = false
            // Everything can be on again with only the tidying left to do. That is no news for the owner, and neither is
            // a link that is not up yet right after a start.
            val owed = want && tv.get(WANT) == ALL || (names(tv.get(WANT)) + (if (due) t!!.packages else emptyList())).any { !on(it) } || homeOff && tv.get(FORGOT) != null
            // With a home screen off, every second without the guard counts.
            val urgent = ours || back
            val quick = if (urgent) 4 * QUICK_TRIES else QUICK_TRIES
            hold = if (!owed) Hold.None else if (tv.debuggingOff) Hold.DebuggingOff else if (tries > quick / 5) Hold.NotLinked else hold
            val again = if (tries < quick) (if (urgent) 2_000L else 10_000L) else if (due || want || forgot) 60_000L else 5 * 60_000L
            return if (due || want || forgot || urgent || tries < quick) minOf(again, next ?: again) else next
        }
        // First of all the way back to the TV's own home screen, before anything that takes longer. What the TV
        // answered may be news from a moment ago, so it is read again here.
        val home = if (tv.get(FORGOT) != null) recall() else {
            if (HOMES.any { tv.power(it) == Power.Off }) guard()
            restLeft() != 0L || rest()
        }
        mark()
        if (tv.get(WANT) != null) putBackNow(names(tv.get(WANT)).takeIf { tv.get(WANT) != ALL }, asked = false)
        // Again from disk: the lines above may have closed the trial.
        val still = trial
        if (due && still != null && putBackNow(still.packages).worked && trial == null) ranOut++
        othersSeen = others()
        if (Cleanup.homeIsWired(HOMES.first(), tv.sdk) && tv.power(HOMES.first()) == Power.Off && listed().orEmpty().contains(HOMES.first())) {
            putBackNow(listOf(HOMES.first()))
        }
        if (guarded != true) guard()
        if (tv.get(WANT) == null && tv.get(FORGOT) == null && (trial == null || trial!!.left > 0) && othersSeen && home) {
            tries = 0
            hold = Hold.None
            return listOfNotNull(next, restLeft(), GUARD_RETRY_MS.takeIf { guarded == false }).minOrNull()
        }
        tries++
        // A home screen that is on although it could go off again is no trouble for anyone.
        val quietly = !home && tv.get(FORGOT) == null && tv.get(WANT) == null && !due
        if (tries > 2 && !quietly) hold = if (tv.linked) Hold.Refused else Hold.NotLinked
        return (10_000L * tries).coerceAtMost(GUARD_RETRY_MS)
    }

    // The guard, see [HomeGuard].

    /**
     * Has one guard running while anything is on the TV's list, and none otherwise. A home screen that is off cannot
     * be without one, see [guarded]. For other apps it is started when it can be, and nothing is made of it if not.
     */
    private suspend fun guard() {
        val off = HOMES.filter { tv.power(it) == Power.Off }
        if (off.isEmpty()) {
            guarded = null
            tv.put(UNGUARDED to null, OURS to null)
            guardApps()
            return
        }
        val listed = listed()
        // Off, but not by tv-freedom: not ours to bring back.
        if (listed != null && off.none { it in listed }) {
            guarded = null
            tv.put(OURS to "0")
            guardApps()
            return
        }
        if (listed != null) tv.put(OURS to "1")
        guarded = listed != null && guardRuns(off.filter { it in listed })
        if (guarded == true) {
            guardSeen = tv.clock().elapsed
            tv.put(UNGUARDED to null)
            return
        }
        if (!tv.linked) return
        // The link works and still no guard stays. After a day of that, a home screen nobody can promise to bring back
        // goes back on. With the link down there is no way to turn it on, and once the link is back the guard starts.
        val now = tv.wall()
        val since = tv.get(UNGUARDED)?.toLongOrNull()?.takeIf { it <= now }
        if (since == null) tv.put(UNGUARDED to "$now")
        else if (now - since > DAY_MS && listed != null) {
            val ours = off.filter { it in listed }
            tv.put(UNGUARDED to null)
            if (switchOn(ours, listed)) {
                guarded = null
                tv.put(NOTE to NOTE_GUARD)
            }
        }
    }

    /** No home screen of ours is off. */
    private suspend fun guardApps() {
        var listed = listed() ?: return
        // On again by other means than an undo, such as the owner's in the TV's settings: from here on it is theirs.
        val on = listed.filter { it !in HOMES && it !in trial?.packages.orEmpty() && tv.power(it) == Power.On }
        if (on.isNotEmpty() && open()?.isEmpty() == true) {
            listed = listed - on.toSet()
            list(listed)
        }
        if (if (listed.isEmpty()) tv.run("rm -f ${HomeGuard.FILE}").ok else guardRuns(emptyList())) guardSeen = tv.clock().elapsed
    }

    private suspend fun switchOn(pkgs: List<String>, listed: List<String>): Boolean {
        for (p in pkgs) {
            tv.run(turnOn(p))
            settled(p, Power.On)
        }
        return pkgs.all { on(it) } && list(listed - pkgs.toSet())
    }

    private suspend fun guardRuns(homes: List<String>): Boolean {
        val now = tv.run("cat ${HomeGuard.FILE} 2>/dev/null || true")
        if (!now.ok) return false
        val id = now.text.trim()
        if (id.startsWith(HomeGuard.prefix(homes)) && ID.matches(id.removePrefix("g"))) when (running(id)) { true -> return true.also { if (tv.get(GUARD_ID) != id) tv.put(GUARD_ID to id) }; null -> return false; false -> Unit }
        // The file names the one guard that may act. An older one sees another name there, and ends.
        val new = HomeGuard.prefix(homes) + java.util.UUID.randomUUID().toString().replace("-", "").take(15)
        if (!tv.run("echo $new > ${HomeGuard.FILE}").ok) return false
        tv.run("nohup sh -c '${HomeGuard.script(new, tv.me, homes)}' >/dev/null 2>&1 & echo \$!")
        return (running(new) == true).also { if (it) tv.put(GUARD_ID to new) }
    }

    companion object {
        const val TRIAL = "/data/local/tmp/tvf-trial"
        const val LIST = "/data/local/tmp/tvf-disabled"
        const val TRIAL_MS = 10 * 60 * 1000L

        /** The TV's own timer goes first. */
        const val GRACE_MS = 5_000L
        private const val QUICK_TRIES = 30
        private const val GUARD_LOOK_MS = 60_000L
        private const val LIST_LOOK_MS = 60 * 60_000L
        private const val GUARD_RETRY_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L

        /** Packages that have to come back on, or [ALL] for everything on the TV's list. */
        const val WANT = "want_on"
        private const val ALL = "*"
        private const val UNGUARDED = "unguarded_since"

        /** The list on the TV as it was last read. */
        const val SEEN = "listed"

        /** While a home screen is off: "1" when it is on the TV's list, so tv-freedom's doing, and "0" when it is not. */
        private const val OURS = "home_ours"

        /** Set once the link has come back after a restart without a question. */
        private const val PROVEN = "link_proven"
        private const val FORGETS = "link_forgets"

        /** The start of the TV in which the link was last up. */
        private const val LINK_BOOT = "link_boot"

        /** The guard that runs, and which one was called when, see [distress]. */
        private const val GUARD_ID = "guard_id"
        private const val CALLED = "guard_called"

        /** The guard looks every 20 seconds. After this long without an answer there is none. */
        private const val ANSWER_MS = 45_000L

        /** A home screen that is off has to come back on and stay on. Holds the note that says why. */
        private const val FORGOT = "link_forgot"

        /** Home screens that are on only until the TV has restarted, after when that was: "boot elapsed packages". */
        const val REST = "home_rest"
        private const val REST_MS = 2 * 60_000L

        /** Holds the number of the TV's start in which the link came back by itself. Read by the computer tool. */
        const val LINK = "/data/local/tmp/tvf-link"

        /** Something the owner should hear about a home screen that came back by itself. */
        const val NOTE = "home_note"
        const val NOTE_GUARD = "guard"
        const val NOTE_CRASH = "crash"
        const val NOTE_LINK = "link"
        const val NOTE_HOME = "home"

        private val NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")
        private val ID = Regex("""^[0-9a-f]{8,64}$""")

        /** The home screens the catalog may turn off. Google's current one first. */
        val HOMES = listOf("com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher")

        /** Answer Home when no real home screen is left. */
        val STAND_INS = setOf("com.android.tv.settings", "com.android.settings", "com.google.android.tungsten.setupwraith")

        fun names(text: String?) = text.orEmpty().split(Regex("\\s+")).filter { NAME.matches(it) }.distinct()

        /** Finds [id] in a command line, but not the search itself, which holds only this pattern. */
        fun pattern(id: String) = "[${id.first()}]${id.drop(1)}"

        /** Back to the state a package came with. One that came switched off is switched on instead. */
        fun turnOn(p: String) = "pm default-state $p; pm list packages -e | grep -qx package:$p || pm enable $p"

        /**
         * Opens the TV's own home screen where [app] is stuck in front, or where nothing real is. Any other app in
         * front stays there: Home leads to the right place from it.
         *
         * Android never closes a home screen that stops. It starts that same one again, for ever, whatever else could
         * answer Home by then. Only another home screen that is opened ends that. It is opened by its package, so there
         * is nothing to choose, and what answers Home stays as it is.
         */
        fun toFront(app: String) = "case \"\$(dumpsys window 2>/dev/null | grep mFocusedApp)\" in " +
            "*\" $app/\"*|*.FallbackHome*|*setupwraith/*) ;; *\" u\"[0-9]*/*) false;; esac && " +
            "for p in ${HOMES.joinToString(" ")}; do pm list packages -e | grep -qx package:\$p || continue; " +
            "am start -a android.intent.action.MAIN -c android.intent.category.HOME -p \$p 2>&1 | grep -q Error || break; done; true"
    }
}
