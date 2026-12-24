package org.tvfreedom.core.remote

import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.core.tv.Bloat
import org.tvfreedom.core.tv.Cleanup
import org.tvfreedom.core.tv.Desk
import org.tvfreedom.core.tv.Kind
import org.tvfreedom.core.tv.LockPage
import org.tvfreedom.core.tv.LockRow
import org.tvfreedom.core.tv.NONE_OF_OURS
import org.tvfreedom.core.tv.Notice
import org.tvfreedom.core.tv.Symptom
import org.tvfreedom.core.tv.Trial
import org.tvfreedom.core.tv.apps
import org.tvfreedom.core.tv.areas
import org.tvfreedom.core.tv.checked
import org.tvfreedom.core.tv.effect
import org.tvfreedom.core.tv.expected
import org.tvfreedom.core.tv.hour
import org.tvfreedom.core.tv.mayStop
import org.tvfreedom.core.tv.named
import org.tvfreedom.core.tv.nothingLeft
import org.tvfreedom.core.tv.notice
import org.tvfreedom.core.tv.offDays
import org.tvfreedom.core.tv.review
import org.tvfreedom.core.tv.shelves
import org.tvfreedom.core.tv.shortDay
import org.tvfreedom.core.tv.suspects

internal fun array(of: Collection<Any?>) = JSONArray(of)
internal fun JSONObject.strings(name: String): Set<String>? = optJSONArray(name)?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }

/**
 * The clean-up for a phone: the same [Desk] as the TV's pages, written down.
 * A phone names apps the TV itself offered, or the number of the trial it
 * means. Anything else is refused by the desk.
 */
internal object PhoneCleanup {
    /** [asking] is true while Android's own question is on the TV, [later] says why Google's home screen has to wait. */
    fun state(desk: Desk, trial: Trial?, clock24: Boolean, now: Long, later: String?, asking: Boolean): JSONObject {
        val plan = desk.plan
        val picked = desk.picked
        val off = plan?.off.orEmpty()
        val ours = desk.ours
        val found = checked(desk.scannedAt, now, clock24)
        val ended = desk.ended
        val notice = desk.notice ?: ended.takeIf { trial == null }?.notice(clock24)
        val o = JSONObject()
        o.put("page", when {
            desk.busy -> "busy"
            asking -> "asking"
            notice != null -> "notice"
            trial != null -> "trial"
            plan == null -> "looking"
            plan.returned.isNotEmpty() -> "returned"
            picked.isEmpty() -> "nothing"
            else -> "found"
        })
        o.put("checked", found).put("said", desk.said.orEmpty())
        desk.doing?.let { o.put("doing", it.now).put("of", desk.of).put("done", desk.done) }
        notice?.let { o.put("notice", write(it)) }
        trial?.let { t ->
            o.put("trial", JSONObject().put("id", t.id).put("count", t.packages.size).put("at", hour(t.deadline, clock24)).put("expected", array(expected(plan, t.packages))))
        }
        if (plan == null) return o
        o.put("can", picked.size).put("extra", plan.optional.size + plan.later.size).put("mayStop", mayStop(plan))
        o.put("groups", array(Kind.entries.map { k -> k to picked.filter { Kind.of(it) == k } }.filter { it.second.isNotEmpty() }.map { (k, l) ->
            JSONObject().put("id", k.name.lowercase()).put("title", k.does).put("names", named(l.map { it.label })).put("count", l.size)
        }))
        val on = picked.map { it.pkg }.toSet()
        val waits = plan.later.map { it.pkg }.toSet()
        o.put("shelves", array(shelves(plan).map { s ->
            JSONObject().put("id", s.id).put("title", s.title).put("mayStop", s.mayStop)
                .put("apps", array(s.apps.map { write(it).put("on", it.pkg in on).put("later", if (it.pkg in waits) later.orEmpty() else "") }))
        }))
        o.put("returned", array(plan.returned.map { b -> write(b).put("since", desk.since[b.pkg]?.let { "Off since ${shortDay(it, now)}" }.orEmpty()) }))
        val mine = desk.off
        o.put("off", mine.size).put("before", NONE_OF_OURS).put("uninstall", if (desk.care) Cleanup.BEFORE_UNINSTALL else "").put("days", array(offDays(off, desk.since, ours).map { d -> JSONObject().put("title", d.title).put("apps", array(d.apps.map(::write))) }))
        o.put("symptoms", array(Symptom.entries.map { s ->
            JSONObject().put("id", s.id).put("title", s.title).put("apps", array(suspects(mine, s).map { b -> write(b).put("since", desk.since[b.pkg]?.let { "Off since ${shortDay(it, now)}." }.orEmpty()) }))
        }))
        if (picked.isEmpty()) o.put("nothing", write(nothingLeft(found, mine.size)))
        return o
    }

