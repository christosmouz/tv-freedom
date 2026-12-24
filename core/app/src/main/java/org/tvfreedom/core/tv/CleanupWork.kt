package org.tvfreedom.core.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.tvfreedom.core.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [Desk] asks of the clean-up. Tests stand in for it. */
internal interface CleanupOps {
    val trial: Trial?
    val clock24: Boolean

    /** Whether apps that should be on again are not yet. */
    val owing: Boolean

    suspend fun connect(): Boolean

    /** After [connect] said no: Android asked and got no yes, and whether this TV ever allowed the app. */
    fun refused(): Boolean
    fun allowedBefore(): Boolean
    suspend fun look(): CleanupPlan?
    suspend fun turnOff(plan: CleanupPlan): Outcome
    suspend fun keep(): Outcome
    suspend fun putBack(pkgs: List<String>?): Outcome

    /** The TV's own list of what tv-freedom turned off. Null when it could not be read. */
    suspend fun listed(): List<String>?
    fun accept(plan: CleanupPlan)
    fun off(pkg: String): Boolean
    val diary: Diary
    fun get(key: String): String?
    fun put(key: String, value: String?)
    fun wall(): Long
}

/**
 * The one place where a clean-up is started, kept and undone, whether the TV,
 * setup or a phone asks. One piece of work at a time, and it goes on when the
 * page that asked for it is gone. What it says was read back from the TV first.
 */
internal class Desk(private val ops: CleanupOps, private val scope: CoroutineScope) {
    var plan by mutableStateOf<CleanupPlan?>(null)
        private set

    /** What is being done, to how many apps, and how many of them the TV shows as done. */
    var doing by mutableStateOf<Doing?>(null)
        private set
    var of by mutableIntStateOf(0)
        private set
    var done by mutableIntStateOf(0)
        private set

    /** True from the moment something was asked for until the TV was read again. */
    var busy by mutableStateOf(false)
        private set

    /** What is in the way, until it was seen. */
    var notice by mutableStateOf<Notice?>(null)
        private set

    /** The result of the last change, in one line. */
    var said by mutableStateOf<String?>(null)
        private set

    /** What tv-freedom turned off, from the TV's own list. Null until the TV was looked at. */
    var ours by mutableStateOf<Set<String>?>(null)
        private set

    /** When the TV was last looked at. */
    var scannedAt by mutableStateOf(ops.get(SCANNED)?.toLongOrNull())
        private set

    private var retry: (() -> String?)? = null
    private var progress: Job? = null
    private var work: Job? = null

    /** Apps the owner left on when choosing. They are not picked again by themselves. */
    val staysOn: Set<String> get() = CleanupEngine.names(ops.get(STAYS)).toSet()

    /** What the clean-up picks by itself. */
    val picked: List<Bloat> get() = staysOn.let { s -> plan?.steps.orEmpty().filter { it.pkg !in s } }

    /** What tv-freedom turned off and is still off. What someone else turned off is not counted. */
    val off: List<Bloat> get() = ourOff(plan?.off.orEmpty(), ours)

    /** See [needsCare]. */
    val care: Boolean get() = needsCare(off.size, Cleanup.guarded, TvShell.state)

    val since: Map<String, Long> get() = ops.diary.all()

    /** How the last trial ended when nobody ended it. */
    val ended: Ended? get() = if (busy) null else ops.diary.ended(ops.trial, !ops.owing)

    suspend fun look() {
        plan = ops.look()
        // Without the link, as it was last read: what the TV came with switched off is nobody's to turn on.
        ours = (ops.listed() ?: CleanupEngine.names(ops.get(CleanupEngine.SEEN))).toSet()
        scannedAt = ops.wall().also { ops.put(SCANNED, "$it") }
    }

    /** Looks at every app on the TV once more, because the owner asked. Shown for long enough to be seen. */
    fun again() {
        if (busy) return
        plan = null
        notice = null
        said = null
        scope.launch {
            delay(900)
            look()
        }
    }

    /** Runs [block] once the TV can be reached. Without the link nothing it does would hold. */
    private fun act(what: Doing, pkgs: List<String>, again: () -> String?, block: suspend () -> Outcome): String? {
        if (busy) return BUSY
        busy = true
        doing = what
        of = pkgs.size
        done = 0
        notice = null
        said = null
        retry = again
        ops.diary.seen()
        if (what != Doing.Keep) progress = scope.launch {
            while (isActive) {
                done = pkgs.count { ops.off(it) == (what == Doing.Off) }
                delay(300)
            }
        }
        work = scope.launch {
            try {
                if (!ops.connect()) {
                    notice = noLink(what, ops.trial, ops.refused(), ops.allowedBefore(), ops.clock24)
                    return@launch
                }
                val out = block()
                look()
                notice = trouble(out, ops.trial, ops.clock24, ::name)
                if (notice == null) said = (if (what == Doing.Keep) kept(out) else said(out, ::name)).ifEmpty { null }
            } finally {
                progress?.cancel()
                progress = null
                doing = null
                busy = false
            }
        }
        return null
    }

    /** What the TV calls [pkg]. */
    fun name(pkg: String): String = plan?.run { offered + off + later + updaters }?.firstOrNull { it.pkg == pkg }?.label ?: "One app"

