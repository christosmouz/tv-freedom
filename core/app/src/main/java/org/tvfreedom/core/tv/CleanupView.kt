package org.tvfreedom.core.tv

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/*
 * What the clean-up shows, worked out from the plan. It holds no Android class,
 * so the TV's pages and the phone's say the same and tests can check it.
 */

/** Where a side effect shows. The ids are those of the catalog. */
enum class Area(val id: String, val title: String, val may: String) {
    Buttons("buttons", "Remote buttons", "A button on the remote may stop"),
    Cast("cast", "Casting", "Your phone may no longer find this TV"),
    Voice("voice", "Voice", "Voice search or the microphone button may stop"),
    Usb("usb", "USB drives", "Files on a USB drive may no longer open"),
    Network("network", "Internet", "Some wired or USB internet adapters may stop"),
    Picture("picture", "Picture and sound", "The picture, the sound or an HDMI input may stop"),
    Screensaver("screensaver", "Screensaver", "There may be no screensaver until you pick another"),
    Apps("apps", "Apps", "An app or a sign-in may stop"),
    Home("home", "Home screen", "The TV\u2019s own home screen stops. This one stays"),
    Other("other", "Other", "Look at the app\u2019s own line first");

    companion object {
        /** A word this version does not know still means that something may stop. */
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: Other
    }
}

val Bloat.areas: List<Area> get() = affects.map(Area::of).distinct()

/** What may stop with it, in one sentence. Empty when nothing is known. */
val Bloat.effect: String get() = breaks.ifEmpty { areas.firstOrNull()?.may.orEmpty() }

/** Why an app is on the list that the clean-up picks by itself. */
enum class Kind(val category: String, val title: String, val does: String) {
    Recognition("acr", "Recognition", "Recognize what you watch"),
    Reporting("telemetry", "Reporting", "Report how you use the TV"),
    Ads("ads", "Ads", "Show ads or promotions"),
    Demos("bloat", "Shop demos", "Made for shops");

    companion object {
        fun of(b: Bloat) = entries.firstOrNull { it.category == b.category } ?: Demos
    }
}

/** One group on the page where the owner chooses. */
class Shelf(val id: String, val title: String, val mayStop: Boolean, val apps: List<Bloat>)

const val EXTRAS = "extras"

/** The two shelves: first what has no known side effect, then what may stop, by where that shows. */
fun shelves(plan: CleanupPlan): List<Shelf> {
    val quiet = Kind.entries.map { k -> Shelf(k.name.lowercase(), k.title, false, plan.steps.filter { Kind.of(it) == k }) } +
        Shelf(EXTRAS, "Extras", false, plan.optional.filter { it.affects.isEmpty() })
    val loud = plan.optional.filter { it.affects.isNotEmpty() }
    // An app with two effects sits where the first one shows, so it is counted once.
    val may = Area.entries.map { a -> Shelf(a.id, a.title, true, loud.filter { it.areas.first() == a } + if (a == Area.Home) plan.later else emptyList()) }
    return (quiet + may).filter { it.apps.isNotEmpty() }
}

fun mayStop(plan: CleanupPlan): Int = plan.optional.count { it.affects.isNotEmpty() } + plan.later.size

fun apps(n: Int) = if (n == 1) "1 app" else "$n apps"

/** That all [n] of them are on again, said the way a person would. */
fun allOn(n: Int) = when (n) {
    1 -> "The app is on again"
    2 -> "Both apps are on again"
    else -> "All $n apps are on again"
}

/** "A, B, C and 2 more". */
fun named(names: List<String>, most: Int = 3): String = when {
    names.size <= most -> names.joinToString(", ")
    else -> names.take(most).joinToString(", ") + " and ${names.size - most} more"
}

/** "A", "A and B", "A, B and C". */
fun listing(names: List<String>): String = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()

/** Something that may stop, and the apps it comes from. */
class Stops(val area: Area, val what: String, val because: List<String>)

/** What a choice comes to, for the page before anything changes. */
class Review(val ids: List<String>, val goes: List<Pair<String, List<String>>>, val stops: List<Stops>, val quiet: Int, val stays: String) {
    val count get() = ids.size

