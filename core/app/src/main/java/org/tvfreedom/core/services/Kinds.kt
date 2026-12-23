package org.tvfreedom.core.services

import androidx.compose.ui.graphics.vector.ImageVector
import org.tvfreedom.core.ui.Glyphs

/** A kind of server people run at home, how to tell it apart, and the apps that go with it. */
internal class Kind(
    val id: String,
    val name: String,
    val glyph: ImageVector,
    /** Where it usually answers. */
    val port: Int,
    /** Apps that open it better than a browser does, best first. */
    val apps: List<String> = emptyList(),
    /** An address that answers with [says] and nothing else does. Empty: go by the page's title. */
    val asks: String = "",
    val says: String = name,
)

internal object Kinds {
    val all = listOf(
        Kind("jellyfin", "Jellyfin", Glyphs.Film, 8096, listOf("org.jellyfin.androidtv", "com.github.damontecres.wholphin"), "/System/Info/Public", "Jellyfin"),
        Kind("emby", "Emby", Glyphs.Film, 8096, listOf("tv.emby.embyatv")),
        Kind("plex", "Plex", Glyphs.Film, 32400, listOf("com.plexapp.android"), "/identity", "MediaContainer"),
        Kind(
            "homeassistant", "Home Assistant", Glyphs.House, 8123,
            listOf("io.homeassistant.companion.android.minimal", "io.homeassistant.companion.android"),
        ),
        Kind("immich", "Immich", Glyphs.Photos, 2283, listOf("nl.giejay.android.tv.immich"), "/api/server/ping", "pong"),
        Kind("photoprism", "PhotoPrism", Glyphs.Photos, 2342, listOf("ua.com.radiokot.photoprism")),
        Kind("nextcloud", "Nextcloud", Glyphs.Cloud, 443, listOf("site.leos.apps.lespas")),
        Kind("navidrome", "Navidrome", Glyphs.Music, 4533, listOf("com.craftworks.music", "app.symfonik.music.player")),
        Kind("musicassistant", "Music Assistant", Glyphs.Music, 8095, listOf("net.asksakis.massdroidv2.tv")),
        Kind("audiobookshelf", "Audiobookshelf", Glyphs.Book, 13378),
        Kind("dispatcharr", "Dispatcharr", Glyphs.LiveTv, 9191, listOf("com.aeriotv.android")),
        Kind("seerr", "Jellyseerr", Glyphs.Search, 5055, says = "seerr"),
        Kind("frigate", "Frigate", Glyphs.Camera, 5000),
        Kind("synology", "Synology", Glyphs.Server, 5001),
        Kind("proxmox", "Proxmox", Glyphs.Server, 8006),
        Kind("portainer", "Portainer", Glyphs.Box, 9443),
        Kind("grafana", "Grafana", Glyphs.Chart, 3000),
        Kind("uptimekuma", "Uptime Kuma", Glyphs.Chart, 3001),
        Kind("adguard", "AdGuard Home", Glyphs.Shield, 80, says = "AdGuard"),
        Kind("pihole", "Pi-hole", Glyphs.Shield, 80),
        Kind("cockpit", "Cockpit", Glyphs.Dashboard, 9090),
    )

    /** The doors tried when the owner asks to look around. */
    val ports = (all.map { it.port } + 8080).distinct().sorted()

    /** Ports that speak https, when an address names only the port. */
    val secure = setOf(443, 5001, 8006, 8443, 9443)

    fun byId(id: String) = all.firstOrNull { it.id == id }

    /** The kind that usually answers at a port nothing else is known for. */
    fun byPort(port: Int) = all.singleOrNull { it.port == port && port !in setOf(80, 443) }

    /** The kind a page's title gives away. */
    fun byTitle(title: String) = all.firstOrNull { title.contains(it.says, ignoreCase = true) && it.asks.isEmpty() || title.contains(it.name, ignoreCase = true) }
}
