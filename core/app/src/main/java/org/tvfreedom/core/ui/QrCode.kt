package org.tvfreedom.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

/**
 * A short web address as a QR code, worked out on the TV. Only what an address
 * on the home network needs: up to 42 bytes, with the medium amount of error
 * correction. That covers the three smallest sizes, which are one block each.
 */
object Qr {
    // Per size: how many bytes carry data, and how many correct errors.
    private val DATA = intArrayOf(16, 28, 44)
    private val CORRECTION = intArrayOf(10, 16, 26)

    /** The squares, by row then column, true for dark. Null when [text] is too long. */
    fun encode(text: String): Array<BooleanArray>? {
        val bytes = text.toByteArray()
        val version = DATA.indexOfFirst { bytes.size + 2 <= it }
        if (version < 0) return null
        val data = pack(bytes, DATA[version])
        val all = data + correction(data, CORRECTION[version])
        return (0..7).map { draw(17 + 4 * (version + 1), all, it) }.minBy(::penalty)
    }

    /** "Bytes follow", how many, the bytes, then padding. */
    private fun pack(bytes: ByteArray, size: Int): IntArray {
        val bits = ArrayList<Int>()
        fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits += (value shr i) and 1 }
        put(4, 4)
        put(bytes.size, 8)
        bytes.forEach { put(it.toInt() and 0xFF, 8) }
        put(0, 4)
        var pad = 0xEC
        while (bits.size < size * 8) {
            put(pad, 8)
            pad = pad xor (0xEC xor 0x11)
        }
        return IntArray(size) { i -> (0..7).fold(0) { v, b -> (v shl 1) or bits[i * 8 + b] } }
    }

    private fun times(a: Int, b: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((b ushr i) and 1) * a)
        }
        return z
    }

    /** Reed-Solomon: what is left after dividing the data by the code's polynomial. */
    private fun correction(data: IntArray, count: Int): IntArray {
        val divisor = IntArray(count).also { it[count - 1] = 1 }
        var root = 1
        repeat(count) {
            for (j in 0 until count) divisor[j] = times(divisor[j], root) xor (if (j + 1 < count) divisor[j + 1] else 0)
            root = times(root, 2)
        }
        val rest = IntArray(count)
        for (b in data) {
            val factor = b xor rest[0]
            rest.copyInto(rest, 0, 1)
            rest[count - 1] = 0
            for (i in 0 until count) rest[i] = rest[i] xor times(divisor[i], factor)
        }
        return rest
    }

    private fun draw(size: Int, bytes: IntArray, mask: Int): Array<BooleanArray> {
        val dark = Array(size) { BooleanArray(size) }
        val fixed = Array(size) { BooleanArray(size) }
        fun set(x: Int, y: Int, on: Boolean) {
            if (x !in 0 until size || y !in 0 until size) return
            dark[y][x] = on
            fixed[y][x] = true
        }
        for (i in 0 until size) {
            set(6, i, i % 2 == 0)
            set(i, 6, i % 2 == 0)
        }
        // A pattern of nested squares: big ones in three corners, a small one near the fourth.
        fun square(cx: Int, cy: Int, reach: Int, light: Set<Int>) {
            for (dy in -reach..reach) for (dx in -reach..reach) set(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) !in light)
        }
        square(3, 3, 4, setOf(2, 4))
        square(size - 4, 3, 4, setOf(2, 4))
        square(3, size - 4, 4, setOf(2, 4))
        if (size > 21) square(size - 7, size - 7, 2, setOf(1))

        // Which mask is on, twice, with its own error correction.
        var rest = mask
        repeat(10) { rest = (rest shl 1) xor ((rest ushr 9) * 0x537) }
        val format = ((mask shl 10) or rest) xor 0x5412
        fun bit(i: Int) = (format ushr i) and 1 == 1
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6))
        set(8, 8, bit(7))
        set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)

        // The bytes go up and down in columns two wide, from the right.
        var n = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until size) for (j in 0..1) {
                val x = right - j
                val y = if ((right + 1) and 2 == 0) size - 1 - step else step
                if (fixed[y][x]) continue
                val on = n < bytes.size * 8 && (bytes[n shr 3] ushr (7 - (n and 7))) and 1 == 1
                n++
                dark[y][x] = on xor masked(mask, x, y)
            }
            right -= 2
        }
        return dark
    }

    private fun masked(mask: Int, x: Int, y: Int) = when (mask) {
        0 -> (x + y) % 2
        1 -> y % 2
        2 -> x % 3
        3 -> (x + y) % 3
        4 -> (x / 3 + y / 2) % 2
        5 -> x * y % 2 + x * y % 3
        6 -> (x * y % 2 + x * y % 3) % 2
        else -> ((x + y) % 2 + x * y % 3) % 2
    } == 0

    /** Long runs and solid patches are hard on a camera: the mask with the fewest wins. */
    private fun penalty(m: Array<BooleanArray>): Int {
        val size = m.size
        var sum = 0
        for (a in 0 until size) for (across in listOf(true, false)) {
            var run = 0
            for (b in 0 until size) {
                fun at(i: Int) = if (across) m[a][i] else m[i][a]
                run = if (b > 0 && at(b) == at(b - 1)) run + 1 else 1
                if (run == 5) sum += 3 else if (run > 5) sum++
            }
        }
        for (y in 1 until size) for (x in 1 until size) {
            if (m[y][x] == m[y - 1][x] && m[y][x] == m[y][x - 1] && m[y][x] == m[y - 1][x - 1]) sum += 3
        }
        return sum
    }
}

/** [text] as a QR code on a white card, for a phone's camera. [modifier] gives its size, which has to be a square. */
@Composable
fun QrCode(text: String, modifier: Modifier, radius: Dp = Tokens.Radius.Card) {
    val squares = remember(text) { Qr.encode(text) } ?: return
    Box(modifier.clip(RoundedCornerShape(radius)).background(Color.White)) {
        Canvas(Modifier.fillMaxSize()) {
            // Four squares of white all round are part of the code. Whole pixels, so no seams show.
            val cell = kotlin.math.floor(this.size.width / (squares.size + 8))
            val edge = kotlin.math.floor((this.size.width - cell * squares.size) / 2)
            squares.forEachIndexed { y, row ->
                row.forEachIndexed { x, on ->
                    if (on) drawRect(Color.Black, Offset(edge + x * cell, edge + y * cell), Size(cell, cell))
                }
            }
        }
    }
}
