package org.tvfreedom.core.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.style

/**
 * The pictures of apps that are not installed yet. The ones tv-freedom lists
 * ship inside the app, so looking around sends nothing anywhere. An owner's
 * repository names its icons in its signed list: those are fetched from the
 * repository as rows come into view, checked, and kept.
 */
internal object AppPictures {
    private const val EDGE = 128
    private const val MAX_FILE = 1 shl 20
    private val kept = LruCache<String, ImageBitmap>(120)
    private val none = HashSet<String>()
    private val few = Semaphore(3)

    private fun key(app: StoreApp) = (app.source as? Source.Repo)?.id.orEmpty() + app.pkg

    fun ready(app: StoreApp): ImageBitmap? = kept[key(app)]

    suspend fun load(context: Context, app: StoreApp): ImageBitmap? {
        val key = key(app)
        kept[key]?.let { return it }
        if (synchronized(none) { key in none }) return null
        val image = few.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.assets.open("icons/${app.pkg}.webp").use(BitmapFactory::decodeStream)
                }.getOrNull() ?: (app.source as? Source.Repo)?.let { runCatching { fetched(context, it) }.getOrNull() }
            }
        }?.asImageBitmap()
        if (image != null) kept.put(key, image) else synchronized(none) { none += key }
        return image
    }

    private fun fetched(context: Context, source: Source.Repo): Bitmap? {
        val app = Sources.entryFor(source) ?: return null
        val from = Sources.list.firstOrNull { it.id == source.id } ?: return null
        if (app.icon.isEmpty() || !Regex("[0-9a-f]{64}").matches(app.iconSha256)) return null
        val file = Sources.iconFile(context, source.id, app.iconSha256)
        val bytes = if (file.exists()) file.readBytes() else {
            val b = Fetch.bytes(from.address + app.icon, MAX_FILE) ?: return null
            if (sha256(b) != app.iconSha256) return null
            file.parentFile?.mkdirs()
            file.writeBytes(b)
            b
        }
        return small(bytes, EDGE)
    }

    /** Decodes a picture from somewhere else at about [edge] pixels, whatever size it claims to be. */
    fun small(bytes: ByteArray, edge: Int): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth !in 1..4096 || size.outHeight !in 1..4096) return null
        var by = 1
        while (minOf(size.outWidth, size.outHeight) / (by * 2) >= edge) by *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = by })
    }
}

/** An app's own icon, or its first letter while there is none. */
@Composable
internal fun AppPicture(app: StoreApp, installed: TvApp?, size: Dp = 48.dp) {
    val context = LocalContext.current
    val image by produceState(AppPictures.ready(app), app.pkg) { if (value == null) value = AppPictures.load(context, app) }
    Letterbox(image ?: installed?.icon, app.name, size)
}

/** A picture with rounded corners, or a letter on a quiet colour of its own. */
@Composable
internal fun Letterbox(image: ImageBitmap?, name: String, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)), contentAlignment = Alignment.Center) {
        if (image != null) Image(image, null, Modifier.fillMaxSize()) else {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(colours(name))), contentAlignment = Alignment.Center) {
                Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", style = Tokens.Type.Title3.style(Color.White))
            }
        }
    }
}

/** Two warm colours picked by a name, the same ones every time. */
internal fun colours(name: String): List<Color> {
    val pairs = listOf(
        0xFFE0653A to 0xFF9C2F52, 0xFFD98A2B to 0xFFA8452F, 0xFFB5507F to 0xFF5F3A8C, 0xFF3E8E8A to 0xFF2B5B86,
        0xFF6A72C9 to 0xFF6B3F8F, 0xFF7E9A3C to 0xFF2F7358, 0xFFC95757 to 0xFF7D3560, 0xFF4C88B8 to 0xFF3E4F96,
    )
    val (a, b) = pairs[Math.floorMod(name.hashCode(), pairs.size)]
    return listOf(Color(a), Color(b))
}