    /** What to say about the apps nothing is known for. */
    val rest: String
        get() = when {
            stops.isEmpty() -> "Nothing that is known. The ten minutes are there to make sure."
            quiet == 0 -> "The ten minutes are there to make sure."
            quiet == 1 -> "Nothing is known for the other one. The ten minutes are there to make sure."
            else -> "Nothing is known for the other $quiet. The ten minutes are there to make sure."
        }
}

/** [streaming] are the names of the big streaming apps on this TV: people want to read that theirs stays. */
fun review(plan: CleanupPlan, chosen: Set<String>, streaming: List<String> = emptyList()): Review {
    val picked = plan.offered.filter { it.pkg in chosen }
    val loud = picked.filter { it.affects.isNotEmpty() }
    val quiet = plan.steps.filter { it.pkg in chosen }
    val goes = Kind.entries.filter { it != Kind.Demos }.map { k -> k.title to quiet.filter { Kind.of(it) == k } } +
        ("Other" to picked.filter { b -> b !in quiet || Kind.of(b) == Kind.Demos })
    return Review(
        picked.map { it.pkg },
        goes.filter { it.second.isNotEmpty() }.map { (t, l) -> t to l.map { it.label } },
        loud.sortedBy { it.areas.first() }.groupBy { it.areas.first() to it.effect }.map { (k, l) -> Stops(k.first, k.second, l.map { it.label }) },
        picked.size - loud.size,
        listing(streaming.take(1) + "the keyboard" + "the TV\u2019s settings" + "this home screen").replaceFirstChar { it.uppercase() },
    )
}

/** What the owner should expect to stop during a trial of [pkgs], one sentence each. */
fun expected(plan: CleanupPlan?, pkgs: List<String>): List<String> =
    plan?.run { off + offered }.orEmpty().filter { it.pkg in pkgs }.map { it.effect }.filter { it.isNotEmpty() }.distinct()

/** What people say when something no longer works, and where in the catalog to look for it. */
enum class Symptom(val id: String, val title: String, vararg val areas: Area) {
    Casting("cast", "Casting or AirPlay", Area.Cast),
    Button("buttons", "A button on the remote", Area.Buttons),
    Voice("voice", "Voice and microphone", Area.Voice),
    Usb("usb", "USB drive", Area.Usb),
    Internet("network", "Internet", Area.Network),
    Screensaver("screensaver", "Screensaver", Area.Screensaver),
    Picture("picture", "Picture, sound or HDMI", Area.Picture),
    Else("other", "Something else", Area.Apps, Area.Home, Area.Other),
}

/** The apps that are off and known for [symptom], the likeliest first: the more it names, the vaguer it is. */
fun suspects(off: List<Bloat>, symptom: Symptom): List<Bloat> =
    off.filter { b -> b.areas.any { it in symptom.areas } }.sortedBy { b -> b.areas.indexOfFirst { it in symptom.areas } }

/** Apps that went off on the same day. */
class OffDay(val title: String, val apps: List<Bloat>)

/**
 * What is off, the latest day first. [ours] are the packages on the TV's own
 * list of what tv-freedom turned off, null when it could not be read.
 */
fun offDays(off: List<Bloat>, since: Map<String, Long>, ours: Set<String>?, title: (Long) -> String = ::longDay): List<OffDay> {
    val (dated, undated) = off.partition { it.pkg in since }
    val days = dated.sortedByDescending { since[it.pkg] }.groupBy { title(since.getValue(it.pkg)) }.map { (t, l) -> OffDay(t, l) }
    // Not on the list is only said when the list was read.
    val (known, before) = undated.partition { ours == null || it.pkg in ours }
    return days + listOf(OffDay("Date not known", known), OffDay("Off before tv-freedom", before)).filter { it.apps.isNotEmpty() }
}

/** Over a list of apps that only someone else turned off. */
const val NONE_OF_OURS = "tv-freedom turned nothing off"

/** What tv-freedom turned off, which is what "all of them" means everywhere. */
fun ourOff(off: List<Bloat>, ours: Set<String>?) = if (ours == null) off else off.filter { it.pkg in ours }

