package org.tvfreedom.phone

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** What this app is started with, besides its own icon. */
sealed interface Handed {
    data class ToShow(val what: Shared) : Handed
    data class Join(val invitation: Invitation) : Handed
    data class StartApp(val pin: String, val app: String) : Handed

    companion object {
        /** Only this app can start that one, so another app cannot make the TV open things. See the manifest. */
        const val ICONS = "org.tvfreedom.phone.AppIcon"

        fun of(context: Context, intent: Intent?): Handed? {
            if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
            if (intent.component?.className == ICONS) {
                return StartApp(intent.getStringExtra("tv") ?: return null, intent.getStringExtra("app") ?: return null)
            }
            return when (intent.action) {
                Intent.ACTION_VIEW -> Invitation.of(intent.dataString)?.let(::Join)
                Intent.ACTION_SEND -> ToShow(shared(context, intent))
                else -> null
            }
        }

        private fun shared(context: Context, intent: Intent): Shared {
            @Suppress("DEPRECATION") val from = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            val type = intent.type.orEmpty()
            if (from == null || type.startsWith("text/")) return Shared.link(intent.getStringExtra(Intent.EXTRA_TEXT))
            // Never a file by its path: that could be one of this app's own.
            if (from.scheme != ContentResolver.SCHEME_CONTENT) return Shared.Nothing
            val exact = type.takeIf { !it.endsWith("/*") } ?: context.contentResolver.getType(from) ?: return Shared.Nothing
            if (!exact.startsWith("image/") && !exact.startsWith("video/")) return Shared.Nothing
            return Shared.File(exact) { open(context, from) }
        }

        /** The TV wants to know the length first. An app that does not say has its file copied here to count it. */
        private fun open(context: Context, from: Uri): Pair<Long, java.io.InputStream> {
            val file = context.contentResolver.openAssetFileDescriptor(from, "r") ?: throw IOException("Nothing there")
            if (file.length > 0) return file.length to file.createInputStream()
            val copy = File.createTempFile("send", null, context.cacheDir)
            try {
                file.createInputStream().use { i -> copy.outputStream().use(i::copyTo) }
                val length = copy.length()
                return length to object : FileInputStream(copy) { override fun close() { super.close(); copy.delete() } }
            } catch (e: IOException) {
                copy.delete()
                throw e
            }
        }
    }
}

/** Asks the phone to put an app of the TV on its home screen. False when this phone's home screen takes none. */
fun addAppIcon(context: Context, tv: String, app: String, name: String, picture: ByteArray?): Boolean {
    val icons = context.getSystemService(ShortcutManager::class.java)
    if (icons?.isRequestPinShortcutSupported != true) return false
    val start = Intent(Intent.ACTION_MAIN).setClassName(context.packageName, Handed.ICONS).putExtra("tv", tv).putExtra("app", app)
    val drawn = picture?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    val info = ShortcutInfo.Builder(context, "$tv/$app").setShortLabel(name).setIntent(start)
        .setIcon(if (drawn != null) Icon.createWithAdaptiveBitmap(filling(drawn)) else Icon.createWithResource(context, R.mipmap.ic_launcher)).build()
    return runCatching { icons.requestPinShortcut(info, null) }.getOrDefault(false)
}

/** The phone cuts its icons to its own shape, and keeps the middle two thirds. The rest takes the colour of the corner. */
private fun filling(picture: Bitmap): Bitmap {
    val out = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
    val soft = picture.copy(Bitmap.Config.ARGB_8888, false)
    val edge = soft.getPixel(soft.width / 2, 2.coerceAtMost(soft.height - 1))
    Canvas(out).apply {
        drawColor(edge or (0xFF shl 24))
        val wide = 300; val tall = wide * soft.height / soft.width
        drawBitmap(soft, null, Rect(216 - wide / 2, 216 - tall / 2, 216 + wide / 2, 216 + tall / 2), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return out
}
