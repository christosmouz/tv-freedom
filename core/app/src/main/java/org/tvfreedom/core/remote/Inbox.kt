package org.tvfreedom.core.remote

import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Photos and videos on their way from a phone. Each is a file of its own until it is whole, so one that breaks off is
 * simply thrown away, and two phones that send at once do not write into the same one. [shown] is what the TV shows.
 */
internal class Inbox(private val folder: File, private val shown: File, private val free: () -> Long, private val now: () -> Long = System::currentTimeMillis) {
    private var coming = 0L // bytes that others still have to write

    /** For when the remote starts: files that were never finished, because the app or the TV went off, and what was shown long ago. */
    fun leftovers(): List<File> = folder.listFiles().orEmpty().toList() +
        shown.parentFile?.listFiles().orEmpty().filter { now() - it.lastModified() > OLD }

    private fun roomFor(size: Long) = free() - coming - size >= SPARE

    /** Reads [size] bytes into a file. Null when the TV has no room for them; an exception when they do not all come. */
    fun take(input: InputStream, size: Long): File? {
        synchronized(this) {
            // The last one shown makes way when only that makes room.
            if (!roomFor(size) && shown.exists() && roomFor(size - shown.length())) shown.delete()
            if (!roomFor(size)) return null
            coming += size
        }
        var left = size
        var file: File? = null
        try {
            folder.mkdirs()
            file = File.createTempFile("new", null, folder)
            file.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (left > 0) {
                    val got = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (got < 0) throw IOException("it broke off")
                    out.write(buf, 0, got)
                    left -= got
                    synchronized(this) { coming -= got }
                }
            }
            return file
        } catch (e: Throwable) {
            file?.delete()
            throw e
        } finally {
            synchronized(this) { coming -= left }
        }
    }

    /** Makes a file that came in the one the TV shows. */
    fun show(file: File, kind: String): Boolean {
        shown.parentFile?.mkdirs()
        if (!file.renameTo(shown)) return false
        File(shown.parentFile, "kind").writeText(kind)
        return true
    }

    companion object {
        const val SPARE = 100L * 1024 * 1024 // a TV with a full disk stops working properly
        const val OLD = 24 * 60 * 60_000L
    }
}
