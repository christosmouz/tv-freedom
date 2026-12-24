package org.tvfreedom.core.remote

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

/**
 * One open line (a WebSocket) from the phone's touch pad. A finger moves sixty
 * times a second, and as separate requests each move would wait for an answer
 * to an earlier one. Here they follow each other without waiting.
 *
 * Every message is `<dx> <dy> <wheel> <button>`; see [RemoteInput.pointer].
 * An empty one only keeps the line open.
 */
internal object PadLine {
    fun serve(socket: Socket, input: InputStream, key: String, protocol: String?, pointer: (Int, Int, Int, String) -> Boolean) {
        val out = socket.getOutputStream()
        val answer = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + MAGIC).toByteArray()))
        out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $answer\r\n${protocol?.let { "Sec-WebSocket-Protocol: $it\r\n" }.orEmpty()}\r\n".toByteArray())
        out.flush()
        val data = DataInputStream(input)
        while (true) {
            val (kind, body) = frame(data) ?: return
            when (kind) {
                TEXT -> if (body.isNotEmpty() && !carryOut(String(body), pointer)) return
                PING -> out.write(byteArrayOf((0x80 or PONG).toByte(), body.size.toByte()) + body)
                CLOSE -> return
            }
        }
    }

    private fun carryOut(line: String, pointer: (Int, Int, Int, String) -> Boolean): Boolean {
        val w = line.split(' ')
        fun n(i: Int) = w.getOrNull(i)?.toIntOrNull() ?: 0
        return pointer(n(0), n(1), n(2), w.getOrElse(3) { "" })
    }

    /** The next message, or null when the line is over. Ours are all short, so anything long is not from our page. */
    internal fun frame(data: DataInputStream): Pair<Int, ByteArray>? = try {
        val head = data.readUnsignedByte()
        val size = data.readUnsignedByte()
        // Whole and masked, as every browser sends a short message.
        if (head and 0x80 == 0 || size and 0x80 == 0 || size and 0x7F > 125) null else {
            val mask = ByteArray(4).also { data.readFully(it) }
            val body = ByteArray(size and 0x7F).also { data.readFully(it) }
            for (i in body.indices) body[i] = (body[i].toInt() xor mask[i % 4].toInt()).toByte()
            (head and 0x0F) to body
        }
    } catch (e: EOFException) {
        null
    }

    private const val MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private const val TEXT = 1
    private const val CLOSE = 8
    private const val PING = 9
    private const val PONG = 10
}