/** Whether an uninstall right now would leave apps off: the guard that turns them on again needs the link to start, and ends with debugging. */
fun needsCare(off: Int, guarded: Boolean?, link: TvShell.State) =
    off > 0 && (guarded == false || link == TvShell.State.Off || guarded == null && (link == TvShell.State.Asking || link == TvShell.State.Refused))

fun longDay(at: Long): String = SimpleDateFormat("EEEE d MMMM yyyy", Locale.ENGLISH).format(at)

/** "24 December", with the year when it is another one. */
fun shortDay(at: Long, now: Long = System.currentTimeMillis()): String {
    fun year(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.YEAR)
    return SimpleDateFormat(if (year(at) == year(now)) "d MMMM" else "d MMMM yyyy", Locale.ENGLISH).format(at)
}

fun hour(at: Long, clock24: Boolean): String = SimpleDateFormat(if (clock24) "HH:mm" else "h:mm a", Locale.ENGLISH).format(at)

/** "Checked just now", "Checked 5 min ago", "Checked today at 21:50", or the day. */
fun checked(at: Long?, now: Long, clock24: Boolean): String {
    if (at == null) return "Not checked yet"
    val minutes = (now - at) / 60_000
    return when {
        minutes < 0 || minutes >= 60 && longDay(at) != longDay(now) -> "Checked on ${shortDay(at, now)} at ${hour(at, clock24)}"
        minutes < 1 -> "Checked just now"
        minutes < 60 -> "Checked $minutes min ago"
        else -> "Checked today at ${hour(at, clock24)}"
    }
}

/** Time left of a trial, for reading from the sofa. */
fun timeLeft(left: Long): String = when {
    left <= 0 -> "Time is up"
    left < 60_000 -> "Under a minute"
    else -> "${Cleanup.minutes(left)} min"
}

/** Under the question whether everything still works, on Home and wherever else a trial shows. */
fun onTrial(n: Int) = "${apps(n)} ${if (n == 1) "is" else "are"} off, on trial. Press here to keep ${if (n == 1) "it" else "them"} off or turn ${if (n == 1) "it" else "them"} on again"

/** What a finished change comes to, in the words both screens use. [turnOn] names the app when it was only one. */
fun said(out: Outcome, name: (String) -> String): String = when {
    out.why != null -> out.problem.orEmpty()
    out.stillOff.isNotEmpty() || out.unknown.isNotEmpty() -> (out.stillOff + out.unknown).let {
        "${apps(it.size)} ${if (it.size == 1) "is" else "are"} still off. ${listing(it.map(name))} did not turn on. Restart the TV and try again"
    }
    out.refused.isNotEmpty() && out.turnedOff.isEmpty() -> "The TV kept ${listing(out.refused.map(name))} on, so nothing was changed"
    out.refused.isNotEmpty() -> "${apps(out.turnedOff.size)} ${if (out.turnedOff.size == 1) "is" else "are"} off. The TV kept ${out.refused.size} on: ${listing(out.refused.map(name))}"
    out.back.size == 1 && out.turnedOff.isEmpty() -> "${name(out.back.first())} is on again"
    out.back.isNotEmpty() && out.turnedOff.isEmpty() -> allOn(out.back.size)
    else -> ""
}

/** How a kept trial ended, from what the TV says is off now. */
internal fun kept(out: Outcome): String {
    val off = out.turnedOff.size
    val stays = if (off == 1) "1 app stays off" else "$off apps stay off"
    return when {
        off == 0 -> "The time was already up, so the apps are on again"
        out.back.isEmpty() -> stays
        else -> "$stays. ${out.back.size} are on again, because the time was up"
    }
}

/** What a button under a [Notice] does. */
enum class Way(val label: String) {
    Steps("Show me the steps"), Connect("Connect"), Ask("Ask again"), Reconnect("Connect again"), Again("Try again"),
    Look("Look at the apps"), Home("Go to Home"), WhatIsOff("See what is off"), NotNow("Not now"), Done("Done"),
    Scan("Scan again"), Choose("Choose myself")
}

