package org.tvfreedom.core.home

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** A launchable app. TV apps have a banner; phone apps only an icon. */
data class TvApp(
    val packageName: String,
    val label: String,
    val banner: ImageBitmap?,
    val icon: ImageBitmap?,
    val launchIntent: Intent,
    val isTvApp: Boolean,
    /** The artwork's strongest colour, used for the glow behind the home screen. */
    val tint: Color,
    /** False for apps that came with the TV: Android only lets those be turned off, not removed. */
    val removable: Boolean = false,
    /** Set when the tile shows the service the app stands in for, not the app's own artwork. */
    val brand: Brand? = null,
    /** Set when this is not an app but one of the TV's sockets, see Inputs.kt. */
    val input: InputTile? = null,
)

/** How a stand-in app's tile is drawn: the service's mark and name on its colour. */
class Brand(val path: String, val background: Color, val markColor: Color, val textColor: Color) {
    val mark: ImageVector by lazy { mark(path) }
}

private fun mark(path: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** A plug, for the TV's sockets. Outline from Material Symbols (Apache 2.0). */
internal val PLUG = mark("M18 7V4c0-1.1-.9-2-2-2H8c-1.1 0-2 .9-2 2v3H5v6l3 6v3h8v-3l3-6V7h-1zM8 4h8v3h-2V5h-1v2h-2V5h-1v2H8V4z")

// Mark outlines from the Simple Icons project (CC0). The names and marks
// belong to their owners and are used only to say what each app is for.
private val YOUTUBE = Brand(
    "M23.498 6.186a3.016 3.016 0 0 0-2.122-2.136C19.505 3.545 12 3.545 12 3.545s-7.505 0-9.377.505A3.017 3.017 0 0 0 .502 6.186C0 8.07 0 12 0 12s0 3.93.502 5.814a3.016 3.016 0 0 0 2.122 2.136c1.871.505 9.376.505 9.376.505s7.505 0 9.377-.505a3.015 3.015 0 0 0 2.122-2.136C24 15.93 24 12 24 12s0-3.93-.502-5.814zM9.545 15.568V8.432L15.818 12l-6.273 3.568z",
    background = Color(0xFFFFFFFF), markColor = Color(0xFFFF0000), textColor = Color(0xFF0F0F0F),
)
private val TWITCH = Brand(
    "M11.571 4.714h1.715v5.143H11.57zm4.715 0H18v5.143h-1.714zM6 0L1.714 4.286v15.428h5.143V24l4.286-4.286h3.428L22.286 12V0zm14.571 11.143l-3.428 3.428h-3.429l-3 3v-3H6.857V1.714h13.714Z",
    background = Color(0xFF9146FF), markColor = Color(0xFFFFFFFF), textColor = Color(0xFFFFFFFF),
)

/**
 * Apps that stand in for a service are shown as that service: its name and
 * mark instead of the stand-in's own artwork. If two installed apps stand in
 * for the same service, the second keeps its own name and artwork.
 */
private class Alias(val name: String, val color: Color, val brand: Brand)

private val aliases = mapOf(
    "io.gh.reisxd.tizentube.cobalt" to Alias("YouTube", Color(0xFFE5342B), YOUTUBE),
    "org.smarttube.stable" to Alias("YouTube", Color(0xFFE5342B), YOUTUBE),
    "com.fgl27.twitch" to Alias("Twitch", Color(0xFF9146FF), TWITCH),
)

/**
 * Lists every launchable app: TV apps (LEANBACK_LAUNCHER) first-class, plus
 * phone apps (LAUNCHER) that the stock TV home screen hides. That is what makes
 * sideloaded phone apps such as patched YouTube usable without shortcut APKs.
 *
 * Runs on a background thread: drawable rendering is not free.
 */
fun loadApps(context: Context): List<TvApp> {
    val pm = context.packageManager
    val self = context.packageName
    val apps = LinkedHashMap<String, TvApp>()
    val usedNames = HashSet<String>()

    fun add(ri: ResolveInfo, category: String, tv: Boolean) {
        val ai = ri.activityInfo ?: return
        if (ai.packageName == self || apps.containsKey(ai.packageName)) return
        if (isUtility(ai.packageName, ai.name)) return
        val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { ai.packageName }
        val banner = runCatching {
            (ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm))?.let(::bannerBitmap)
        }.getOrNull()
        val icon = runCatching { ri.loadIcon(pm)?.toBitmap(ICON, ICON) }.getOrNull()
        val tint = (banner ?: icon)?.let(::dominantColor) ?: NEUTRAL_TINT
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(category)
            .setClassName(ai.packageName, ai.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val alias = aliases[ai.packageName]?.takeIf { usedNames.add(it.name) }
        apps[ai.packageName] = TvApp(
            packageName = ai.packageName,
            label = alias?.name ?: label,
            banner = if (alias != null) null else banner?.asImageBitmap(),
            icon = if (alias != null) null else icon?.asImageBitmap(),
            launchIntent = intent,
            isTvApp = tv,
            tint = alias?.color ?: tint,
            removable = (ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0,
            brand = alias?.brand,
        )
    }

    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        .forEach { add(it, Intent.CATEGORY_LEANBACK_LAUNCHER, tv = true) }
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .forEach { add(it, Intent.CATEGORY_LAUNCHER, tv = false) }

    return apps.values.sortedWith(compareBy({ !it.isTvApp }, { it.label.lowercase() }))
}

/**
 * A banner as an image. Some apps ship their banner in the layered format made
 * for round phone icons. Drawn the normal way, that format magnifies the
 * artwork and cuts its edges off, which is how "F-Droid" became "F-Droi". Its
 * layers are drawn here at the banner's own size instead, so all of it shows.
 */
private fun bannerBitmap(drawable: Drawable): Bitmap {
    if (drawable !is AdaptiveIconDrawable) return drawable.toBitmap(BANNER_W, BANNER_H)
    val bitmap = Bitmap.createBitmap(BANNER_W, BANNER_H, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.background?.let {
        it.setBounds(0, 0, BANNER_W, BANNER_H)
        it.draw(canvas)
    }
    drawable.foreground?.let {
        // Keep the artwork's own proportions: a square layer is centred, not stretched.
        val w = it.intrinsicWidth
        val h = it.intrinsicHeight
        if (w > 0 && h > 0) {
            val scale = minOf(BANNER_W.toFloat() / w, BANNER_H.toFloat() / h)
            val dw = (w * scale).toInt()
            val dh = (h * scale).toInt()
            it.setBounds((BANNER_W - dw) / 2, (BANNER_H - dh) / 2, (BANNER_W + dw) / 2, (BANNER_H + dh) / 2)
        } else {
            it.setBounds(0, 0, BANNER_W, BANNER_H)
        }
        it.draw(canvas)
    }
    return bitmap
}

/** System settings, opened from the top bar instead of the app rows. */
fun settingsIntent(): Intent = Intent(android.provider.Settings.ACTION_SETTINGS)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/**
 * Entries that are launchable but are not apps anyone wants on a home screen:
 * license viewers, a service's settings page, the system settings (top bar).
 */
internal fun isUtility(pkg: String, activity: String): Boolean =
    pkg in UTILITY_PACKAGES ||
        activity.contains("License", ignoreCase = true) ||
        activity.contains("ThirdParty", ignoreCase = true)

private val UTILITY_PACKAGES = setOf(
    "com.android.tv.settings",
    "com.android.settings",
    "com.google.android.tv.remote.service",
)

val NEUTRAL_TINT = Color(0xFF3B4252)

/**
 * The strongest hue in a piece of artwork: pixels vote for one of twelve hue
 * buckets, weighted by how colourful they are, and the winning bucket is
 * averaged. Grey or near-white artwork gets the neutral tint.
 */
internal fun dominantColor(source: Bitmap): Color {
    val bmp = Bitmap.createScaledBitmap(source, 24, 24, true)
    val weight = FloatArray(12)
    val sumH = FloatArray(12)
    val sumS = FloatArray(12)
    val hsv = FloatArray(3)
    for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
        val p = bmp.getPixel(x, y)
        if (android.graphics.Color.alpha(p) < 128) continue
        android.graphics.Color.colorToHSV(p, hsv)
        val w = hsv[1] * hsv[2]
        if (w < 0.12f) continue
        val b = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        weight[b] += w
        sumH[b] += hsv[0] * w
        sumS[b] += hsv[1] * w
    }
    if (bmp !== source) bmp.recycle()
    val best = weight.indices.maxByOrNull { weight[it] } ?: return NEUTRAL_TINT
    if (weight[best] < 4f) return NEUTRAL_TINT
    val hue = sumH[best] / weight[best]
    val sat = (sumS[best] / weight[best]).coerceIn(0.45f, 0.85f)
    return Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 0.75f)))
}

private const val BANNER_W = 320
private const val BANNER_H = 180
private const val ICON = 128
