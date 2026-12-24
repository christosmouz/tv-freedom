package org.tvfreedom.core.remote

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dadb.AdbShellPacket
import org.tvfreedom.core.home.HomeKeyService
import org.tvfreedom.core.tv.TvShell
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The search page of YouTube on a TV. It draws its own letters, so Android
 * never hears of a text box and the phone would not offer its keyboard.
 *
 * YouTube does write to the TV's log which of its pages it opens, and takes
 * letters as if from a plugged-in keyboard. Letters it has no key for, such
 * as Greek ones, it gets all at once when the search starts. Nothing read
 * here is kept or leaves the TV.
 */
internal object TubeSearch {
    private const val TAG = "tvf-tube"
    private const val PAGES = "Navigated to https://www.youtube.com/tv"
    private val APPS = setOf("io.gh.reisxd.tizentube.cobalt", "com.google.android.youtube.tv")

    private val box = TubeBox { SystemClock.elapsedRealtime() }
    private val reading = AtomicBoolean()

    private val here get() = HomeKeyService.front in APPS

    /** The phone's keyboard is wanted. */
    val open get() = here && box.open

    /** A phone looks in. From the first time YouTube is in front, its pages are followed for as long as the link lasts. */
    fun follow() {
        if (!here || TvShell.state != TvShell.State.Ready || !reading.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "tube") {
            try {
                val log = kotlinx.coroutines.runBlocking { TvShell.open("exec logcat -v raw -s cobalt:I -e '$PAGES'") } ?: return@thread
                var rest = ""
                while (true) {
                    val p = log.read()
                    if (p is AdbShellPacket.Exit) break
                    if (p !is AdbShellPacket.StdOut) continue
                    val lines = (rest + String(p.payload)).split('\n')
                    rest = lines.last().takeLast(4_000)
                    lines.dropLast(1).forEach { if (PAGES in it) box.page(it.substringAfter(PAGES)) }
                }
            } catch (e: Exception) {
                Log.i(TAG, "no longer following: ${e.message}")
            } finally {
                box.page("")
                reading.set(false)
            }
        }
    }

    /** What a press on the phone is here: itself, or "enter" when OK starts the search. */
    fun press(key: String) = if (here) box.press(key) else key

    /** Each says whether the search page took it. */
    fun type(text: String): Boolean {
        if (!here || !box.there) return false
        box.type(text)?.let(RemoteInput::text)
        return true
    }

    fun delete(): Boolean {
        if (!here || !box.there) return false
        if (box.delete()) RemoteInput.key(67)
        return true
    }

    fun enter(context: Context): Boolean {
        val app = HomeKeyService.front
        if (app !in APPS || !box.there) return false
        val words = box.enter()
        if (words.isBlank()) return true
        // Not the page's own Search button: Enter presses whatever is highlighted, and that is seldom it.
        val address = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(words.trim(), "UTF-8").replace("+", "%20")
        return kotlinx.coroutines.runBlocking { RemoteInput.shell(context, "am start -a android.intent.action.VIEW -p $app -d '$address'") }
    }
}

/**
 * Follows where someone with a phone is in YouTube's search, from the pages
 * it opens and the phone's presses.
 *
 * The page is already there while the highlight only passes "Search" in the
 * menu, so the keyboard waits for OK or Right. Picking a suggestion opens no
 * new page, so after moving the highlight, OK counts as having picked one.
 */
internal class TubeBox(private val clock: () -> Long) {
    /** The search page is open, with its letters or with what it found. */
    @Volatile var there = false
        private set
    private var asked = false
    private var askedAt = 0L
    private var picked = false
    private var moved = false
    private var okAt = Long.MIN_VALUE / 2

    private var words = ""
    /** How many letters of [words] YouTube got as they were typed. */
    private var shown = 0

    /** An OK can also lead away from here, so it counts once no other page came up. */
    val open: Boolean @Synchronized get() = there && asked && clock() - askedAt >= SETTLE_MS

    /** YouTube opened a page: what its address ends in. */
    @Synchronized fun page(address: String) {
        val place = address.substringAfter('#', "")
        there = place == "/search" || place.startsWith("/search?")
        picked = Regex("[?&]q=[^&]").containsMatchIn(place)
        moved = false
        words = ""
        shown = 0
        asked = there && !picked && clock() - okAt < OK_MS
        askedAt = okAt
    }

    @Synchronized fun press(key: String): String {
        if (key == "ok") okAt = clock()
        if (!there) return key
        when (key) {
            "ok" -> when {
                asked && !moved && words.isNotBlank() -> return "enter"
                asked && moved -> leave()
                !asked && !picked -> ask()
            }
            "right" -> if (!asked && !picked) ask() else moved = true
            "up", "down", "left" -> moved = true
            "back" -> {
                leave()
                picked = false
            }
        }
        return key
    }

    /** Adds [text], and returns it when YouTube can get it letter by letter. */
    @Synchronized fun type(text: String): String? {
        val live = !picked && shown == words.length && text.all { it in ' '..'~' }
        words += text
        moved = false
        if (live) shown = words.length
        return text.takeIf { live && it.isNotEmpty() }
    }

    /** Takes the last letter away. True when YouTube has it too. In an empty box its delete would leave the page. */
    @Synchronized fun delete(): Boolean {
        words = words.dropLast(PhoneKeyboard.lastLetter(words))
        return (shown > words.length).also { if (it) shown = words.length }
    }

    /** The words to search for. The keyboard is done with. */
    @Synchronized fun enter(): String = words.also { leave() }

    private fun ask() {
        asked = true
        askedAt = clock()
        moved = false
    }

    private fun leave() {
        asked = false
        picked = true
        words = ""
        shown = 0
    }

    private companion object {
        const val OK_MS = 3_000L
        const val SETTLE_MS = 600L
    }
}
