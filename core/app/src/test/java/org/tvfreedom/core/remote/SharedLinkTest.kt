package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLinkTest {
    private fun link(text: String) = RemoteServer.sharedLink(text)

    @Test fun `a plain link keeps all of its address`() =
        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ&t=10s", link("https://www.youtube.com/watch?v=aqz-KE-bpKQ&t=10s"))

    @Test fun `an encoded link is decoded`() = assertEquals("https://youtu.be/aqz-KE-bpKQ?si=x", link("https%3A%2F%2Fyoutu.be%2Faqz-KE-bpKQ%3Fsi%3Dx"))

    @Test fun `the link is found after a title`() = assertEquals("https://example.org/a", link("Look%20at%20this%0Ahttps://example.org/a"))

    @Test fun `nothing but a web link gets through`() {
        assertNull(link("file:///sdcard/x"))
        assertNull(link("hello"))
        assertEquals("https://example.org/a", link("https://example.org/a'; reboot"))
    }

    @Test fun `only a plain library link opens the player`() {
        val id = "5cf8f8e7-2a5f-4aa9-8c12-ddf63d42ee6d"
        assertTrue(RemoteServer.isLibraryLink("wholphin://play?itemId=$id"))
        assertTrue(RemoteServer.isLibraryLink("wholphin://view?itemId=${id.replace("-", "")}"))
        assertFalse(RemoteServer.isLibraryLink("wholphin://play?itemId=$id'; reboot"))
        assertFalse(RemoteServer.isLibraryLink("wholphin://play?itemId=$id\nreboot"))
        assertFalse(RemoteServer.isLibraryLink("wholphin://play?itemId=$id&userId=$id"))
        assertNull(link("wholphin://play?itemId=$id")) // a phone's Share menu still opens web links only
    }

    @Test fun `a film is played, not only shown`() {
        val id = "0123456789abcdef0123456789abcdef"
        assertTrue(" -a com.github.damontecres.wholphin.PLAYBACK " in RemoteServer.libraryCommand("wholphin://play?itemId=$id"))
        assertTrue(" -a android.intent.action.VIEW " in RemoteServer.libraryCommand("wholphin://view?itemId=$id"))
    }
}
