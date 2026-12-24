package org.tvfreedom.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.protocol.PairingCode
import org.tvfreedom.phone.tv.AndroidTv
import org.tvfreedom.phone.tv.Can
import org.tvfreedom.phone.tv.Finder
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Link
import org.tvfreedom.phone.tv.Memory
import org.tvfreedom.phone.tv.TvApp
import java.util.concurrent.Executors

/** The whole app without its screens, against the fake TV, over real encrypted sockets. */
class AppTest {
    @get:org.junit.Rule val limit: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(60)

    private val main = Executors.newSingleThreadExecutor()
    private val scopes = mutableListOf<CoroutineScope>()
    private var tv = FakeTv()
    private val phone = ClientIdentity.generate("phone/test")
    private val stored = HashMap<String, String>()
    private var ticks = 0
    private val seen = object : Finder {
        var tell: ((List<FoundTv>) -> Unit)? = null
        override fun start(onChange: (List<FoundTv>) -> Unit) { tell = onChange }
        override fun stop() { tell = null }
    }

    private fun app(identity: ClientIdentity = phone): AppModel {
        val scope = CoroutineScope(main.asCoroutineDispatcher()).also { scopes += it }
        return on {
            AppModel(scope, Memory(stored::get, stored::set), seen, { ticks++ }, tv.pairingPort, tv.remotePort,
                AndroidTv.Timing(firstRetryMs = 50, lastRetryMs = 200, settleMs = 400, reconnectMs = 5_000)) { identity }
        }
    }

    private fun <T> on(act: () -> T): T = runBlocking { withContext(main.asCoroutineDispatcher()) { act() } }

