package org.tvfreedom.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tvfreedom.core.voice.Assistant
import java.net.ServerSocket

/** What the phone's page is told about the owner's assistant. */
class AssistantStateTest {
    private fun connect(url: String, token: String) = mapOf("url" to url, "token" to token).forEach { (k, v) ->
        Assistant::class.java.getDeclaredField(k).apply { isAccessible = true }.set(null, v)
    }

    @After fun forget() = connect("", "")

    @Test fun `the page hears that there is one and whether it answers, never where it is or its key`() {
        val there = ServerSocket(0)
        connect("http://127.0.0.1:${there.localPort}", "the-key-it-expects")
        listOf(false, true).forEach { check ->
            val o = RemoteServer.assistantState(hasKey = true, check = check)
            assertTrue(o.getBoolean("ready"))
            assertEquals(setOf("ready", "name", "key") + (if (check) setOf("answers") else emptySet()), o.keySet())
            listOf("127.0.0.1", "${there.localPort}", "the-key-it-expects").forEach { assertFalse(it, it in o.toString()) }
        }
        assertTrue(RemoteServer.assistantState(false, true).getBoolean("answers"))
        there.close()
        assertFalse(RemoteServer.assistantState(false, true).getBoolean("answers"))
    }

    @Test fun `with none set there is nothing to reach`() {
        val o = RemoteServer.assistantState(false, true)
        assertFalse(o.getBoolean("ready"))
        assertFalse(o.getBoolean("answers"))
    }
}
