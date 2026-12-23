package org.tvfreedom.core.home

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.stream.Collectors
import kotlin.concurrent.thread

/**
 * The app list, kept for the whole process and on disk.
 *
 * Reading every app's name and drawing its artwork takes longer than
 * everything else Home does when it starts, and the result only changes when
 * an app does. So each app is drawn once and drawn again only after an
 * update. After a restart Home shows the list from disk straight away while
 * the real one is being checked.
 *
 * Reads files and draws: call from a background thread.
 */
internal object AppShelf {
    private const val TAG = "tvf-apps"
    private const val FORMAT = 1

    /** One app and what its artwork was drawn from. A different [stamp] means it has to be drawn again. */
    private class Entry(val app: TvApp, val activity: String, val stamp: String) {
        /** Where the artwork is kept. Null when there is none to keep. */
        val file = if (app.banner == null && app.icon == null) null else pictureName(app.packageName, stamp)
    }

    private var entries: List<Entry> = emptyList()
    private var apps: List<TvApp> = emptyList()
    private var readDisk = false

    /** What the TV showed last time, or an empty list when nothing was kept. */
    @Synchronized
    fun remembered(context: Context): List<TvApp> {
        if (!readDisk) {
            readDisk = true
            if (entries.isEmpty()) keep(runCatching { read(context) }.getOrDefault(emptyList()))
        }
        return apps
    }

    /** What is installed right now. The same list object as before when nothing changed. */
    @Synchronized
    fun load(context: Context): List<TvApp> {
        remembered(context)
        val known = entries.associateBy { it.stamp }
        // Drawing is spread over the processor's cores; what is already drawn costs nothing.
        val now = installed(context).parallelStream()
            .map { found -> known[found.stamp] ?: found.draw(context) }
            .collect(Collectors.toList())
        if (now.size != entries.size || now.any { it.stamp !in known }) {
            keep(now)
            val kept = entries
            thread(name = "tvf-apps", priority = Thread.MIN_PRIORITY) {
                runCatching { write(context, kept) }.onFailure { Log.w(TAG, "could not keep the app list: ${it.message}") }
            }
        }
        return apps
    }

    private fun keep(list: List<Entry>) {
        entries = list
        apps = list.map { it.app }.sortedWith(compareBy({ !it.isTvApp }, { it.label.lowercase() }))
    }

    /** A launchable app before anything about it has been read. */
    private class Found(val info: ResolveInfo, val category: String, val alias: Alias?, val stamp: String) {
        fun draw(context: Context): Entry {
            val pm = context.packageManager
            val ai = info.activityInfo
            // A stand-in shows the service's mark, so its own artwork is not needed.
            val banner = if (alias != null) null else runCatching {
                (ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm))?.let(::bannerBitmap)
            }.getOrNull()
            val icon = if (alias != null || banner != null) null else runCatching { info.loadIcon(pm)?.toBitmap(ICON, ICON) }.getOrNull()
            val app = tvApp(
                pkg = ai.packageName,
                activity = ai.name,
                tv = category == Intent.CATEGORY_LEANBACK_LAUNCHER,
                removable = (ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0,
                alias = alias,
                label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { ai.packageName },
                banner = banner,
                icon = icon,
                tint = (banner ?: icon)?.let(::dominantColor) ?: NEUTRAL_TINT,
            )
            return Entry(app, ai.name, stamp)
        }
    }

