package org.tvfreedom.phone

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.phone.protocol.ClientIdentity
import org.tvfreedom.phone.tv.Address
import org.tvfreedom.phone.tv.Finder
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.Memory
import org.tvfreedom.phone.tv.PhoneKey
import org.tvfreedom.phone.tv.PhoneKeys
import org.tvfreedom.phone.tv.SavedTv
import org.tvfreedom.phone.tv.oneOfEach
import java.io.IOException
import java.util.concurrent.Executors

/** The app with a TV that has tv-freedom, without the page. */
class OwnTest {
    @get:org.junit.Rule val limit: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(60)

    private val main = Executors.newSingleThreadExecutor()
    private val scopes = mutableListOf<CoroutineScope>()
    private var tv = FakeOwn()
    private val stored = HashMap<String, String>()
    @Volatile private var kept: String? = null
    private val seen = object : Finder {
        @Volatile var tell: ((List<FoundTv>) -> Unit)? = null
        override fun start(onChange: (List<FoundTv>) -> Unit) { tell = onChange }
        override fun stop() { tell = null }
    }

    private fun app(): AppModel {
        val scope = CoroutineScope(main.asCoroutineDispatcher()).also { scopes += it }
        return on { AppModel(scope, Memory(stored::get, stored::set), seen, keys = PhoneKeys({ kept }, { kept = it })) { ClientIdentity.generate("x") } }
    }