    private fun write(b: Bloat) = JSONObject().put("id", b.pkg).put("name", b.label).put("note", b.note).put("effect", b.effect).put("area", b.areas.firstOrNull()?.id.orEmpty())

    private fun write(n: Notice) = JSONObject().put("id", n.id).put("title", n.title).put("line", n.line).put("head", n.head).put("body", n.body)
        .put("ways", array(n.ways.map { JSONObject().put("id", it.name).put("label", it.label) }))

    /** What a choice comes to, before anything is changed. Null when the TV no longer offers one of them. */
    fun review(desk: Desk, ids: Set<String>, streaming: List<String>): JSONObject? {
        val plan = desk.plan ?: return null
        if (!plan.offered.map { it.pkg }.containsAll(ids)) return null
        val r = review(plan, ids, streaming)
        return JSONObject().put("count", r.count).put("apps", apps(r.count)).put("ids", array(r.ids)).put("rest", r.rest).put("stays", r.stays)
            .put("goes", array(r.goes.map { (t, l) -> JSONObject().put("title", t).put("names", l.joinToString(", ")) }))
            .put("stops", array(r.stops.map { s -> JSONObject().put("area", s.area.id).put("what", s.what).put("because", "Because of ${named(s.because)}") }))
    }

    /** Does one thing. Null when it is under way, or else why not. */
    fun act(desk: Desk, o: JSONObject): String? = when (o.optString("do")) {
        "try" -> o.strings("ids")?.let { desk.turnOff(it) } ?: if (o.has("ids")) null else "Nothing was chosen"
        // Apps an update of the TV switched on again. What the owner chose before stays as it is.
        "offAgain" -> desk.turnOff(desk.plan?.returned.orEmpty().map { it.pkg }.toSet(), remember = false)
        "leaveOn" -> { desk.accept(); null }
        // By its number only: an answer meant for an older trial keeps and ends nothing.
        "keep" -> desk.keep(o.optString("trial"))
        "end" -> desk.endTrial(o.optString("trial"))
        "back" -> desk.back(o.strings("ids"))
        "backAll" -> desk.back()
        "retry" -> desk.notice?.takeIf { it.id == o.optString("id") }?.let(desk::again)
        "seen" -> { desk.seen(); null }
        "scan" -> if (desk.busy) Desk.BUSY else { desk.again(); null }
        else -> UNKNOWN
    }

    const val UNKNOWN = "The TV does not know that"

    fun lock(page: LockPage?, busy: String?, note: String?, plan: Pair<List<String>, List<String>>?): JSONObject {
        val o = JSONObject().put("busy", busy.orEmpty()).put("note", note.orEmpty()).put("looking", page == null)
        if (page == null) return o
        fun write(r: LockRow) = JSONObject().put("key", r.key).put("title", r.title).put("detail", r.detail).put("status", r.status)
            .put("found", r.found.name).put("leads", r.leads.name).put("ask", r.ask.orEmpty()).put("phone", r.byPhone)
        o.put("summary", page.summary).put("top", array(page.top.map(::write)))
        o.put("parts", array(page.parts.map { p -> JSONObject().put("id", p.id).put("title", p.title).put("about", p.about).put("rows", array(p.rows.map(::write))) }))
        plan?.let { (does, risks) -> o.put("does", array(does)).put("risks", array(risks)) }
        return o
    }
}