    private fun tvApp(
        pkg: String, activity: String, tv: Boolean, removable: Boolean, alias: Alias?,
        label: String, banner: Bitmap?, icon: Bitmap?, tint: Color,
    ) = TvApp(
        packageName = pkg,
        label = alias?.name ?: label,
        banner = banner?.asImageBitmap(),
        icon = icon?.asImageBitmap(),
        launchIntent = Intent(Intent.ACTION_MAIN)
            .addCategory(if (tv) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
            .setClassName(pkg, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        isTvApp = tv,
        tint = alias?.color ?: tint,
        removable = removable,
        brand = alias?.brand,
    )

    private fun installed(context: Context): List<Found> {
        val pm = context.packageManager
        val language = context.resources.configuration.locales.toLanguageTags()
        val found = LinkedHashMap<String, Found>()
        val usedNames = HashSet<String>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (info in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                val ai = info.activityInfo ?: continue
                if (ai.packageName == context.packageName || ai.packageName in found) continue
                if (isUtility(ai.packageName, ai.name)) continue
                val alias = aliases[ai.packageName]?.takeIf { usedNames.add(it.name) }
                // Android installs every update into a new folder, so the path says which version this is.
                val stamp = listOf(ai.packageName, ai.name, category, ai.applicationInfo.sourceDir, language, alias?.name.orEmpty()).joinToString("|")
                found[ai.packageName] = Found(info, category, alias, stamp)
            }
        }
        return found.values.toList()
    }

    // On disk: an index, and one picture per app.

    /** Names depend on the language, and apps that came with the TV change with its software. */
    private fun key(context: Context) =
        "$FORMAT ${Build.FINGERPRINT} ${context.resources.configuration.locales.toLanguageTags()}"

    private fun folder(context: Context) = File(context.noBackupFilesDir, "apps")

    private fun pictureName(pkg: String, stamp: String) = "$pkg-${Integer.toHexString(stamp.hashCode())}.png"

    private class Line(
        val pkg: String, val activity: String, val stamp: String, val label: String,
        val tv: Boolean, val removable: Boolean, val branded: Boolean, val tint: Int, val picture: Int,
    )

    private fun read(context: Context): List<Entry> {
        val dir = folder(context)
        val index = File(dir, "index")
        if (!index.exists()) return emptyList()
        val lines = DataInputStream(index.inputStream().buffered()).use { s ->
            if (s.readUTF() != key(context)) return emptyList()
            List(s.readInt()) {
                Line(
                    s.readUTF(), s.readUTF(), s.readUTF(), s.readUTF(),
                    s.readBoolean(), s.readBoolean(), s.readBoolean(), s.readInt(), s.readByte().toInt(),
                )
            }
        }
        return lines.parallelStream().map { l ->
            val file = File(dir, pictureName(l.pkg, l.stamp))
            val picture = if (l.picture == NONE) null else BitmapFactory.decodeFile(file.path)
            if (picture == null && l.picture != NONE) {
                // Missing or damaged: leave the app out, and it is drawn and kept again in a moment.
                file.delete()
                return@map null
            }
            val alias = if (l.branded) aliases[l.pkg] ?: return@map null else null
            val app = tvApp(
                l.pkg, l.activity, l.tv, l.removable, alias, l.label,
                picture.takeIf { l.picture == BANNER }, picture.takeIf { l.picture == ICON_ONLY }, Color(l.tint),
            )
            Entry(app, l.activity, l.stamp)
        }.collect(Collectors.toList()).filterNotNull()
    }

    private val writing = Any()

    private fun write(context: Context, list: List<Entry>) = synchronized(writing) {
        val dir = folder(context).apply { mkdirs() }
        val pictures = list.mapNotNull { it.file }.toSet()
        for (e in list) {
            val file = File(dir, e.file ?: continue)
            if (file.exists()) continue
            val image = (e.app.banner ?: e.app.icon ?: continue).asAndroidBitmap()
            replace(file) { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
        replace(File(dir, "index")) { out ->
            val s = DataOutputStream(out)
            s.writeUTF(key(context))
            s.writeInt(list.size)
            for (e in list) {
                val a = e.app
                s.writeUTF(a.packageName)
                s.writeUTF(e.activity)
                s.writeUTF(e.stamp)
                s.writeUTF(a.label)
                s.writeBoolean(a.isTvApp)
                s.writeBoolean(a.removable)
                s.writeBoolean(a.brand != null)
                s.writeInt(a.tint.toArgb())
                s.writeByte(if (a.banner != null) BANNER else if (a.icon != null) ICON_ONLY else NONE)
            }
            s.flush()
        }
        dir.listFiles()?.forEach { if (it.name != "index" && it.name !in pictures) it.delete() }
    }

    /** Writes beside the file and swaps, so the TV losing power halfway leaves the old one. */
    private fun replace(file: File, write: (java.io.OutputStream) -> Unit) {
        val next = File(file.path + ".new")
        next.outputStream().buffered().use(write)
        if (!next.renameTo(file)) next.delete()
    }

    private const val NONE = 0
    private const val BANNER = 1
    private const val ICON_ONLY = 2
}

/** Whether two lists would look the same on Home. Apps are compared as objects: a changed app is a new one. */
internal fun sameTiles(a: List<TvApp>, b: List<TvApp>): Boolean = a.size == b.size && a.indices.all { i ->
    val x = a[i]
    val y = b[i]
    x === y || x.input != null && y.input != null && x.packageName == y.packageName && x.label == y.label &&
        x.input.port == y.input.port && x.input.connected == y.input.connected
}