    private fun until(what: String, true_: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!true_()) { check(System.currentTimeMillis() < end) { "never happened: $what. ${tv.complaints.toList()}" }; Thread.sleep(5) }
    }

    @After fun end() { scopes.forEach { it.cancel() }; tv.close(); main.shutdown() }

    private fun AppModel.phase() = ui.value.code?.phase
    private fun AppModel.link() = ui.value.status.link

    private fun paired(): AppModel = app().also { app ->
        on { app.start(); seen.tell!!(listOf(FoundTv("Living room", "127.0.0.1"))); app.choose(app.ui.value.found[0]) }
        until("a code") { app.phase() == CodeState.Phase.TYPE }
        on { app.submitCode(tv.nextCode().lowercase()) }
        until("connected") { app.link() == Link.READY }
        until("the TV's state") { app.ui.value.status.screenOn == true && tv.pings == tv.connections }
    }

    @Test fun findsPairsAndConnects() {
        val app = paired()
        val ui = app.ui.value
        assertEquals(Screen.REMOTE, ui.screen); assertEquals("Living room", ui.tv!!.name)
        assertEquals(setOf(Can.KEYS, Can.TEXT, Can.VOLUME, Can.POWER, Can.LAUNCH), ui.status.can)
        assertEquals("Phone remote", tv.pairingNames.poll())
        assertNull(seen.tell) // looking stops once it is found
    }

    @Test fun everyKeyArrivesOnce() {
        val app = paired()
        val codes = mapOf(Key.UP to 19, Key.DOWN to 20, Key.LEFT to 21, Key.RIGHT to 22, Key.OK to 23, Key.BACK to 4, Key.HOME to 3, Key.PLAY to 85, Key.POWER to 26)
        for ((key, code) in codes) { on { app.press(key) }; assertEquals("$code press", tv.nextKey()) }
        for ((key, how) in mapOf(Key.VOLUME_UP to 0, Key.VOLUME_DOWN to 1, Key.MUTE to 2)) { on { app.press(key) }; assertEquals("volume $how", tv.nextKey()) }
        until("muted shows") { app.ui.value.status.muted }
        Thread.sleep(150)
        assertTrue(tv.keys.isEmpty()); assertEquals(20, tv.volume); assertEquals(emptyList<String>(), tv.complaints.toList())
        assertEquals(12, ticks)
    }

    @Test fun volumeFallsBackToKeysWhenTheTvHasNoVolumeOfItsOwn() {
        tv.close(); tv = FakeTv(volumeControl = 0)
        val app = paired()
        on { app.press(Key.VOLUME_UP); app.press(Key.MUTE) }
        assertEquals("24 press", tv.nextKey()); assertEquals("164 press", tv.nextKey())
    }

    @Test fun aTvThatOffersLessShowsLess() {
        tv.close(); tv = FakeTv(features = 1 or 2 or 32)
        val app = paired()
        assertEquals(setOf(Can.KEYS, Can.VOLUME, Can.POWER), app.ui.value.status.can)
        on { app.press(Key.VOLUME_UP) }
        assertEquals("24 press", tv.nextKey()); assertEquals(emptyList<String>(), tv.complaints.toList())
    }

    @Test fun aSlipOfTheFingerKeepsTheSameCode() {
        val app = app()
        on { app.start(); app.chooseAddress("127.0.0.1") }
        until("a code") { app.phase() == CodeState.Phase.TYPE }
        val code = tv.nextCode()
        val slip = "%02X".format(code.take(2).toInt(16) xor 1) + code.drop(2)
        on { app.submitCode(slip) }
        until("told so") { app.ui.value.code?.wrong == 1 && app.phase() == CodeState.Phase.TYPE }
        assertTrue(tv.codes.isEmpty())
        on { app.submitCode(code) }
        until("connected") { app.link() == Link.READY }
        until("a name from the TV itself") { app.ui.value.tv!!.name == "Fake 55" }
    }

    @Test fun aWrongCodeGetsANewOne() {
        val app = app()
        on { app.start(); app.chooseAddress("127.0.0.1") }
        until("a code") { app.phase() == CodeState.Phase.TYPE }
        val code = tv.nextCode()
        // Wrong, but with a first half that fits, so only the TV can tell.
        val wrong = (0..0xFFFF).asSequence().map { code.take(2) + "%04X".format(it) }.first { it != code && PairingCode.secret(it, phone.certificate, tv.certificate) != null }
        on { app.submitCode(wrong) }
        val next = tv.nextCode()
        until("asked again") { app.phase() == CodeState.Phase.TYPE && app.ui.value.code!!.wrong == 1 }
        assertTrue(app.ui.value.code!!.message!!.contains("new code")); assertTrue(tv.trusted.isEmpty())
        on { app.submitCode(next) }
        until("connected") { app.link() == Link.READY }
    }

    @Test fun noTvAtThatAddress() {
        val app = app()
        tv.close()
        on { app.start(); assertFalse(app.chooseAddress("not an address!")); assertTrue(app.chooseAddress("127.0.0.1")) }
        until("told so") { app.phase() == CodeState.Phase.FAILED }
    }

    @Test fun openedAgainItConnectsByItself() {
        paired().let { first -> on { first.stop() } }
        val again = app()
        assertEquals(Screen.REMOTE, again.ui.value.screen)
        on { again.start() }
        until("connected") { again.link() == Link.READY }
        assertEquals(1, tv.trusted.size); assertTrue(tv.codes.isEmpty())
        on { again.press(Key.HOME) }
        assertEquals("3 press", tv.nextKey())
    }

    @Test fun backFromTheBackgroundItConnectsByItself() {
        val app = paired()
        repeat(3) { round ->
            on { app.stop() }
            until("off") { app.link() == Link.OFF }
            on { app.start() }
            until("connected, round $round") { app.link() == Link.READY && tv.connections == round + 2 }
        }
    }

    @Test fun aDroppedConnectionComesBackAndLatePressesDoNot() {
        val app = paired()
        tv.asleep = true
        tv.drop()
        until("noticed") { app.link() != Link.READY }
        on { app.press(Key.HOME) }
        until("said plainly") { app.link() == Link.NO_ANSWER }
        tv.asleep = false
        until("connected") { app.link() == Link.READY }
        on { app.press(Key.BACK) }
        assertEquals("4 press", tv.nextKey())
    }

    @Test fun aRefusalThatIsSometimesLostStillAsksForACode() {
        val app = paired()
        tv.trusted.clear(); tv.shaky = true
        tv.drop()
        until("told so") { app.link() == Link.PAIR_AGAIN }
    }

    @Test fun aTvThatForgotThisPhoneAsksForACode() {
        val app = paired()
        tv.trusted.clear()
        tv.drop()
        until("told so") { app.link() == Link.PAIR_AGAIN }
        on { app.pairAgain() }
        until("a code") { app.phase() == CodeState.Phase.TYPE }
        on { app.submitCode(tv.nextCode()) }
        until("connected") { app.link() == Link.READY }
        assertEquals(1, app.ui.value.saved.size)
    }

    @Test fun anotherTvAtTheSameAddressGetsNothing() {
        paired().let { first -> on { first.stop() } }
        val old = tv
        tv = FakeTv()
        tv.trusted += phone.certificate
        val app = app()
        on { app.start() }
        until("told so") { app.link() == Link.PAIR_AGAIN }
        assertTrue(tv.keys.isEmpty()); old.close()
    }

    @Test fun aNewAddressIsFollowed() {
        paired().let { first -> on { first.stop() } }
        stored["tvs"] = stored["tvs"]!!.replace("127.0.0.1", "127.0.0.2")
        // On a Mac 127.0.0.2 does not answer; elsewhere it may, which connects just as well.
        val app = app()
        on { app.start() }
        until("looking, or connected") { seen.tell != null || app.link() == Link.READY }
        on { seen.tell?.invoke(listOf(FoundTv("Living room", "127.0.0.1"))) }
        until("connected") { app.link() == Link.READY }
    }

    @Test fun holdingRepeatsAndStops() {
        val app = paired()
        on { app.hold(Key.DOWN) }
        Thread.sleep(700)
        on { app.release() }
        Thread.sleep(150)
        val steps = tv.keys.size
        assertTrue("$steps", steps in 4..9); assertTrue(tv.keys.all { it == "20 press" })
        Thread.sleep(400)
        assertEquals(steps, tv.keys.size)
    }

    @Test fun goingToTheBackgroundMidHoldStopsIt() {
        val app = paired()
        on { app.hold(Key.OK) }
        assertEquals("23 down", tv.nextKey())
        on { app.stop() }
        assertEquals("23 up", tv.nextKey())
        on { app.start() }
        until("connected") { app.link() == Link.READY }
        on { app.hold(Key.RIGHT) }
        assertEquals("22 press", tv.nextKey())
        on { app.stop() }
        Thread.sleep(100); tv.keys.clear()
        on { app.start() }
        until("connected") { app.link() == Link.READY }
        Thread.sleep(400)
        assertTrue("${tv.keys}", tv.keys.isEmpty())
    }

    @Test fun thePhonesVolumeKeys() {
        val app = paired()
        assertTrue(app.steersVolume)
        on { app.volumeKey(Key.VOLUME_UP); app.volumeKey(null) }
        assertEquals("volume 0", tv.nextKey())
        Thread.sleep(500)
        assertTrue(tv.keys.isEmpty())
        on { app.volumeKey(Key.VOLUME_DOWN) }
        Thread.sleep(900)
        on { app.volumeKey(null) }
        Thread.sleep(100)
        val steps = tv.keys.size
        assertTrue("$steps", steps in 4..8)
        Thread.sleep(400)
        assertEquals(steps, tv.keys.size)
        on { app.findAnother() }
        assertFalse(app.steersVolume)
    }

    @Test fun theKeyboardComesWhenTheTvAsksAndGoesWhenItIsDone() {
        val app = paired()
        tv.askForText("com.google.android.youtube.tv", holding = "big")
        until("keyboard") { app.ui.value.typing != null }
        assertEquals("YouTube wants text", app.ui.value.typing!!.label); assertEquals("big", app.ui.value.typing!!.text)
        for (text in listOf("big ", "big b", "big buck", "big duck", "bg duck", "bg duck γειά \uD83D\uDE00")) on { app.type(text) }
        until("the words are there") { tv.text == "bg duck γειά \uD83D\uDE00" }
        tv.changeText("from the TV")
        until("heard back") { app.ui.value.typing!!.text == "from the TV" }
        on { app.type("from the TV!") }
        until("corrected") { tv.text == "from the TV!" }
        on { app.enter() }
        until("search pressed") { tv.actionDone == 3 }
        assertNull(app.ui.value.typing)
        tv.closeBox("com.google.android.youtube.tv")
        tv.askForText("com.google.android.youtube.tv")
        until("again") { app.ui.value.typing != null }
        tv.closeBox("com.google.android.youtube.tv")
        until("gone") { app.ui.value.typing == null }
        assertEquals(emptyList<String>(), tv.complaints.toList())
    }

    @Test fun closingTheKeyboardIsRespected() {
        val app = paired()
        tv.askForText("some.app", hint = "Name")
        until("keyboard") { app.ui.value.typing?.label == "Name" }
        on { app.type("ab"); app.closeKeyboard() }
        tv.power(true); Thread.sleep(200)
        assertNull(app.ui.value.typing)
        on { app.openKeyboard() }
        assertEquals("ab", app.ui.value.typing!!.text)
        on { app.type("abc") }
        until("the words are there") { tv.text == "abc" }
    }

    @Test fun typingWithNoBoxKnown() {
        val app = paired()
        on { app.openKeyboard(); app.type("ab"); app.type("a"); app.type("ax") }
        until("typed") { tv.text == "ax" }
        on { app.press(Key.RIGHT) }
        assertEquals("", app.ui.value.typing!!.text)
        on { app.type("y") }
        until("added, nothing deleted") { tv.text == "axy" }
        on { app.enter() }
        assertEquals("22 press", tv.nextKey()); assertEquals("66 press", tv.nextKey())
    }

    private fun open(app: AppModel, id: String) = on { app.open(TvApp.known.first { it.id == id }) }

    @Test fun appsOpenAndFailuresAreSaid() {
        val app = paired()
        val netflix = "com.netflix.ninja"; val store = "com.android.vending"; val tube = "com.google.android.youtube.tv"
        tv.answer = { url, _ -> if (url == "vnd.youtube://") listOf(tube) else listOf(store, netflix) }
        open(app, tube)
        until("opened") { app.ui.value.opening == null }
        assertEquals("vnd.youtube:// -", tv.links.poll()); assertNull(app.ui.value.note)
        open(app, netflix) // the store shows for a moment on the way
        until("opened") { app.ui.value.opening == null }
        assertEquals("https://play.google.com/apps/launch?id=$netflix $store", tv.links.poll()); assertNull(app.ui.value.note)
        tv.answer = { _, _ -> listOf(store) }
        open(app, netflix)
        until("said it is missing") { app.ui.value.note?.contains("not on this TV") == true }
        // No such app and no store: the TV hangs up on both links. The remote is back by itself.
        tv.answer = { _, _ -> null }
        tv.links.clear()
        open(app, tube)
        until("said it failed") { app.ui.value.note?.contains("did not open YouTube") == true }
        assertEquals(2, tv.links.size)
        until("connected") { app.link() == Link.READY }
        on { app.press(Key.HOME) }
        assertEquals("3 press", tv.nextKey())
    }

    @Test fun vibrationCanBeTurnedOffAndStaysOff() {
        val app = paired()
        on { app.setVibrate(false); ticks = 0; app.press(Key.UP) }
        assertEquals(0, ticks)
        assertFalse(app().ui.value.vibrate)
    }

    @Test fun forgettingTheOnlyTvStartsOver() {
        val app = paired()
        on { app.forget(app.ui.value.tv!!) }
        assertEquals(Screen.FIND, app.ui.value.screen); assertTrue(app.ui.value.saved.isEmpty())
        assertEquals(Screen.FIND, app().ui.value.screen)
    }

    @Test fun leavingTheCodeScreenEndsIt() {
        val app = app()
        on { app.start(); app.chooseAddress("127.0.0.1") }
        until("a code") { app.phase() == CodeState.Phase.TYPE }
        on { assertTrue(app.back()) }
        assertEquals(Screen.FIND, app.ui.value.screen); assertTrue(seen.tell != null)
        on { assertFalse(app.back()) }
    }
}
