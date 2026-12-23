package org.tvfreedom.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnswerTest {
    private fun read(text: String, parts: MutableList<Answer> = ArrayList()) = Assistant.readParts(text.byteInputStream()) { parts += it }

    @Test fun `an answer in parts is put together`() {
        val parts = ArrayList<Answer>()
        val whole = read("{\"heard\":\"τι ώρα είναι\"}\n{\"say\":\"Εννέα.\",\"error\":null}\n", parts)
        assertEquals(listOf("τι ώρα είναι", ""), parts.map { it.heard })
        assertEquals("τι ώρα είναι", whole.heard)
        assertEquals("Εννέα.", whole.say)
        assertNull(whole.error)
    }

    @Test fun `a damaged line is passed over`() = assertEquals("ok", read("{\"heard\":\"a\"}\nnot json\n\n{\"say\":\"ok\"}").say)

    @Test fun `an answer cut short keeps what came`() = assertEquals("a", read("{\"heard\":\"a\"}\n{\"say\":\"o").heard)

    @Test fun `an error is kept`() = assertEquals("no", read("{\"heard\":\"a\"}\n{\"say\":\"\",\"error\":\"no\"}\n").error)
}
