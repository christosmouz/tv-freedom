package org.tvfreedom.core.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The computer tool reads the same record, so both are held to the same cases. */
class LedgerTest {
    private fun dash(s: String) = if (s == "-") "" else s

    @Test fun `every change goes back the way the computer tool does it`() {
        val lines = File("../../installer/internal/lockdown/testdata/cases.txt").readLines().filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(lines.size >= 3 && lines.size % 3 == 0)
        for ((record, now, want) in lines.chunked(3)) {
            val change = Change.parse(record)!!.single()
            assertEquals(record, change.line())
            assertEquals(record, dash(want), change.undo(dash(now)).orEmpty())
        }
    }

    @Test fun `a record that makes no sense is not guessed at`() {
        assertNull(Change.parse("1\tdns\tsetting\tglobal"))
        assertNull(Change.parse("1\tx\top\tcom.a; reboot\tRECORD_AUDIO\tallow\tdeny"))
    }
}
