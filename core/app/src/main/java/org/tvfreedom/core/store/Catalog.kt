package org.tvfreedom.core.store

/** Where the newest release of an app is found. Always the app's own makers. */
sealed interface Source {
    /** A fixed address that always serves the newest release. */
    data class Url(val url: String) : Source

    /** The newest GitHub release; the file is picked by name for the TV's processor. */
    data class GitHub(val repo: String, val arm64: String, val arm: String? = null) : Source

    /** The version F-Droid currently suggests. */
    data class FDroid(val pkg: String) : Source

    /** A download page of the app's makers that lists the newest file by name. */
    data class Listing(val page: String, val file: String) : Source

    /**
     * Not open source and only published in app stores. Pressing it opens the
     * app's page in whichever store is on the TV: the Play Store, or Aurora
     * Store, which needs no Google account.
     */
    data object Store : Source
}

/**
 * One app the owner can install with a single press.
 *
 * [cert] is the SHA-256 of the certificate the app's makers sign with, read
 * from their own release on 2026-12-06. A download signed by anyone else is
 * refused, so a hijacked release page cannot push a fake app onto the TV.
 */
data class StoreApp(
    val pkg: String,
    val name: String,
    val blurb: String,
    val group: String,
    val source: Source,
    val cert: String,
    /** False for apps that only turn up in a search, to keep the page short. */
    val listed: Boolean = true,
)

/**
 * The apps tv-freedom suggests. Every entry it downloads itself is open
 * source and has a TV interface, and was installed and opened on a test TV
 * before it was listed. Two are not there yet: for LocalSend and WG Tunnel
 * the TV launcher and the signer were read from the release file, and the
 * install has still to be run. [Source.Store] entries are the closed apps
 * people expect on a TV; those are fetched by a store, never by tv-freedom.
 * Each one is the TV edition of the app, checked against its store page on
 * 2026-12-06.
 */
object Catalog {
    private fun gh(repo: String, file: String) = Source.Url("https://github.com/$repo/releases/latest/download/$file")

    private fun store(pkg: String, name: String, blurb: String, group: String = SEARCH_ONLY) =
        StoreApp(pkg, name, blurb, group, Source.Store, "", listed = group != SEARCH_ONLY)

    private const val SEARCH_ONLY = "From your app store"