    /**
     * Turns [wanted] off, on trial. Null means what the clean-up picks by itself. Says why not, or null when it is under
     * way. A name that the plan does not offer stops the whole request: it can only be a mistake, or worse. With
     * [remember] what was left out stays out the next time as well.
     */
    fun turnOff(wanted: Set<String>? = null, remember: Boolean = true): String? {
        val now = plan ?: return "The TV is still looking at its apps"
        if (busy) return BUSY
        if (ops.trial != null) return "An earlier change is still on trial. Keep it or turn it on again first"
        val ids = wanted ?: picked.map { it.pkg }.toSet()
        if (ids.isEmpty()) return "Choose at least one app first"
        if (!now.offered.map { it.pkg }.containsAll(ids)) return CHANGED
        if (wanted != null && remember) ops.put(STAYS, (now.steps.map { it.pkg } - ids).joinToString(" ").ifEmpty { null })
        return act(Doing.Off, ids.toList(), { turnOff(wanted, remember) }) { ops.turnOff(now.only(ids)) }
    }

    /** Turns one of the maker's updaters off, on trial. The clean-up itself never offers them: security fixes stop with it. */
    fun turnOffUpdater(pkg: String): String? {
        val now = plan ?: return "The TV is still looking at its apps"
        if (ops.trial != null) return "An earlier change is still on trial. Keep it or turn it on again first"
        val one = now.updaters.firstOrNull { it.pkg == pkg && it.enabled } ?: return CHANGED
        return act(Doing.Off, listOf(pkg), { turnOffUpdater(pkg) }) { ops.turnOff(CleanupPlan(listOf(one), now.off, now.returned)) }
    }

    /** Waits until what was just asked for is over. [refused] is what the asking said. Null when all went well. */
    suspend fun finished(refused: String?): String? {
        if (refused != null) return refused
        work?.join()
        return notice?.let { "${it.title}. ${it.body}".trim() }
    }

    /** Keeps the running trial. [trial] is its number when a phone asks: an answer to an older one keeps nothing. */
    fun keep(trial: String? = null): String? {
        val now = ops.trial ?: return OVER
        if (trial != null && trial != now.id) return OVER
        return act(Doing.Keep, now.packages, { keep(now.id) }) { ops.keep() }
    }

    /** Ends the running trial: its apps go on again. */
    fun endTrial(trial: String? = null): String? {
        val now = ops.trial ?: return OVER
        if (trial != null && trial != now.id) return OVER
        return act(Doing.Back, now.packages, { endTrial(now.id) }) { ops.putBack(now.packages) }
    }

    /** Turns apps on again. Null means everything tv-freedom turned off. */
    fun back(pkgs: Set<String>? = null): String? {
        val off = plan?.run { off + updaters.filter { !it.enabled } }.orEmpty().map { it.pkg }
        if (pkgs != null && (pkgs.isEmpty() || !off.containsAll(pkgs))) return CHANGED
        return act(Doing.Back, pkgs?.toList() ?: off.filter { ours == null || it in ours.orEmpty() }, { back(pkgs) }) { ops.putBack(pkgs?.toList()) }
    }

    /** The owner wants what came back to stay on. */
    fun accept() {
        val now = plan ?: return
        ops.accept(now)
        scope.launch { look() }
    }

    /** Does once more what did not work. */
    fun again(notice: Notice): String? = if (this.notice?.id == notice.id) retry?.invoke() else null

    /** The owner has read it. */
    fun seen() {
        notice = null
        said = null
        ops.diary.seen()
    }

    companion object {
        const val BUSY = "The TV is still busy with the last change"
        const val CHANGED = "The TV changed in the meantime. Here is how it is now"
        const val OVER = "That trial is over. Here is how it is now"
        private const val STAYS = "stays_on"
        private const val SCANNED = "scanned_at"
    }
}

/** [Desk] for the TV this runs on. */
object CleanupWork {
    @Volatile private var made: Desk? = null

    internal fun desk(context: Context): Desk = made ?: synchronized(this) {
        made ?: Desk(Here(context.applicationContext ?: context), CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { made = it }
    }

    private class Here(private val context: Context) : CleanupOps {
        private val sp = context.getSharedPreferences("tvf_cleanup", Context.MODE_PRIVATE)
        override val trial get() = Cleanup.trial
        override val clock24 get() = Prefs.of(context).clock24
        override val owing get() = Cleanup.hold != Hold.None || sp.getString(CleanupEngine.WANT, null) != null
        override suspend fun connect() = TvShell.connect(context) == TvShell.State.Ready
        override fun refused() = TvShell.state == TvShell.State.Refused
        override fun allowedBefore() = TvShell.allowedBefore(context)

        override suspend fun look(): CleanupPlan? {
            if (TvShell.state == TvShell.State.Ready) Cleanup.settle(context)
            return withContext(Dispatchers.Default) { Cleanup.look(context) }.also { Trackers.networkFilters(context) }
        }

        override suspend fun turnOff(plan: CleanupPlan) = Cleanup.turnOff(context, plan)
        override suspend fun keep() = Cleanup.keepOff(context)
        override suspend fun putBack(pkgs: List<String>?) = Cleanup.putBack(context, pkgs)
        override suspend fun listed() = if (TvShell.state == TvShell.State.Ready) Cleanup.listed(context) else sp.getString(CleanupEngine.SEEN, null)?.let(CleanupEngine::names)
        override fun accept(plan: CleanupPlan) = Cleanup.acceptReturned(context, plan)
        override fun off(pkg: String) = Cleanup.power(context, pkg) == Power.Off
        override val diary = Cleanup.diary(context)
        override fun get(key: String): String? = sp.all[key]?.toString()
        override fun put(key: String, value: String?) = sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        override fun wall() = System.currentTimeMillis()
    }
}
