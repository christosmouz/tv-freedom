package org.tvfreedom.core.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QrTest {
    @Test
    fun `the longest address with a code fits`() {
        assertNotNull(Qr.encode("http://192.168.100.100:8770/#c=123456"))
        assertNull(Qr.encode("x".repeat(43)))
    }

    @Test
    fun `the size follows the length`() {
        assertEquals(21, Qr.encode("x".repeat(14))!!.size)
        assertEquals(25, Qr.encode("x".repeat(26))!!.size)
        assertEquals(29, Qr.encode("x".repeat(42))!!.size)
    }

    /** Both copies of the mask's number have to say the same, or a camera cannot start reading. */
    @Test
    fun `the two format marks agree`() {
        val m = Qr.encode("http://10.0.0.5:8770/#c=000000")!!
        val n = m.size
        val first = (0..5).map { m[it][8] } + m[7][8] + m[8][8] + m[8][7] + (9..14).map { m[8][14 - it] }
        val second = (0..7).map { m[8][n - 1 - it] } + (8..14).map { m[n - 15 + it][8] }
        assertArrayEquals(first.toBooleanArray(), second.toBooleanArray())
    }
}
