package org.tvfreedom.core.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import java.util.Locale

/** Photos from the server, kept for when it does not answer. The oldest go first when it fills up. */
internal class PhotoCache(context: Context) {
    private val dir = File(context.applicationContext.cacheDir, "photos")

    fun all(): List<Shot> = dir.listFiles { f -> f.extension == "jpg" }.orEmpty().map { Shot(it.nameWithoutExtension, words(it.nameWithoutExtension)) }

    fun file(id: String): File? = File(dir, "$id.jpg").takeIf { ID.matches(id) && it.exists() }

    fun save(shot: Shot, bytes: ByteArray): File? {
        if (!ID.matches(shot.id)) return null
        dir.mkdirs()
        // Written beside its place and then moved, so a photo cut short is never shown.
        val part = File(dir, "${shot.id}.part")
        part.writeBytes(bytes)
        File(dir, "${shot.id}.txt").writeText(shot.caption)
        val file = File(dir, "${shot.id}.jpg")
        part.renameTo(file)
        val photos = dir.listFiles { f -> f.extension == "jpg" }.orEmpty().sortedBy { it.lastModified() }
        var size = photos.sumOf { it.length() }
        for (old in photos) {
            if (size <= LIMIT || old == file) break
            size -= old.length()
            old.delete()
            File(dir, "${old.nameWithoutExtension}.txt").delete()
        }
        return file
    }

    fun clear() {
        dir.deleteRecursively()
    }

    private fun words(id: String) = runCatching { File(dir, "$id.txt").readText() }.getOrDefault("")

    private companion object {
        const val LIMIT = 40L * 1024 * 1024
        val ID = Regex("[0-9A-Za-z-]{1,64}")
    }
}

/** Photos the owner sent from a phone and chose to keep. They stay on the TV until removed here. */
internal object KeptPhotos {
    private const val MAX_BYTES = 60L * 1024 * 1024
    private const val MAX_COUNT = 200
    private const val LONG_SIDE = 1920

    enum class Kept { Yes, Full, Unreadable }

    private fun dir(context: Context) = File(context.applicationContext.filesDir, "kept_photos")

    /** Newest first. */
    fun all(context: Context): List<File> = dir(context).listFiles { f -> f.extension == "jpg" }.orEmpty().sortedByDescending { it.name }

    /** Saves a copy of [photo] at the size of a screen, the right way up. */
    fun keep(context: Context, photo: File): Kept {
        val there = all(context)
        if (there.size >= MAX_COUNT || there.sumOf { it.length() } >= MAX_BYTES) return Kept.Full
        val image = runCatching { upright(photo, LONG_SIDE) }.getOrNull() ?: return Kept.Unreadable
        // The day it was taken, as the camera wrote it: "2024:07:14 18:22:05".
        val taken = runCatching { ExifInterface(photo.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) }.getOrNull()
            ?.take(10)?.replace(":", "")?.takeIf { Regex("(19|20)\\d{6}").matches(it) } ?: "0"
        val folder = dir(context).apply { mkdirs() }
        val part = File(folder, "new.part")
        val written = part.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return if (written && part.renameTo(File(folder, "${System.currentTimeMillis()}-$taken.jpg"))) Kept.Yes else Kept.Unreadable
    }

    fun caption(photo: File): String {
        val day = photo.nameWithoutExtension.substringAfter('-', "")
        if (day.length != 8) return ""
        return ImmichServer.caption(null, "${day.take(4)}-${day.substring(4, 6)}-${day.takeLast(2)}", Locale.getDefault())
    }
}

/** A photo no larger than [longest] on its long side, turned the way the phone held it. */
internal fun upright(file: File, longest: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val long = maxOf(bounds.outWidth, bounds.outHeight)
    if (long <= 0) return null
    var sample = 1
    while (long / (sample * 2) >= longest) sample *= 2
    val image = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val turn = when (runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val scale = minOf(1f, longest / maxOf(image.width, image.height).toFloat())
    if (turn == 0f && scale == 1f) return image
    return Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postScale(scale, scale); postRotate(turn) }, true)
}
