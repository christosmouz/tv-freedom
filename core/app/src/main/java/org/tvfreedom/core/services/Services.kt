package org.tvfreedom.core.services

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import org.tvfreedom.core.store.AppPictures
import org.tvfreedom.core.store.JsonStream
import org.tvfreedom.core.store.list
import org.tvfreedom.core.store.str
import java.io.File
import java.net.URI
import java.util.UUID

/** Work that goes on when its page is closed, such as fetching a new service's icon. */
internal val Work = MainScope()

/** Something the owner runs and wants to reach from the TV. */
data class Service(
    val id: String,
    val name: String,
    val address: String,
    /** What it is, from [Kinds], when that is known. */
    val kind: String = "",
    /** Open the web page even when an app for it is installed. */
    val inBrowser: Boolean = false,
)

/**
 * The owner's own services. They are on their own page and nowhere else: not
 * on Home, not counted in Settings, not offered to the phone remote. Kept on
 * the TV only, and left out of backups.
 */
object Services {
    val list = mutableStateListOf<Service>()
    private var loaded = false
    private val icons = LruCache<String, ImageBitmap>(48)

    private fun folder(context: Context) = File(context.noBackupFilesDir, "services").apply { mkdirs() }
    private fun iconFile(context: Context, id: String) = File(folder(context), "$id.webp")

    suspend fun load(context: Context) {
        if (loaded) return
        val kept = withContext(Dispatchers.IO) { read(File(folder(context), "services.json")) }
        if (loaded) return
        loaded = true
        list.addAll(kept)
    }

    internal fun read(file: File): List<Service> = runCatching {
        JsonStream.parse(file.readText()).list("services").map {
            Service(it.str("id"), it.str("name"), it.str("address"), it.str("kind"), it.str("open") == "browser")
        }.filter { it.id.isNotEmpty() && it.address.startsWith("http") }
    }.getOrDefault(emptyList())

    internal fun write(file: File, services: List<Service>) {
        val text = JsonStream.write(
            mapOf(
                "services" to services.map {
                    mapOf("id" to it.id, "name" to it.name, "address" to it.address, "kind" to it.kind, "open" to if (it.inBrowser) "browser" else "")
                },
            ),
        )
        val next = File(file.path + ".new")
        next.writeText(text)
        if (!next.renameTo(file)) next.delete()
    }

    private suspend fun save(context: Context) {
        val now = list.toList()
        withContext(Dispatchers.IO) { synchronized(this@Services) { write(File(folder(context), "services.json"), now) } }
    }

    /** Adds a service, then asks it once for its name and icon. */
    suspend fun add(context: Context, name: String, address: String, kind: String = "") {
        val service = Service(UUID.randomUUID().toString(), name.ifBlank { URI(address).host }, address, kind)
        list += service
        save(context)
        introduce(context, service.id, named = name.isNotBlank())
    }

    private suspend fun introduce(context: Context, id: String, named: Boolean) {
        val service = list.firstOrNull { it.id == id } ?: return
        val about = withContext(Dispatchers.IO) {
            val seen = Probe.look(service.address)
            Probe.icon(service.address, seen)?.let { AppPictures.small(it, 128) }?.let { b ->
                iconFile(context, id).outputStream().use {
                    @Suppress("DEPRECATION")
                    b.compress(Bitmap.CompressFormat.WEBP, 90, it)
                }
                icons.put(id, b.asImageBitmap())
            }
            seen
        }
        val at = list.indexOfFirst { it.id == id }
        if (at < 0) return
        val kind = Kinds.byId(about.kind)
        list[at] = list[at].let {
            it.copy(kind = it.kind.ifEmpty { about.kind }, name = if (named) it.name else (kind?.name ?: about.title).ifEmpty { it.name })
        }
        save(context)
    }

    suspend fun change(context: Context, service: Service) {
        val at = list.indexOfFirst { it.id == service.id }
        if (at < 0) return
        val moved = list[at].address != service.address
        list[at] = if (moved) service.copy(kind = "") else service
        if (moved) forgetIcon(context, service.id)
        save(context)
        if (moved) introduce(context, service.id, named = true)
    }

    suspend fun move(context: Context, id: String, by: Int) {
        val at = list.indexOfFirst { it.id == id }
        val to = at + by
        if (at < 0 || to !in list.indices) return
        list.add(to, list.removeAt(at))
        save(context)
    }

    suspend fun remove(context: Context, id: String) {
        list.removeAll { it.id == id }
        forgetIcon(context, id)
        save(context)
    }

    private suspend fun forgetIcon(context: Context, id: String) {
        icons.remove(id)
        withContext(Dispatchers.IO) { iconFile(context, id).delete() }
    }

    /** The icon the service itself gave, once kept. */
    suspend fun icon(context: Context, id: String): ImageBitmap? = icons[id] ?: withContext(Dispatchers.IO) {
        runCatching { BitmapFactory.decodeFile(iconFile(context, id).path) }.getOrNull()?.asImageBitmap()
    }?.also { icons.put(id, it) }

    /** The installed app that goes with a service, if there is one and the owner wants it. */
    fun appFor(service: Service, installed: Set<String>): String? =
        if (service.inBrowser) null else Kinds.byId(service.kind)?.apps?.firstOrNull { it in installed }
}