    private fun <T> on(act: () -> T): T = runBlocking { withContext(main.asCoroutineDispatcher()) { act() } }
    private fun until(what: String, true_: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!true_()) { check(System.currentTimeMillis() < end) { "never happened: $what" }; Thread.sleep(5) }
    }
    @After fun end() { scopes.forEach { it.cancel() }; tv.close(); main.shutdown() }

    private fun AppModel.live() = ui.value.page.live
    private fun paired(): AppModel = app().also { app ->
        on { app.start(); app.choose(FoundTv("Living room", tv.at, own = true)); assertEquals(CodeState.Phase.TYPE, app.ui.value.code!!.phase); app.submitCode(tv.code) }
        until("the page") { app.live() }
    }

    @Test fun pairsWithSixDigitsAndOpensThePage() {
        val app = paired()
        assertEquals(Screen.PAGE, app.ui.value.screen); assertEquals("http://${tv.at}", app.ui.value.page.address)
        assertTrue(app.steersVolume); assertNotNull(on { app.pageKey() })
        // The list of TVs is not the place for a key.
        assertFalse(stored.values.any { on { app.pageKey() }!!.key in it || on { app.pageKey() }!!.half in it })
    }

    @Test fun aWrongCodeIsSaidAndCanBeTypedAgain() {
        val app = app()
        on { app.start(); app.choose(FoundTv("Living room", tv.at, own = true)); app.submitCode("000000") }
        until("told so") { app.ui.value.code?.wrong == 1 }
        assertEquals("That is not the code on the TV.", app.ui.value.code!!.message)
        on { app.submitCode("12345") }; assertEquals(CodeState.Phase.TYPE, app.ui.value.code!!.phase)
        on { app.submitCode(tv.code) }
        until("the page") { app.live() }
    }

    @Test fun anAddressTypedByHandGetsItsNameFromTheTv() {
        val app = app()
        on { app.start(); assertTrue(app.chooseAddress(tv.at)); app.submitCode(tv.code) }
        until("the page") { app.live() }
        assertEquals("Living room", app.ui.value.tv!!.name)
    }

    @Test fun openedAgainItIsThereByItselfAndGoesWithTheScreen() {
        paired().let { on { it.stop() }; assertFalse(it.live()) }
        val again = app()
        assertEquals(Screen.PAGE, again.ui.value.screen); assertFalse(again.live())
        on { again.start() }
        until("the page") { again.live() }
        on { again.stop() }
        assertFalse(again.live()); assertFalse(again.steersVolume)
    }

    @Test fun anotherDeviceAtThatAddressNeverSeesTheKey() {
        paired().let { on { it.stop() } }
        val port = tv.port
        tv.close(); tv = FakeOwn(port)
        val app = app()
        on { app.start() }
        until("told so") { app.ui.value.page.trouble == PageState.Trouble.FORGOTTEN }
        assertFalse(app.live()); assertTrue(tv.keysSeen.isEmpty())
    }

    @Test fun anOlderTvThatCannotProveItIsTakenOnlyWhereItWas() {
        paired().let { on { it.stop() } }
        tv.old = true
        val app = app()
        on { app.start() }
        until("the page") { app.live() }
        on { app.stop() }
        val other = FakeOwn().also { it.old = true }
        try {
            val now = app()
            on { now.start(); now.choose(FoundTv("Living room", other.at, own = true)) }
            until("back where it was") { now.live() }
            assertEquals("http://${tv.at}", now.ui.value.page.address); assertTrue(other.keysSeen.isEmpty())
        } finally { other.close() }
    }

    @Test fun aNewAddressIsFollowedOnceTheTvHasProvedItself() {
        val app = paired(); on { app.stop() }
        val moved = FakeOwn().also { it.words += tv.words }; val liar = FakeOwn(); val old = tv
        old.close()
        try {
            on { app.start() }
            until("looking") { seen.tell != null }
            on { seen.tell!!(listOf(FoundTv("Living room", liar.at, own = true))) }
            Thread.sleep(300); assertFalse(app.live())
            on { seen.tell?.invoke(listOf(FoundTv("Living room", moved.at, own = true))) }
            until("the page") { app.live() }
            assertEquals("http://${moved.at}", app.ui.value.page.address); assertEquals(moved.at, app.ui.value.saved.single().host); assertTrue(liar.keysSeen.isEmpty())
        } finally { moved.close(); liar.close() }
    }

    @Test fun aTvThatIsOffIsSaidAndComesBack() {
        paired().let { on { it.stop() } }
        val port = tv.port; val words = tv.words.toList()
        tv.close()
        val app = app()
        on { app.start() }
        until("told so") { app.ui.value.page.trouble == PageState.Trouble.NO_ANSWER }
        tv = FakeOwn(port).also { it.words += words }
        until("the page") { app.live() }
    }

    @Test fun aForgottenPhoneIsSentToPairAgain() {
        val app = paired()
        on { app.pageRefused() }
        assertEquals(PageState.Trouble.FORGOTTEN, app.ui.value.page.trouble)
        on { app.pairAgain(); app.submitCode(tv.code) }
        until("the page") { app.live() }
        assertEquals(1, app.ui.value.saved.size)
        Thread.sleep(100); assertEquals(1, org.json.JSONObject(kept!!).length())
    }

    @Test fun thePageHandsAPhoneOverToTheApp() {
        val app = app()
        on { app.start(); app.accept(Invitation.of("tvfremote://join?at=${tv.at}&p=${tv.pass}")!!) }
        until("the page") { app.live() }
        assertEquals("Living room", app.ui.value.tv!!.name)
        val had = tv.words.size
        on { app.accept(Invitation.of("tvfremote://join?at=${tv.at}&p=${tv.pass}")!!) }
        until("the page again") { app.live() }
        assertEquals(had, tv.words.size) // paired already
        // A pass that was used up: the code can still be typed.
        val other = FakeOwn()
        try {
            on { app.accept(Invitation.of("tvfremote://join?at=${other.at}&p=${"cd".repeat(32)}")!!) }
            until("asks for the code") { app.ui.value.code?.run { phase == CodeState.Phase.TYPE && message != null } == true }
        } finally { other.close() }
    }

    @Test fun invitationsAreReadStrictly() {
        assertEquals(Invitation("192.168.1.20:8770", null), Invitation.of("tvfremote://join?at=192.168.1.20:8770"))
        for (no in listOf(null, "", "tvfremote://join", "tvfremote://join?at=", "tvfremote://join?at=8.8.8.8:8770", "tvfremote://join?at=evil.example.com", "tvfremote://join?at=192.168.1.20:8770&p=short",
            "tvfremote://join?at=192.168.1.20@evil.com", "tvfremote://other?at=192.168.1.20", "http://join?at=192.168.1.20", "tvfremote://join?at=192.168.1.20/x")) assertNull("$no", Invitation.of(no))
    }

    @Test fun onlyAddressesAtHome() {
        for (yes in listOf("192.168.1.20", "10.0.2.2:8792", "172.16.0.1", "100.64.1.1", "127.0.0.1", "169.254.3.4", "tv", "tv.local", "living-room.lan")) assertNotNull(yes, Address.page(yes))
        for (no in listOf("8.8.8.8", "172.32.0.1", "192.169.1.1", "100.128.0.1", "example.com", "tv.local.example.com", "192.168.1", "192.168.1.020", "3232235796", "0x7f.1", "192.168.1.20:0", "192.168.1.20:x", "192.168.1.20:80:80", "a b", "", "tv@evil", "[::1]", "192.168.1.256")) assertNull(no, Address.page(no))
        assertEquals("http://192.168.1.20:8770", Address.page("192.168.1.20")); assertEquals("http://10.0.2.2", Address.page("10.0.2.2:80"))
    }

    @Test fun aTvThatIsThereBothWaysIsOne() {
        val both = listOf(FoundTv("Living room", "192.168.1.20"), FoundTv("Living room TV", "192.168.1.20", own = true), FoundTv("Bedroom", "192.168.1.21"))
        assertEquals(listOf("Bedroom" to false, "Living room TV" to true), oneOfEach(both).map { it.name to it.own })
    }

    @Test fun theSameTvPairedEarlierGoogleWayGivesWay() {
        stored["tvs"] = """[{"name":"Old name","host":"127.0.0.1","pin":"aa"},{"name":"Bedroom","host":"10.1.2.3","pin":"bb"}]"""
        val app = paired()
        assertEquals(listOf("Living room" to true, "Bedroom" to false), app.ui.value.saved.map { it.name to it.own })
    }

    @Test fun linksAndFilesFromOtherApps() {
        val app = paired()
        on { app.share(Shared.link("Look at this https://example.com/a|b now")) }
        until("opened") { tv.asked.isNotEmpty() }
        assertEquals("/api/open {\"url\":\"https://example.com/a%7Cb\"}", tv.asked.poll()!!.replace("\\/", "/"))
        until("said") { app.ui.value.note == "It is on the TV now." }
        val bytes = ByteArray(300_000) { it.toByte() }
        on { app.share(Shared.File("image/jpeg") { bytes.size.toLong() to bytes.inputStream() }) }
        until("shown") { tv.asked.isNotEmpty() }
        assertEquals("/api/show image/jpeg 300000", tv.asked.poll())
        until("over") { app.ui.value.sending == null }
        on { app.share(Shared.File("video/mp4") { throw IOException("gone") }) }
        until("said") { app.ui.value.note == "It did not reach the TV. Try again." }
        tv.refuses = "The TV has no room for that"
        on { app.share(Shared.Link("https://a.b")) }
        until("said") { app.ui.value.note == "The TV has no room for that." }
        on { app.share(Shared.link("no link here")) }
        assertTrue(app.ui.value.note!!.startsWith("There is no link"))
    }

    @Test fun sharingWithNoSuchTvSaysSo() {
        val app = app()
        on { app.start(); app.share(Shared.Link("https://a.b")) }
        until("said") { app.ui.value.note == "This needs a TV with tv-freedom. Add yours first." }
    }

    @Test fun anAppsIconOnThePhoneStartsItOnTheTv() {
        paired().let { on { it.stop() } }
        val app = app()
        val pin = app.ui.value.tv!!.pin
        on { app.startApp(pin, "com.netflix.ninja"); app.start() }
        until("started") { tv.asked.isNotEmpty() }
        assertEquals("/api/launch {\"id\":\"com.netflix.ninja\"}", tv.asked.poll())
        on { app.startApp("tvf-other", "x") }
        assertEquals("That TV is not on this phone any more.", app.ui.value.note)
    }

    @Test fun thePhonesVolumeKeysGoThroughThePageOrStraightToTheTv() {
        val app = paired()
        val pressed = mutableListOf<Key>(); var can = true
        on { app.hands = object : PageHands { override fun key(key: Key, otherwise: () -> Unit) { if (can) pressed += key else otherwise() } } }
        on { app.volumeKey(Key.VOLUME_UP); app.volumeKey(null) }
        assertEquals(listOf(Key.VOLUME_UP), pressed)
        can = false
        on { app.volumeKey(Key.VOLUME_DOWN); app.volumeKey(null) }
        until("pressed") { tv.asked.isNotEmpty() }
        assertEquals("/api/key {\"key\":\"voldown\"}", tv.asked.poll())
    }

    @Test fun forgettingATvForgetsItsKey() {
        val app = paired()
        assertTrue(kept!!.contains("tvf-"))
        on { app.forget(app.ui.value.tv!!) }
        until("forgotten") { kept == "{}" }
        assertEquals(Screen.FIND, app.ui.value.screen)
    }

    @Test fun damagedKeysAreNoKeys() {
        assertNull(PhoneKeys({ "not json" }, {})["x"]); assertNull(PhoneKeys({ """{"x":{"key":"zz","half":"1"}}""" }, {})["x"])
        val made = PhoneKey("ab".repeat(32), PhoneKey.word())
        var text = ""; PhoneKeys({ null }, { text = it }).add(made)
        assertEquals(made.key, PhoneKeys({ text }, {})[made.id]!!.key)
        assertFalse(made.key in made.id || made.half in made.id)
    }
}
