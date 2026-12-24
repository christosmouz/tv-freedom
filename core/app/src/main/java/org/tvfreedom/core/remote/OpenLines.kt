package org.tvfreedom.core.remote

import java.net.Socket

/**
 * Every connection to the phone remote, so that they can be counted and ended.
 *
 * A connection is a stranger's until a request on it carried a key this TV knows. Strangers get [Limits.patience] in
 * all to send one and take the answer; the time the TV itself needs does not count. When there are too many, the address
 * that has the most gives up the one it has left waiting longest.
 *
 * The numbers are set by a household. A browser keeps up to six connections to one place, and the touch pad's line is a
 * seventh. Behind a proxy every phone has the same address, and a phone may have the remote open in the browser and on
 * its home screen. Four such phones make 56, and all of them are strangers in the moment they connect.
 */
internal class OpenLines(private val limits: Limits = Limits(), private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    class Limits(
        val all: Int = 144,
        val perAddress: Int = 64,
        val strangers: Int = 72,
        val strangersPerAddress: Int = 56,
        val patience: Long = 10_000,
    )

    inner class Line(val socket: Socket, val from: String) {
        /** Whose key was on its last request, or null while that is a stranger's. */
        @Volatile var who: Who? = null

        /** It carries the live picture of the TV's screen. */
        @Volatile var picture = false

        // Only touched while holding the lock of the lines.
        internal var known = false
        internal var busy = false
        internal var since = now()
        internal var spent = 0L

        /** A request on it carried a key this TV knows. */
        fun trust() = synchronized(this@OpenLines) { known = true }

        /** The TV is working on a request, or sends something that goes on. Such a line is never ended to make room. */
        fun working() = synchronized(this@OpenLines) {
            if (!busy) spent += now() - since
            busy = true
        }

        /** The other side's turn, to send a request or to take the answer. */
        fun waiting() = synchronized(this@OpenLines) {
            if (busy) since = now()
            busy = false
        }
    }

    private val lines = LinkedHashSet<Line>()

    val size get() = synchronized(this) { lines.size }

    /** A new connection, or null when there is no room for it. */
    @Synchronized
    fun open(socket: Socket, from: String): Line? {
        val room = room({ it.from == from }, limits.perAddress) && room({ true }, limits.all) &&
            room({ it.from == from && !it.known }, limits.strangersPerAddress) && room({ !it.known }, limits.strangers)
        return if (room) Line(socket, from).also { lines += it } else null
    }

    private fun room(which: (Line) -> Boolean, most: Int): Boolean {
        val group = lines.filter(which)
        if (group.size < most) return true
        val count = group.groupingBy { it.from }.eachCount()
        val idle = group.filter { !it.busy }
        // Strangers first. Among them the address with the most, and there the one that has waited longest.
        val least = idle.minWithOrNull(compareBy({ it.known }, { -count.getValue(it.from) }, { it.since })) ?: return false
        close(least)
        return true
    }

    @Synchronized
    fun close(line: Line) {
        lines -= line
        runCatching { line.socket.close() }
    }

    /** Ends these connections at once, whatever they are doing. */
    @Synchronized
    fun closeAll(which: (Line) -> Boolean = { true }) = lines.filter(which).forEach(::close)

    /** Ends the strangers that took too long. */
    fun sweep() = closeAll { !it.known && !it.busy && it.spent + now() - it.since > limits.patience }
}
