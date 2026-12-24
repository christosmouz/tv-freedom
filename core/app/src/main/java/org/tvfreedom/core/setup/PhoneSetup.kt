package org.tvfreedom.core.setup

import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.core.store.InstallState
import org.tvfreedom.core.store.Installer
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.CleanupWork
import org.tvfreedom.core.tv.Trackers
import org.tvfreedom.core.tv.TvShell
import org.tvfreedom.core.ui.Looks

/**
 * Setup for a phone: what to show, and the few things a phone may ask for.
 * Each of those is named in [act] and changes only what the TV's own page for
 * it would. Names that arrive are looked up in the TV's lists and never run.
 */
object PhoneSetup {
    const val PATH = "/api/setup"

    /** How long a phone that has seen everything is kept waiting for news. */
    private const val HOLD_MS = 20_000L

    private class Facts(val at: Long, val stage: ControlStage, val status: SetupStatus, val here: Set<String>, val storeOnTv: Boolean)
    @Volatile private var facts: Facts? = null
    private var names: TvNames? = null

    private fun facts(context: Context): Facts = synchronized(this) {
        val now = SystemClock.elapsedRealtime()
        facts?.takeIf { now - it.at < 1_000 } ?: run {
            val status = readSetupStatus(context)
            val stage = controlStage(
                (status.all || TvControl.finished) && TvShell.state == TvShell.State.Ready,
                runBlocking { TvShell.listening() }, TvControl.developer(context), TvControl.debugging(context),
            )
            val here = setupApps(true).flatMap { g -> g.apps.map { it.pkg } }.filter { SetupApps.here(context, it) }.toSet()
            Facts(now, stage, status, here, SetupApps.storeOnTv(context)).also { facts = it }
        }
    }

    /** How setup is going. With [seen], the mark of what the phone already shows, this waits until there is something new. */
    fun read(context: Context, seen: String): JSONObject {
        val end = SystemClock.elapsedRealtime() + HOLD_MS
        while (true) {
            SetupSession.phoneLooked()
            val o = describe(context)
            val rev = Integer.toHexString(o.toString().hashCode())
            if (rev != seen || SystemClock.elapsedRealtime() > end) return o.put("rev", rev)
            Thread.sleep(120)
        }
    }

    private fun describe(context: Context): JSONObject {
        val host = SetupSession.host
        if (host == null || !SetupSession.forPhone) return JSONObject().put("active", false)
        val way = host.way
        val step = way.step
        val o = JSONObject().put("active", true).put("step", step.name)
            .put("index", way.questions.indexOf(step)).put("count", way.questions.size)
            .put("again", host.prefs.setUpBefore).put("trip", way.returnTo != null).put("first", way.questions.first() == step)
        when (step) {
            SetupStep.Look -> o.put("look", host.prefs.look).put("name", host.prefs.name)
                .put("looks", JSONArray(Looks.all.map { l -> JSONObject().put("id", l.id).put("name", l.name).put("colors", JSONArray(listOf(l.base, l.topLeft, l.topRight, l.bottomLeft, l.bottomRight).map(::hex))) }))
            SetupStep.Control -> o.put("control", control(context))
            SetupStep.Apps -> o.put("apps", apps(context))
            SetupStep.Privacy -> o.put("privacy", privacy(context))
            else -> Unit
        }
        return o
    }

