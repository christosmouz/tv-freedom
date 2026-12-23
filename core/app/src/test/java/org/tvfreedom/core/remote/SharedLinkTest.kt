package org.tvfreedom.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
