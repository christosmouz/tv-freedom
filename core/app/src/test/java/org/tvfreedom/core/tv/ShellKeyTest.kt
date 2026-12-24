package org.tvfreedom.core.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The key Android knows this app by has to survive a pulled plug. */
class ShellKeyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun text(name: String) = File(tmp.root, name).readText()

    @Test fun `a good key stays the same`() {
        TvShell.keys(tmp.root)
        val before = text("adbkey") to text("adbkey.pub")
        File(tmp.root, "ok").createNewFile()
        TvShell.keys(tmp.root)
        assertEquals(before, text("adbkey") to text("adbkey.pub"))
        assertTrue(File(tmp.root, "ok").exists())
        assertEquals(setOf("adbkey", "adbkey.pub", "ok"), tmp.root.list().orEmpty().toSet())
    }

    @Test fun `a damaged key is replaced, and the app is no longer taken for allowed`() {
        val damage = listOf<(File, File) -> Unit>(
            { private, _ -> private.writeBytes(ByteArray(0)) },
            { private, _ -> private.writeBytes(ByteArray(1704)) },
            { _, public -> public.writeBytes(ByteArray(717)) },
            { private, _ -> private.delete() },
            { _, public -> public.delete() },
        )
        for (hurt in damage) {
            TvShell.keys(tmp.root)
            val before = text("adbkey")
            listOf("ok", "always").forEach { File(tmp.root, it).createNewFile() }
            hurt(File(tmp.root, "adbkey"), File(tmp.root, "adbkey.pub"))
            TvShell.keys(tmp.root)
            assertNotEquals(before, text("adbkey"))
            assertTrue(text("adbkey.pub").startsWith("QAAAA"))
            assertFalse(File(tmp.root, "ok").exists())
            assertFalse(File(tmp.root, "always").exists())
        }
    }
}