/** A page for when something is in the way, or over. The same words on the TV and on the phone. */
class Notice(val id: String, val title: String, val line: String, val head: String, val body: String, vararg val ways: Way)

/** What was being tried when it went wrong. */
enum class Doing(val now: String) { Off("Turning off"), Keep("Keeping them off"), Back("Turning on") }

/** The link did not come up. [asked]: Android put its question and got no yes. [known]: the TV allowed this app before. */
internal fun noLink(doing: Doing, trial: Trial?, asked: Boolean, known: Boolean, clock24: Boolean): Notice = when {
    trial != null && doing == Doing.Keep -> notKept(trial, clock24)
    trial != null -> lost(trial, clock24)
    asked -> Notice("refused", "The TV did not get a yes", "Nothing was changed.", "Android asks on the TV",
        "Try again, tick \u201CAlways allow from this computer\u201D and choose Allow. If no question shows up, restart the TV first.", Way.Ask, Way.NotNow)
    known -> Notice("closed", "Connect to this TV", "Nothing was changed.", "You allowed this before", "Android may ask once more.", Way.Connect, Way.NotNow)
    else -> Notice("steps", "One step comes first", "Nothing was changed.", "This TV has to allow it, once",
        "Android lets no app turn others off without your yes. The next page shows the three steps, one at a time.", Way.Steps, Way.NotNow)
}

private fun lost(trial: Trial, clock24: Boolean) = Notice("lost", "The TV stopped answering", "The trial had already started, so its timer is running.",
    "Everything is set to come back at ${hour(trial.deadline, clock24)}",
    "The timer is on the TV and does not need this page. If an app is still off after that, connect again here and it is turned on.", Way.Reconnect, Way.Home)

private fun notKept(trial: Trial, clock24: Boolean) = Notice("notkept", "Not kept yet", "The TV did not answer.",
    "The trial goes on until ${hour(trial.deadline, clock24)}", "Connect and press Keep them off once more.", Way.Reconnect, Way.Home)

/** What stands in the way after a change. Null when there is nothing but good news, which is a line and not a page. */
internal fun trouble(out: Outcome, trial: Trial?, clock24: Boolean, name: (String) -> String): Notice? {
    val open = out.stillOff + out.unknown
    return when {
        out.why == Why.NotKept && trial != null -> notKept(trial, clock24)
        out.why in setOf(Why.Lost, Why.NoAnswer) && trial != null -> lost(trial, clock24)
        out.why == Why.NoTimer -> Notice("notimer", "Nothing was changed", "Every app is still on.", "The timer did not start",
            "It turns the apps on again if nobody keeps them off, so without it no app is turned off.", Way.Again, Way.Done)
        open.isNotEmpty() -> Notice("stuck", if (open.size == 1) "1 app is still off" else "${open.size} apps are still off", "tv-freedom keeps trying by itself.",
            "${listing(open.map(name))} did not turn on", "Restart the TV and try again.", Way.Again, Way.Done)
        out.why != null -> Notice("stopped", if (out.back.isEmpty()) "Nothing was changed" else "Everything is on again", "", "It did not go through", out.problem.orEmpty() + ".", Way.Done)
        else -> null
    }
}

/** The last trial, when it ended by itself. */
fun Ended.notice(clock24: Boolean): Notice {
    val on = allOn(count)
    return when (how) {
        Ending.TimeUp -> Notice("timeup", "The time ran out", "Nobody chose to keep the apps off, so nothing was kept.", on,
            "The TV did this by itself at ${hour(at, clock24)}. You can try again whenever you like.", Way.Done, Way.Again)
        Ending.Restart -> Notice("restart", "The TV restarted", "That ends the trial, so nothing was kept.", on, "You can try again whenever you like.", Way.Done, Way.Again)
    }
}

/** Nothing on the list is on. */
fun nothingLeft(checked: String, off: Int) = Notice("nothing", "Nothing to turn off", "$checked.", "None of the apps on our list are on",
    "Our list comes from what other owners found on their TVs. This TV can still have something the list does not know.",
    *(if (off > 0) arrayOf(Way.Done, Way.WhatIsOff) else arrayOf(Way.Done)))
