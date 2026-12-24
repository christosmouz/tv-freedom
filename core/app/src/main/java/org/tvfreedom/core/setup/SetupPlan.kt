package org.tvfreedom.core.setup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.tv.LockdownActivity
import org.tvfreedom.core.store.Catalog
import org.tvfreedom.core.store.InstallState
import org.tvfreedom.core.store.Installer
import org.tvfreedom.core.store.Source
import org.tvfreedom.core.store.StoreApp
import org.tvfreedom.core.tv.TvShell

/** What people watch and use on a TV: the shelves of the page with apps. */
enum class Use(val title: String, val detail: String, val packages: List<String> = emptyList()) {
    Streaming(
        "Streaming", "Netflix, Prime Video, Disney+ and others",
        listOf("com.netflix.ninja", "com.amazon.amazonvideo.livingroom", "com.disney.disneyplus", "com.apple.atve.androidtv.appletv", "com.wbd.stream", "com.mubi"),
    ),
    YouTube(
        "YouTube and Twitch", "Without the ads",
        listOf("io.gh.reisxd.tizentube.cobalt", "com.fgl27.twitch", "org.smarttube.stable"),
    ),
    Music(
        "Music", "Spotify, TIDAL, YouTube Music",
        listOf("com.spotify.tv.android", "com.google.android.youtube.tvmusic", "com.aspiro.tidal", "com.apple.android.music", "com.amazon.music.tv"),
    ),
    Live("Live TV", "Channels and sport", listOf("tv.pluto.android", "com.dazn", "ar.tvplayer.tv")),
    Games(
        "Games", "From a PC or a game service",
        listOf("com.limelight", "com.valvesoftware.steamlink", "com.nvidia.geforcenow", "psplay.grill.com"),
    ),
    Send(
        "Sending things to the TV", "Video, music and files from a phone or laptop",
        listOf("io.github.jqssun.airplay", "org.localsend.localsend_app"),
    ),
    Files("Files and the web", "A video player and a browser", listOf("org.videolan.vlc", "com.phlox.tvwebbrowser", "com.lonelycatgames.Xplore")),
    Server("Your own server", "Only if you run one, such as Jellyfin or Plex"),
}

/** The one app ticked before the owner has touched anything. The rest wait to be picked. */
private val TICKED = setOf("io.gh.reisxd.tizentube.cobalt")

private const val AURORA = "com.aurora.store"

class AppGroup(val title: String, val apps: List<StoreApp>)

private fun catalog(packages: List<String>) = packages.mapNotNull { pkg -> Catalog.apps.firstOrNull { it.pkg == pkg } }

/** Everything setup offers, a shelf for each use. A TV without an app store is offered one first, as many of these need it. */
fun setupApps(storeOnTv: Boolean): List<AppGroup> =
    (if (storeOnTv) emptyList() else listOf(AppGroup("An app store, for some of the others", catalog(listOf(AURORA))))) +
        Use.entries.map { use -> AppGroup(use.title, if (use == Use.Server) serverApps(null).flatMap { it.apps } else catalog(use.packages)) }

/** What people with a server at home use to reach it. [homeAssistant] comes from the F-Droid list. */
fun serverApps(homeAssistant: StoreApp?): List<AppGroup> = listOf(
    AppGroup(
        "Films, music and photos",
        catalog(listOf("org.jellyfin.androidtv", "com.plexapp.android", "tv.emby.embyatv", "app.symfonik.music.player", "nl.giejay.android.tv.immich")),
    ),
    AppGroup(
        "Your home, and a private way into it",
        listOfNotNull(homeAssistant?.copy(blurb = "Your home's controls and dashboards")) + catalog(listOf("com.wireguard.android")),
    ),
)

const val HOME_ASSISTANT = "io.homeassistant.companion.android.minimal"

/** Never put among the favorites by setup: stores, tools, and what belongs to the owner's own server. */
private val NOT_FAVORITES: Set<String> =
    serverApps(null).flatMap { g -> g.apps.map { it.pkg } }.toSet() +
        setOf(HOME_ASSISTANT, AURORA, "com.android.vending", "org.fdroid.fdroid", "com.zaneschepke.wireguardautotunnel")

private const val FAVORITES = 6

/** The top row for an owner who has not picked one: the apps they got in setup, then the other TV apps. */
fun firstFavorites(got: List<String>, onTv: List<String>): List<String> =
    (got + onTv).filter { it !in NOT_FAVORITES }.distinct().take(FAVORITES)

/**
 * The apps picked in setup and on the page for the owner's own server. They install one after
 * another in the background, so the owner can move on to the next page.
 */
object SetupApps {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var working: Job? = null

    /** What the owner ticked or unticked. An app that is not in here is as [TICKED] says. */
    private val ticks = mutableStateMapOf<String, Boolean>()

    /** Waiting for their turn, or being installed. */
    val queue = mutableStateListOf<StoreApp>()

    /** Apps whose page in the app store has been opened. */
    val opened = mutableStateListOf<String>()

    /** Everything asked for so far, in order. */
    val got = ArrayList<String>()

    fun ticked(app: StoreApp) = ticks[app.pkg] ?: (app.pkg in TICKED || app.pkg == AURORA)

    fun tick(app: StoreApp, on: Boolean) {
        ticks[app.pkg] = on
    }

    fun storeOnTv(context: Context) =
        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}")).resolveActivity(context.packageManager) != null

    fun openStore(context: Context, app: StoreApp) {
        if (app.pkg !in opened) opened += app.pkg
        got += app.pkg
        Installer.install(context, app)
    }

    fun install(context: Context, apps: List<StoreApp>) {
        val ctx = context.applicationContext
        queue += apps.filter { a -> queue.none { it.pkg == a.pkg } }
        got += apps.map { it.pkg }
        if (working?.isActive == true) return
        working = scope.launch {
            while (queue.isNotEmpty()) {
                val app = queue.first()
                try {
                    withTimeoutOrNull(MAX_WAIT) { one(ctx, app) }
                } finally {
                    queue.remove(app)
                }
            }
        }
    }

    private suspend fun one(context: Context, app: StoreApp) {
        if (here(context, app.pkg)) return
        if (TvShell.state == TvShell.State.Ready) {
            // Over the debugging link Android has nothing left to ask.
            Installer.installQuietly(context, app)
        } else {
            Installer.install(context, app)
            if (!context.packageManager.canRequestPackageInstalls()) {
                // Android's page for allowing installs is open. Carry on as soon as the owner has said yes.
                while (!context.packageManager.canRequestPackageInstalls()) delay(1_000)
                Installer.install(context, app)
            }
        }
        while (Installer.states[app.pkg].let { it != null && it !is InstallState.Failed }) delay(400)
    }

    fun here(context: Context, pkg: String) =
        runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess

    private const val MAX_WAIT = 10 * 60_000L
}

/**
 * The page that closes everything on this TV that reports home, when the app
 * has one. The privacy page then leads to it with its first button. Without
 * it that button turns off the preinstalled apps that advertise or track.
 */
val lockDownPage: ((Context) -> Unit)? = { LockdownActivity.open(it) }

/** Puts the first favorites in place. A row the owner has already picked stays as it is. */
fun Prefs.fillFavorites(apps: List<TvApp>) {
    if (!favoritesChosen) updateFavorites(firstFavorites(SetupApps.got, tvApps(apps)))
}

fun tvApps(apps: List<TvApp>) = apps.filter { it.isTvApp && it.input == null }.map { it.packageName }
