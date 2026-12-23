package org.tvfreedom.core.remote

import android.system.Os
import android.system.OsConstants
import android.view.InputDevice
import android.view.KeyEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Something Android believes is plugged in, so every app treats it as the real
 * thing. The debugging shell may make such devices. It is gone as soon as the
 * program that made it ends.
 */
internal open class PluggedIn(name: String, whatItIs: IntArray) {
    private val fd = Os.open("/dev/uhid", OsConstants.O_RDWR, 0)

    init {
        val b = ByteBuffer.allocate(4 + 128 + 64 + 64 + 2 + 2 + 4 * 4 + 4096).order(ByteOrder.nativeOrder())
        b.putInt(CREATE)
        b.put(name.toByteArray())
        b.position(4 + 128 + 64 + 64)
        b.putShort(whatItIs.size.toShort()).putShort(BUS_VIRTUAL)
        b.position(b.position() + 16) // maker and product: none
        b.put(whatItIs.map { it.toByte() }.toByteArray())
        Os.write(fd, b.array(), 0, b.capacity())
    }

    fun report(data: ByteArray) {
        val b = ByteBuffer.allocate(4 + 2 + data.size).order(ByteOrder.nativeOrder())
        b.putInt(INPUT).putShort(data.size.toShort()).put(data)
        Os.write(fd, b.array(), 0, b.capacity())
    }

    fun unplug() = runCatching { Os.close(fd) }

    companion object {
        private const val CREATE = 11
        private const val INPUT = 12
        private const val BUS_VIRTUAL: Short = 6

        fun possible() = runCatching { Os.access("/dev/uhid", OsConstants.R_OK or OsConstants.W_OK) }.getOrDefault(false)
    }
}

/** A mouse. Android draws its own pointer for it. */
internal class VirtualMouse : PluggedIn("tv-freedom phone remote", WHAT_IT_IS) {
    init {
        Thread.sleep(400) // until Android has noticed it
    }

    private companion object {
        /** The standard description of a mouse: three buttons, two directions and a wheel. */
        val WHAT_IT_IS = intArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02, 0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0,
        )
    }
}

/**
 * The five buttons in the middle of a TV remote: the arrows and OK.
 *
 * A press that is only injected looks to an app like a keyboard on the screen.
 * Many newer apps then keep the arrows inside the text box, to move between
 * its letters, and there is no way out of it. From a remote that is plugged in
 * they take the same arrows as moving on.
 */
internal class VirtualRemote : PluggedIn(NAME, WHAT_IT_IS) {
    fun press(code: Int) {
        report(byteArrayOf((1 shl KEYS.indexOf(code)).toByte()))
        report(byteArrayOf(0))
    }

    companion object {
        const val NAME = "tv-freedom phone remote buttons"

        /** In the order of the description below. */
        val KEYS = listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

        /** A remote with the menu buttons Pick, Up, Down, Left and Right, one bit each. */
        private val WHAT_IT_IS = intArrayOf(
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x15, 0x00, 0x25, 0x01, 0x19, 0x41, 0x29, 0x45, 0x75, 0x01, 0x95, 0x05, 0x81, 0x02,
            0x75, 0x03, 0x95, 0x01, 0x81, 0x03, 0xC0,
        )

        /** Plugs one in, and gives it only when this TV took it for what it is. [devices] lists what Android sees. */
        fun plug(devices: () -> List<InputDevice>): VirtualRemote? {
            val remote = runCatching { VirtualRemote() }.getOrNull() ?: return null
            repeat(20) {
                Thread.sleep(100)
                val seen = runCatching { devices().firstOrNull { it.name == NAME } }.getOrNull()
                if (seen != null && seen.supportsSource(InputDevice.SOURCE_DPAD) && seen.hasKeys(*KEYS.toIntArray()).all { it }) return remote
            }
            remote.unplug()
            return null
        }
    }
}