    val apps = listOf(
        StoreApp(
            "io.gh.reisxd.tizentube.cobalt", "TizenTube", "YouTube without ads or sponsor segments", "Watch",
            Source.GitHub("reisxd/TizenTubeCobalt", arm64 = """cobalt-arm64\.apk""", arm = """cobalt-arm\.apk"""),
            "378ea3935af1b95c32f6ce193f4ff7f420cdc2d7160c8c866d28d6a91042ec9a",
        ),
        StoreApp(
            "org.smarttube.stable", "SmartTube", "Another ad-free YouTube, with its own player", "Watch",
            Source.GitHub(
                "yuliskov/SmartTube",
                arm64 = """SmartTube_stable_.*_arm64-v8a\.apk""",
                arm = """SmartTube_stable_.*_armeabi-v7a\.apk""",
            ),
            "109735aa24fe85e2e1623ebb3b1ecc4bf4263f4c6374e4411d646bfa2eda482a",
        ),
        StoreApp(
            "org.jellyfin.androidtv", "Jellyfin", "Your own films, shows and music from your server", "Watch",
            Source.GitHub("jellyfin/jellyfin-androidtv", arm64 = """jellyfin-androidtv-v.*-release\.apk"""),
            "d881796ed2a67ff6ef9f676828723c6b1fa18e09388962cba4abc4a594a69131",
        ),
        StoreApp(
            "com.fgl27.twitch", "SmartTwitchTV", "Twitch, built for the remote", "Watch",
            Source.GitHub("fgl27/SmartTwitchTV", arm64 = """SmartTV_twitch_.*\.apk"""),
            "838d9d90b5bcaa89c7376948b0d8da141c2d0cbba3b983b02a0c443dd63744d9",
        ),
        store("org.videolan.vlc", "VLC", "Plays any video or music file", "Watch"),
        store("com.plexapp.android", "Plex", "Your own films and shows from a Plex server", "Watch"),
        store("com.netflix.ninja", "Netflix", "Films and series", "Streaming"),
        store("com.amazon.amazonvideo.livingroom", "Prime Video", "Films, series and sport", "Streaming"),
        store("com.disney.disneyplus", "Disney+", "Disney, Pixar, Marvel and Star Wars", "Streaming"),
        store("com.apple.atve.androidtv.appletv", "Apple TV", "Apple's films and series", "Streaming"),
        store("com.wbd.stream", "HBO Max", "HBO series and Warner films", "Streaming"),
        store("com.spotify.tv.android", "Spotify", "Music and podcasts", "Listen"),
        store("app.symfonik.music.player", "Symfonium", "Music from your Navidrome, Jellyfin or Plex server", "Listen"),
        StoreApp(
            "nl.giejay.android.tv.immich", "Immich", "Your photo library from your Immich server", "Home",
            Source.GitHub("giejay/Immich-Android-TV", arm64 = """ImmichTV-.*\.apk"""),
            "7a93fe91a13acf08b6a03ac30dba58eebf0b6d6641fabd945afb0e8554d39866",
        ),
        StoreApp(
            "com.neilturner.aerialviews", "Aerial Views", "Slow aerial films as a screensaver", "Home",
            Source.GitHub("theothernt/AerialViews", arm64 = """aerial-views-.*\.apk"""),
            "383b3b2df6d2b17cec60542c576408b0deae502f37749eb5ac7fef2f206fa51b",
        ),
        StoreApp(
            "com.limelight", "Moonlight", "Play your PC's games on the TV", "Play",
            gh("moonlight-stream/moonlight-android", "app-nonRoot-release.apk"),
            "d6ce3a4df15060fe488fe52441a549dee4ba199b36e2cb1ed9085cca8bfa1aca",
        ),
        store("com.valvesoftware.steamlink", "Steam Link", "Play your Steam games on the TV", "Play"),
        store("com.nvidia.geforcenow", "GeForce NOW", "Play PC games from Nvidia's servers", "Play"),
        StoreApp(
            "io.github.jqssun.airplay", "AirPlay receiver", "Send video, music or your screen from an iPhone, iPad or Mac", "Tools",
            gh("jqssun/android-airplay-server", "app-release.apk"),
            "64ca1fa39ddf9e0e89c57d73fb681d2a5b35ae20f071771e2eb401b5032ef1a9",
        ),
        StoreApp(
            "com.phlox.tvwebbrowser", "TV Bro", "A web browser that works with a remote", "Tools",
            Source.GitHub("truefedex/tv-bro", arm64 = """tvbro-.*-generic-geckoExcluded\.apk"""),
            "1e5124be7e7fcb7a6462b47a42a8567863c6fccc6fe7708cd278be4f43047c75",
        ),
        StoreApp(
            "org.localsend.localsend_app", "LocalSend", "Send files to the TV from a phone or computer", "Tools",
            Source.GitHub("localsend/localsend", arm64 = """LocalSend-.*-android-arm64v8\.apk""", arm = """LocalSend-.*-android-arm32v7\.apk"""),
            "3220c353a73cfbd0c2f3052471c445324cf452bcba26de1c473a52fe5c44e1d6",
        ),
        StoreApp(
            "com.wireguard.android", "WireGuard", "Connects the TV to your own VPN", "Tools",
            Source.Listing("https://download.wireguard.com/android-client/", """com\.wireguard\.android-[0-9.]+\.apk"""),
            "84a13fa2c4e0064b0c11654b8a86574b7a9b9352a3834cee32455b061c3d4127",
        ),
        StoreApp(
            "org.fdroid.fdroid", "F-Droid", "A store with thousands of open-source apps", "More apps",
            Source.Url("https://f-droid.org/F-Droid.apk"),
            "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab",
        ),
        StoreApp(
            "com.aurora.store", "Aurora Store", "Play Store apps without a Google account", "More apps",
            Source.FDroid("com.aurora.store"),
            "5c83c7672b929955dc0a1db89a5e6ae4389e2eae7ec939956041694e5815f532",
        ),
        // Found by searching only.
        store("com.google.android.youtube.tv", "YouTube", "The official app, with ads"),
        store("com.google.android.youtube.tvmusic", "YouTube Music", "Music and videos"),
        store("tv.twitch.android.app", "Twitch", "The official app"),
        store("com.crunchyroll.crunchyroid", "Crunchyroll", "Anime"),
        store("com.cbs.ott", "Paramount+", "Films, series and sport"),
        store("com.hulu.livingroomplus", "Hulu", "Series and films"),
        store("com.peacocktv.peacockandroid", "Peacock", "Series, films and sport"),
        store("tv.pluto.android", "Pluto TV", "Free live channels"),
        store("com.tubitv", "Tubi", "Free films and series"),
        store("com.mubi", "MUBI", "Hand-picked cinema"),
        store("com.dazn", "DAZN", "Live sport"),
        store("com.stremio.one", "Stremio", "One place for films and series"),
        store("com.aspiro.tidal", "TIDAL", "Music"),
        store("com.amazon.music.tv", "Amazon Music", "Music and podcasts"),
        store("tv.emby.embyatv", "Emby", "Your own films and shows from an Emby server"),
        store("com.apple.android.music", "Apple Music", "Music"),
        store("ar.tvplayer.tv", "TiviMate", "Plays TV channel lists from your provider"),
        store("psplay.grill.com", "PXPlay", "Play your PlayStation on the TV"),
        store("com.esaba.downloader", "Downloader", "Fetches a file from a web address"),
        store("com.lonelycatgames.Xplore", "X-plore", "File manager"),
        store("com.yablio.sendfilestotv", "Send files to TV", "Send files to the TV from a phone"),
        StoreApp(
            "com.zaneschepke.wireguardautotunnel", "WG Tunnel", "WireGuard that connects by itself, with rules per network", "Tools",
            Source.GitHub("wgtunnel/android", arm64 = """wgtunnel-standalone-v.*-arm64\.apk""", arm = """wgtunnel-standalone-v.*-armv7\.apk"""),
            "5204d82e766e8aa14dcbb06dc70aebae2bdd812d4d6203cd521a8a685d7d3d80",
            listed = false,
        ),
    )
}
