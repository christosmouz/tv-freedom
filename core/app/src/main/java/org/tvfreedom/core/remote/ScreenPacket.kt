package org.tvfreedom.core.remote

import java.nio.ByteBuffer

/**
 * One piece of the live screen, on its way from [ScreenGrab] to the app and
 * from the app to the phone. Both legs use the same twelve bytes in front:
 *
 * type (1), flags (1), number (2), time in milliseconds (4), length (4).
 */
internal class ScreenPacket(val type: Char, val flags: Int, val time: Long, val body: ByteArray) {
    val whole get() = flags and WHOLE != 0

    companion object {
        const val HEAD = 12
        const val MAX = 8 * 1024 * 1024

        const val READY = 'R' // the helper is up
        const val FILM = 'V' // one H.264 frame, start codes and all
        const val PICTURE = 'J' // one JPEG
        const val SINGLE = 'S' // the JPEG that was asked for; empty when it could not be taken
        const val NO_FILM = 'E' // this TV cannot film its screen; pictures will have to do
        const val STILL = 'P' // nothing new, the link is fine

        /** A picture that needs none before it. */
        const val WHOLE = 1

        fun pack(type: Char, flags: Int, number: Int, time: Long, body: ByteArray): ByteArray =
            ByteBuffer.allocate(HEAD + body.size).put(type.code.toByte()).put(flags.toByte())
                .putShort(number.toShort()).putInt(time.toInt()).putInt(body.size).put(body).array()
    }
}