    internal fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)

    /** The steps of taking control, for setup and for Settings on a phone. */
    internal fun control(context: Context): JSONObject {
        val f = facts(context)
        val n = names ?: TvNames(context).also { names = it }
        return JSONObject().put("stage", f.stage.name).put("asked", SetupSession.asked?.name.orEmpty())
            .put("waiting", TvControl.busy || TvShell.state == TvShell.State.Asking)
            .put("starting", TvShell.settling)
            .put("refused", TvShell.state == TvShell.State.Refused)
            .put("question", SetupSession.question.name)
            .put("on", TvControl.debugging(context))
            .put("home", f.status.isHome)
            .put("names", JSONObject().put("about", n.about).put("build", n.build).put("developer", n.developer).put("debugging", n.debugging))
    }

    private fun apps(context: Context): JSONObject {
        val f = facts(context)
        val queued = SetupApps.queue.map { it.pkg }.toSet()
        val groups = JSONArray(setupApps(f.storeOnTv).map { g ->
            JSONObject().put("title", g.title).put("apps", JSONArray(g.apps.map { a ->
                val here = a.pkg in f.here
                JSONObject().put("id", a.pkg).put("name", a.name).put("about", a.blurb).put("here", here).put("store", a.onlyInStore())
                    .put("on", here || a.pkg in queued || SetupApps.ticked(a))
                    .put("state", when (val s = Installer.states[a.pkg]) {
                        is InstallState.Downloading -> s.fraction?.let { "Downloading ${(it * 100).toInt()}%" } ?: "Starting"
                        is InstallState.Checking, is InstallState.Installing -> "Installing"
                        is InstallState.Failed -> s.reason
                        null -> if (a.pkg in queued) "Next in line" else ""
                    })
            }))
        })
        // Without control of the TV Android asks about every app, on the TV's screen.
        val asks = SetupApps.queue.isNotEmpty() && TvShell.state != TvShell.State.Ready
        return JSONObject().put("groups", groups).put("storeOnTv", f.storeOnTv)
            .put("asks", when {
                !asks -> ""
                !f.status.canInstall -> "first"
                // The question comes only once the app is downloaded and checked.
                Installer.states[SetupApps.queue.firstOrNull()?.pkg] is InstallState.Installing -> "each"
                else -> "soon"
            })
            .put("asksId", SetupApps.queue.firstOrNull()?.pkg.orEmpty())
            .put("asksFor", SetupApps.queue.firstOrNull()?.name.orEmpty())
            .put("fromStore", SetupSession.fromStore?.let { JSONObject().put("id", it.pkg).put("name", it.name) } ?: JSONObject.NULL)
    }

    private fun privacy(context: Context): JSONObject {
        val desk = CleanupWork.desk(context)
        val plan = desk.plan
        val trial = Cleanup.trial
        return JSONObject()
            .put("looking", plan == null).put("busy", desk.busy).put("problem", desk.notice?.let { "${it.title}. ${it.body}" }.orEmpty())
            .put("ready", TvShell.state == TvShell.State.Ready)
            .put("apps", JSONArray(plan?.steps.orEmpty().map { JSONObject().put("id", it.pkg).put("name", it.label).put("why", it.note) }))
            .put("off", desk.off.size).put("later", Cleanup.homeLater(context, plan).orEmpty())
            .put("trial", trial?.packages?.size ?: 0).put("minutes", trial?.let { minutesLeft(it.deadline) } ?: 0)
            .put("ads", JSONObject().put("can", Trackers.allowed(context)).put("on", Trackers.blocking(context)).put("network", Trackers.byNetwork && Trackers.current(context).host.isEmpty())
                .put("busy", Trackers.busy).put("problem", Trackers.problem.orEmpty()).put("by", Trackers.current(context).name).put("first", Trackers.first.name))
    }

    /** Does one thing on the TV. Null when it was done or is under way, or else why not. */
    fun act(context: Context, o: JSONObject): String? = runBlocking { withContext(Dispatchers.Main) { now(context, o) } }

    private fun now(context: Context, o: JSONObject): String? {
        val host = SetupSession.host ?: return "Setup is not open on the TV"
        val way = host.way
        // Meant for a page the TV has left already: the phone is told where setup is now, and nothing is skipped.
        if (o.optString("step") != way.step.name) return null
        way.lead = Lead.Phone
        val id = o.optString("id")
        when (o.optString("do")) {
            "next" -> {
                SetupSession.endStore()
                SetupSession.comeForward()
                way.next(Lead.Phone)
            }
            "back" -> {
                SetupSession.endStore()
                SetupSession.comeForward()
                way.back(Lead.Phone)
            }
            "look" -> host.prefs.updateLook(Looks.all.firstOrNull { it.id == id }?.id ?: return "There is no such look")
            "name" -> host.prefs.updateName(o.optString("name"))
            // Opens what the TV's own page would open for the step it is on.
            "control" -> {
                // Found out a moment ago, for the page the phone is on. This thread may not ask the network.
                val stage = facts?.stage ?: return "One moment"
                SetupSession.asked = stage
                SetupSession.openControl(host.context, stage)
            }
            "askAgain" -> CoroutineScope(Dispatchers.Main).launch {
                delay(400) // the phone gets its answer first
                TvControl.startOver(host.context)
            }
            "allowFirst" -> way.trip(SetupStep.Control)
            "tick" -> SetupApps.tick(setupApps(true).flatMap { it.apps }.firstOrNull { it.pkg == id } ?: return "There is no such app", o.optBoolean("on"))
            "install" -> {
                val wanted = setupApps(SetupApps.storeOnTv(context)).flatMap { it.apps }.distinctBy { it.pkg }
                    .filter { a -> !SetupApps.here(context, a.pkg) && SetupApps.queue.none { it.pkg == a.pkg } && SetupApps.ticked(a) }
                val (store, direct) = wanted.partition { it.onlyInStore() }
                if (direct.isNotEmpty()) SetupApps.install(context, direct)
                fun on() { if (way.step == SetupStep.Apps) way.next(Lead.Phone) }
                when {
                    store.isNotEmpty() && SetupApps.storeOnTv(context) -> SetupSession.getFromStore(store, ::on)
                    // Installs go on in the background, unless Android has something to ask about each.
                    direct.isEmpty() || TvShell.state == TvShell.State.Ready -> on()
                }
            }
            "passStore" -> SetupSession.passStore()
            "off" -> {
                val ids = o.optJSONArray("ids") ?: return "Nothing was chosen"
                val desk = CleanupWork.desk(context)
                // A phone can leave things out of the list setup shows. It can never add to it.
                return desk.turnOff((0 until ids.length()).map { ids.getString(it) }.toSet().intersect(desk.plan?.steps.orEmpty().map { it.pkg }.toSet()))
            }
            "keep" -> return CleanupWork.desk(context).keep()
            "putBack" -> return CleanupWork.desk(context).endTrial()
            "scan" -> CleanupWork.desk(context).again()
            "ads" -> Trackers.set(context, o.optBoolean("on"))
            else -> return "The TV does not know that"
        }
        return null
    }
}
