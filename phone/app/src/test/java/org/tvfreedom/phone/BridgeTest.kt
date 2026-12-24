package org.tvfreedom.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.phone.web.PageBridge
import org.tvfreedom.phone.web.Recorder
import org.tvfreedom.phone.web.Way
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the page may ask of the app, and who may not. */
class BridgeTest {
    private val tv = "http://192.168.1.20:8770"
    private val done = mutableListOf<String>()
    private var open = true
    private val bridge = PageBridge(tv, { open }, object : PageBridge.App {
        override fun refused() { done += "refused" }
        override fun lost(on: Boolean) { done += "lost $on" }
        override fun tick() { done += "tick" }
        override fun say(words: String, language: String) { done += "say $words $language" }
        override fun hush() { done += "hush" }
        override fun record() { done += "record" }
        override fun heard() { done += "heard" }
        override fun tvs() { done += "tvs" }
    })
    private fun hear(text: String?, from: String? = tv, main: Boolean = true, page: String? = "$tv/") = bridge.hear(from, main, page, text)

    @Test fun theTvsOwnPageIsHeard() {
        for (what in listOf("refused", "tick", "hush", "record", "heard", "tvs")) assertTrue(what, hear("""{"do":"$what"}"""))
        assertTrue(hear("""{"do":"lost","on":true}""")); assertTrue(hear("""{"do":"say","words":" Hello ","language":"en"}"""))
        assertTrue(hear("""{"do":"tick"}""", page = "$tv/?k=1#c"))
        assertEquals(listOf("refused", "tick", "hush", "record", "heard", "tvs", "lost true", "say Hello en", "tick"), done)
    }

    @Test fun anotherOriginIsNot() {
        for (from in listOf(null, "", "null", "http://192.168.1.20", "http://192.168.1.20:80", "https://192.168.1.20:8770", "http://192.168.1.21:8770", "$tv.evil.com", "$tv/", "https://www.youtube.com", "file://"))
            assertFalse("$from", hear("""{"do":"record"}""", from = from))
        assertTrue(done.isEmpty())
    }

    @Test fun aFrameInThePageIsNot() { assertFalse(hear("""{"do":"record"}""", main = false)); assertTrue(done.isEmpty()) }

    @Test fun withNoKeyOrOffTheScreenNobodyIs() { open = false; assertFalse(hear("""{"do":"record"}""")); assertTrue(done.isEmpty()) }

    @Test fun anotherPageIsNot() {
        for (page in listOf(null, "", "about:blank", tv, "$tv/api/icon?id=x", "$tv//", "$tv/other", "http://192.168.1.21:8770/", "$tv@evil.com/", "https://evil.com/?$tv/"))
            assertFalse("$page", hear("""{"do":"record"}""", page = page))
        assertTrue(done.isEmpty())
    }

    @Test fun whatHasNoNameDoesNothing() {
        for (text in listOf(null, "", "record", "[]", "{}", """{"do":"open"}""", """{"do":"say"}""", """{"do":"say","words":"  "}""", """{"do":"record","x":"${"a".repeat(20_001)}"}""")) assertFalse("$text".take(40), hear(text))
        assertTrue(done.isEmpty())
    }

    @Test fun otherPlacesDoNotOpenInside() {
        assertEquals(Way.Stay, Way.of(tv, "$tv/", true)); assertEquals(Way.Stay, Way.of(tv, "$tv/?open=x", true))
        assertEquals(Way.AppIcon("com.netflix.ninja"), Way.of(tv, "$tv/?k=abc123&app=com.netflix.ninja", true))
        for (url in listOf("https://github.com/x", "http://192.168.1.21:8770/", "http://192.168.1.20/", "$tv.evil.com/", "http://192.168.1.20:87701/")) assertEquals(Way.Browser(url), Way.of(tv, url, true))
        for (url in listOf(null, tv, "$tv/api/icon?id=x", "file:///data/data/x", "content://x", "javascript:alert(1)", "intent://x#Intent;end", "data:text/html,x")) assertEquals("$url", Way.Nowhere, Way.of(tv, url, true))
        assertEquals(Way.Stay, Way.of(tv, "https://www.youtube.com/embed/x", false))
        for (url in listOf("https://www.youtube.com.evil.com/", "http://www.youtube.com/", "https://evil.com/")) assertEquals(Way.Nowhere, Way.of(tv, url, false))
    }

    @Test fun aRecordingIsWhatTheTvReads() {
        val quiet = ByteBuffer.allocate(3200).order(ByteOrder.LITTLE_ENDIAN).apply { repeat(1600) { putShort(if (it % 2 == 0) 1000 else -1000) } }.array()
        val wav = ByteBuffer.wrap(Recorder.wav(quiet)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(3244, wav.limit()); assertEquals("RIFF", String(wav.array(), 0, 4)); assertEquals("WAVEfmt ", String(wav.array(), 8, 8))
        assertEquals(1, wav.getShort(22).toInt()); assertEquals(16_000, wav.getInt(24)); assertEquals(16, wav.getShort(34).toInt()); assertEquals(3200, wav.getInt(40))
        assertEquals(10_000, wav.getShort(44).toInt()) // ten times louder and no more
        assertEquals(44, Recorder.wav(ByteArray(0)).size)
    }
}
