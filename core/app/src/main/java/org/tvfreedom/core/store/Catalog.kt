package org.tvfreedom.core.store

/** Where the newest release of an app is found. Always the app's own makers. */
sealed interface Source {
    /** A fixed address that always serves the newest release. [version], when there is one, answers with its version number. */
    data class Url(val url: String, val version: String? = null) : Source

    /**
     * The newest GitHub release; the file is picked by name for the TV's
     * processor. With [early], releases marked as a preview count too: GitHub
     * leaves those out of its own "latest".
     */
    data class GitHub(val repo: String, val arm64: String, val arm: String? = null, val early: Boolean = false) : Source

    /** The version F-Droid currently suggests. */
    data class FDroid(val pkg: String) : Source

    /** A download page of the app's makers that lists the newest file by name. */
    data class Listing(val page: String, val file: String, val arm: String? = null) : Source

    /** An app in a repository the owner added, see [Sources]. */
    data class Repo(val id: String, val pkg: String) : Source

    /** The newest release on a project's page the owner added. The file is picked by its name. */
    data class Page(val forge: Forge, val site: String, val project: String) : Source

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
 * from their own release file, last on 2026-12-23. A download signed by anyone else is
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
    /** Roughly how large the download is, in megabytes. Zero when nobody knows. */
    val mb: Int = 0,
    /** Other headings of Get apps it belongs under, besides [group]. */
    val also: List<String> = emptyList(),
)

/** The headings of Get apps. */
object Shelf {
    const val SERVER = "Your own server"
    const val VIDEO = "Video"
    const val LIVE = "Live TV"
    const val STREAMING = "Streaming"
    const val MUSIC = "Music"
    const val GAMES = "Games"
    const val BROWSERS = "Browsers"
    const val TOOLS = "Files and tools"
    const val HOME = "Home and photos"
    const val STORES = "More apps"

    /** In the order they are shown. */
    val all = listOf(VIDEO, STREAMING, LIVE, MUSIC, GAMES, BROWSERS, TOOLS, HOME, SERVER, STORES)

    /** [SERVER] is long, and most of it lives under another heading too: what people open most comes first. */
    val atHome = listOf(SERVER, HOME, MUSIC, LIVE, VIDEO, GAMES, TOOLS)
}

/**
 * The apps tv-freedom suggests. Every entry it downloads itself is open
 * source, comes from its makers or F-Droid, runs on a 32-bit TV with Android
 * 12, and was opened and moved through with a remote's keys on a test TV
 * before it was listed. Some were read but not opened: LocalSend, WG Tunnel
 * and the home server apps added on 2026-12-24 (Moonfin, SeerrTV, Materialious,
 * Tvheadend Player, JellyBox, Klangbild, Books, Argosy, bVNC, aRDP, OpenVPN,
 * SSHBorg, Termux, Opah, Cams, openHAB). [Source.Store] entries are the apps
 * people expect on a TV that only a store has; those are fetched by a store,
 * never by tv-freedom. Each one is the TV edition of the app, checked against
 * its store page on 2026-12-06 or 2026-12-24.
 */
object Catalog {
    private fun gh(repo: String, file: String) = Source.Url("https://github.com/$repo/releases/latest/download/$file")

    private fun store(pkg: String, name: String, blurb: String, group: String = SEARCH_ONLY, also: List<String> = emptyList()) =
        StoreApp(pkg, name, blurb, group, Source.Store, "", listed = group != SEARCH_ONLY, also = also)

    private const val SEARCH_ONLY = "From your app store"

    val apps = listOf(
        StoreApp(
            "io.gh.reisxd.tizentube.cobalt", "TizenTube", "YouTube without ads or sponsor segments", Shelf.VIDEO,
            Source.GitHub("reisxd/TizenTubeCobalt", arm64 = """cobalt-arm64\.apk""", arm = """cobalt-arm\.apk"""),
            "378ea3935af1b95c32f6ce193f4ff7f420cdc2d7160c8c866d28d6a91042ec9a",
            mb = 81,
        ),
        StoreApp(
            "org.smarttube.stable", "SmartTube", "Another ad-free YouTube, with its own player", Shelf.VIDEO,
            Source.GitHub("yuliskov/SmartTube", arm64 = """SmartTube_stable_.*_arm64-v8a\.apk""", arm = """SmartTube_stable_.*_armeabi-v7a\.apk"""),
            "109735aa24fe85e2e1623ebb3b1ecc4bf4263f4c6374e4411d646bfa2eda482a",
            mb = 26,
        ),
        StoreApp(
            "org.videolan.vlc", "VLC", "Plays any video or music file, also from a shared folder", Shelf.VIDEO,
            Source.Listing("https://get.videolan.org/vlc-android/last/", """VLC-Android-[0-9.]+-arm64-v8a\.apk""", arm = """VLC-Android-[0-9.]+-armeabi-v7a\.apk"""),
            "c8768d2cea0c4b622e419b4b4715981946821e4ebc035fb41776cad395a7f68e",
            mb = 47, also = listOf(Shelf.TOOLS, Shelf.SERVER),
        ),
        StoreApp(
            "org.courville.nova", "NOVA Video Player", "Films and shows from a USB drive or shared folder, with posters", Shelf.VIDEO,
            Source.GitHub("nova-video-player/aos-AVP", arm64 = """org\.courville\.nova-.*-arm64-v8a-release\.apk""", arm = """org\.courville\.nova-.*-armeabi-v7a-release\.apk"""),
            "05af6804bcad9e7e6d22d2ffc39fca1857a4aeb4385097cad91b11e5bac1f615",
            mb = 31, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.fgl27.twitch", "SmartTwitchTV", "Twitch, built for the remote", Shelf.VIDEO,
            Source.GitHub("fgl27/SmartTwitchTV", arm64 = """SmartTV_twitch_.*\.apk"""),
            "838d9d90b5bcaa89c7376948b0d8da141c2d0cbba3b983b02a0c443dd63744d9",
            mb = 4,
        ),
        StoreApp(
            "dev.anilbeesetti.nextplayer", "Next Player", "A simple player for the videos on the TV", Shelf.VIDEO,
            Source.GitHub("anilbeesetti/nextplayer", arm64 = """nextplayer-v.*-arm64-v8a\.apk""", arm = """nextplayer-v.*-armeabi-v7a\.apk"""),
            "d37cabf3676cf58224fb242c8dd209129d05880379295faaa6d0fb607bec131b",
            mb = 20,
        ),
        StoreApp(
            "is.xyz.mpv", "mpv", "A plain player for files and links, for people who like settings", Shelf.VIDEO,
            Source.GitHub("mpv-android/mpv-android", arm64 = """app-default-arm64-v8a-release\.apk""", arm = """app-default-armeabi-v7a-release\.apk"""),
            "fae7f9d02385cc24d96e88436603e23ea6aec7649ad1250abbb4837daab82fff",
            mb = 31,
        ),
        StoreApp(
            "us.materialio.app.tv", "Materialious", "YouTube without ads, also through your own Invidious server", Shelf.VIDEO,
            Source.GitHub("Materialious/Materialious", arm64 = """app-arm64-v8a-release-tv-signed\.apk""", arm = """app-armeabi-v7a-release-tv-signed\.apk"""),
            "881c3469cb549cf6ef4a575ed708772fd5924e962f390af2bb8cbb5d59f77b09",
            mb = 55, also = listOf(Shelf.SERVER),
        ),

        store("com.netflix.ninja", "Netflix", "Films and series", Shelf.STREAMING),
        store("com.amazon.amazonvideo.livingroom", "Prime Video", "Films, series and sport", Shelf.STREAMING),
        store("com.disney.disneyplus", "Disney+", "Disney, Pixar, Marvel and Star Wars", Shelf.STREAMING),
        store("com.apple.atve.androidtv.appletv", "Apple TV", "Apple's films and series", Shelf.STREAMING),
        store("com.wbd.stream", "HBO Max", "HBO series and Warner films", Shelf.STREAMING),

        StoreApp(
            "app.opentv", "OpenTV", "Plays the TV channel lists you already have, with a guide", Shelf.LIVE,
            gh("opentvproject/opentv", "opentv.apk"),
            "6cde8138856a8b1420da82a5f39fb75e39ec3e3e85bbfec09c0891319253e527",
            mb = 12,
        ),
        StoreApp(
            "com.aeriotv.android", "AerioTV", "Live TV from your Dispatcharr server or your own channel list", Shelf.LIVE,
            Source.GitHub("jonzey231/AerioTV-Android", arm64 = """AerioTV-[0-9.]+\.apk"""),
            "ab94078f621e6b65b75d1bf1f49a1b2fd657cc6629eb4729cae5e74d280df005",
            mb = 14, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "tv.own.owntv", "OwnTV", "Another player for your own channel lists", Shelf.LIVE,
            gh("ahXN00/OwnTV", "OwnTV.apk"),
            "e8fbd2f2f7d0823fa78752cf24ce67f44656d6a6d5174e317acab5ac25652ce7",
            mb = 63,
        ),
        StoreApp(
            "at.bernhardberger.tvhplayer", "Tvheadend Player", "Live TV, the guide and recordings from your Tvheadend server", Shelf.LIVE,
            Source.GitHub("bernhardberger/tvheadend-player", arm64 = """tvheadend-player-[0-9.]+-play\.apk"""),
            "1e184862f5bba2d1c8406d6a7a79657ff3a73d258c1e1b75fa25025875e5abc9",
            mb = 18, also = listOf(Shelf.SERVER),
        ),
        store("com.silicondust.view", "HDHomeRun", "Live TV from the HDHomeRun tuner in your home", Shelf.LIVE, also = listOf(Shelf.SERVER)),

        store("com.spotify.tv.android", "Spotify", "Music and podcasts", Shelf.MUSIC),
        StoreApp(
            "com.armanmaurya.internetradio", "Internet Radio", "Thousands of radio stations from all over the world", Shelf.MUSIC,
            Source.FDroid("com.armanmaurya.internetradio"),
            "cea0d7863936fda44846d3701f47076ee5b0c7fef337712d1785a98795fbba95",
            mb = 20,
        ),
        StoreApp(
            "com.craftworks.music", "Chora", "Music from your Navidrome or Subsonic server", Shelf.MUSIC,
            Source.GitHub("CraftWorksMC/Chora", arm64 = """Chora-v.*-Release\.apk"""),
            "e9bb5b8ae10a9bea918b34148d6de6666321660b9cc7e29e29ea81d9133e8d66",
            mb = 5, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "net.asksakis.massdroidv2.tv", "MassDroid TV", "Music from your Music Assistant server, on any speaker at home", Shelf.MUSIC,
            Source.FDroid("net.asksakis.massdroidv2.tv"),
            "dc753bb1448a837f4fc3731a477b3e2b3f1c81b611eec784dfdc950d5816ddf1",
            mb = 7, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.prodigytech.jellybox", "JellyBox Player", "Music from your Jellyfin, Navidrome or Emby server", Shelf.MUSIC,
            Source.GitHub("avdept/JellyBoxPlayer", arm64 = """jellybox-universal\.apk"""),
            "109b7698d0d0b7c151ce3ebc41a27a8aa7c966049056c402ada9939471b5ce94",
            mb = 100, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "io.github.hazymorning.klangbild", "Klangbild", "Shows the song playing at home, from your Home Assistant", Shelf.MUSIC,
            Source.GitHub("hazymorning/Klangbild", arm64 = """klangbild\.apk"""),
            "e3d57a179f6cf4b6841cb06302bcba7612ee72853f7f9006b09ee15d07f79740",
            mb = 4, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.amalkrishna.books", "Books", "Audiobooks from your Audiobookshelf server", Shelf.MUSIC,
            Source.GitHub("AmalkrishnaAS/tv-books", arm64 = """books-[0-9.]+\.apk"""),
            "63cb5a872cd414ed0aa1019de16d4494ed93fab66db179b30eef4207ff1b4681",
            mb = 1, also = listOf(Shelf.SERVER),
        ),
        store("app.symfonik.music.player", "Symfonium", "Music from your Navidrome, Jellyfin or Plex server", Shelf.MUSIC, also = listOf(Shelf.SERVER)),

        StoreApp(
            "com.limelight", "Moonlight", "Play your PC's games on the TV", Shelf.GAMES,
            gh("moonlight-stream/moonlight-android", "app-nonRoot-release.apk"),
            "d6ce3a4df15060fe488fe52441a549dee4ba199b36e2cb1ed9085cca8bfa1aca",
            mb = 11, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.swordfish.lemuroid", "Lemuroid", "Plays the old console games you own", Shelf.GAMES,
            Source.GitHub("Swordfish90/Lemuroid", arm64 = """lemuroid-app-free-dynamic-release\.apk"""),
            "4fa1cb59ea4d8ca8555315eba215205f667975ba8985bbe736904f21bfebbeaf",
            mb = 12,
        ),
        StoreApp(
            "com.limelight.noir", "Artemis", "Moonlight with more settings, made for Apollo", Shelf.GAMES,
            gh("ClassicOldSong/moonlight-android", "artemis-nonRoot_game-release.apk"),
            "d06f9a5fadeddef3910b1506e7a24d1c628ce42e72ba3660340dbb9f5dea81d6",
            mb = 12,
        ),
        StoreApp(
            "com.nendo.argosy", "Argosy", "Old console games from your RomM server. Best with a gamepad", Shelf.GAMES,
            Source.GitHub("rommapp/argosy-launcher", arm64 = """argosy-v[0-9.]+-arm64\.apk""", arm = """argosy-v[0-9.]+-arm32\.apk"""),
            "3033353026d56a8f808bca5112a576f944a17aef25e2d0ed39b805f535f22e6d",
            mb = 30, also = listOf(Shelf.SERVER),
        ),
        store("com.valvesoftware.steamlink", "Steam Link", "Play your Steam games on the TV", Shelf.GAMES),
        store("com.nvidia.geforcenow", "GeForce NOW", "Play PC games from Nvidia's servers", Shelf.GAMES),

        StoreApp(
            "com.phlox.tvwebbrowser", "TV Bro", "A web browser that works with a remote", Shelf.BROWSERS,
            Source.GitHub("truefedex/tv-bro", arm64 = """tvbro-.*-generic-geckoExcluded\.apk"""),
            "1e5124be7e7fcb7a6462b47a42a8567863c6fccc6fe7708cd278be4f43047c75",
            mb = 4,
        ),
        StoreApp(
            "com.phlox.tvwebbrowser.gecko", "TV Bro with Gecko", "TV Bro with Firefox's engine, for sites that fail in the other one", Shelf.BROWSERS,
            Source.GitHub("truefedex/tv-bro", arm64 = """tvbro-.*-generic-geckoIncluded-arm64-v8a\.apk""", arm = """tvbro-.*-generic-geckoIncluded-armeabi-v7a\.apk"""),
            "5aa54ff8346c6aa7659cd6330a3f6fb3ca6971f67f2da42f90909024986f6540",
            mb = 156,
        ),
        StoreApp(
            "net.slions.fulguris.full.fdroid", "Fulguris", "A browser with tabs you can save, best with a mouse", Shelf.BROWSERS,
            Source.FDroid("net.slions.fulguris.full.fdroid"),
            "66958f3366388c23ca1a3cbfd91545cca4abf3e79edaab4fe988213e392b07a1",
            mb = 9,
        ),

        StoreApp(
            "me.zhanghai.android.files", "Material Files", "Files on the TV and in shared folders on your network", Shelf.TOOLS,
            Source.GitHub("zhanghai/MaterialFiles", arm64 = """app-release-universal\.apk"""),
            "873b9b60c77cf7f3cd5fae66d0fe112c4a86973e118ee8a29c346c4c673c97f0",
            mb = 14, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "org.localsend.localsend_app", "LocalSend", "Send files to the TV from a phone or computer", Shelf.TOOLS,
            Source.GitHub("localsend/localsend", arm64 = """LocalSend-.*-android-arm64v8\.apk""", arm = """LocalSend-.*-android-arm32v7\.apk"""),
            "3220c353a73cfbd0c2f3052471c445324cf452bcba26de1c473a52fe5c44e1d6",
            mb = 40,
        ),
        StoreApp(
            "io.github.jqssun.airplay", "AirPlay receiver", "Send video, music or your screen from an iPhone, iPad or Mac", Shelf.TOOLS,
            gh("jqssun/android-airplay-server", "app-release.apk"),
            "64ca1fa39ddf9e0e89c57d73fb681d2a5b35ae20f071771e2eb401b5032ef1a9",
            mb = 27,
        ),
        StoreApp(
            "com.weenas.castbay", "CastBay", "Receives AirPlay and DLNA from phones and computers", Shelf.TOOLS,
            gh("weenas/castbay", "CastBay.apk"),
            "a33fd34b57c7320068ccbcc2a5ee0c58e6112288048a80e609c98bc68a753d8d",
            mb = 8,
        ),
        StoreApp(
            "com.futo.fcast.receiver", "FCast Receiver", "Casting without Google, from Grayjay and other apps", Shelf.TOOLS,
            Source.Url("https://dl.fcast.org/android/fcast-release.apk", version = "https://dl.fcast.org/android/fcast-version.txt"),
            "ef81eda98f617f7f1707d80509f28dae4e50f56e41e077eb3024d9c9072d074e",
            mb = 56,
        ),
        StoreApp(
            "com.wireguard.android", "WireGuard", "Connects the TV to your own VPN", Shelf.TOOLS,
            Source.Listing("https://download.wireguard.com/android-client/", """com\.wireguard\.android-[0-9.]+\.apk"""),
            "84a13fa2c4e0064b0c11654b8a86574b7a9b9352a3834cee32455b061c3d4127",
            mb = 17, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.tailscale.ipn", "Tailscale", "Reach your home network from anywhere. Needs an account", Shelf.TOOLS,
            Source.GitHub("tailscale/tailscale-android", arm64 = """tailscale-android-universal-[0-9.]+\.apk"""),
            "5cdb295551bfe1a087fed6acda07141c6c929fa7c29bd273a7092813acc434bf",
            mb = 108, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "io.netbird.client", "NetBird", "A private network between your devices, also from your own server", Shelf.TOOLS,
            Source.GitHub("netbirdio/android-client", arm64 = """netbird-v.*\.apk"""),
            "5e60a0abc611aab42b79737a2d2beb9ec712de98e75b82dfceadacda29e93d9f",
            listed = false,
            mb = 243, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.github.catfriend1.syncthingfork", "Syncthing-Fork", "Keeps folders the same on the TV and your other devices", Shelf.TOOLS,
            Source.GitHub("researchxxl/syncthing-android", arm64 = """com\.github\.catfriend1\.syncthingfork_release_v[0-9.]+_arm64-v8a\.apk""", arm = """com\.github\.catfriend1\.syncthingfork_release_v[0-9.]+_armeabi-v7a\.apk"""),
            "d374b8de5057013143c7d1515a015598c2df403be8160cae01a58c227e6e86aa",
            mb = 20, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.iiordanov.freebVNC", "bVNC Free", "Your computer's screen on the TV, over VNC", Shelf.TOOLS,
            Source.GitHub("iiordanov/remote-desktop-clients", arm64 = """freebVNC-v.*-arm64-v8a\.apk""", arm = """freebVNC-v.*-armeabi-v7a\.apk"""),
            "8da46e51384bc994fc6ade6acae2a50a4ca9e451aad7a777c71ba1b2f8d7c9fe",
            mb = 24, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.iiordanov.freeaRDP", "aRDP Free", "Use a Windows PC from the TV, over Remote Desktop", Shelf.TOOLS,
            Source.GitHub("iiordanov/remote-desktop-clients", arm64 = """freeaRDP-v.*-arm64-v8a\.apk""", arm = """freeaRDP-v.*-armeabi-v7a\.apk"""),
            "8da46e51384bc994fc6ade6acae2a50a4ca9e451aad7a777c71ba1b2f8d7c9fe",
            mb = 33, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "de.blinkt.openvpn", "OpenVPN for Android", "Connects the TV to a VPN that uses OpenVPN, also your own", Shelf.TOOLS,
            Source.GitHub("schwabe/ics-openvpn", arm64 = """ics-openvpn-[0-9.]+\.apk"""),
            "b26483ea68fb0ab6cd51420c7e5e84bb28b980d87036222f6927b361c7cba902",
            mb = 40, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.sshborg", "SSHBorg", "Type commands on your server, over SSH. Best with a keyboard", Shelf.TOOLS,
            Source.FDroid("com.sshborg"),
            "0c872c49e1a4b7873432ae4741cb78347d4b5d07d46a99f6b63f6734641abb82",
            mb = 16, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.termux", "Termux", "A Linux terminal on the TV itself. Needs a keyboard", Shelf.TOOLS,
            Source.FDroid("com.termux"),
            "228fb2cfe90831c1499ec3ccaf61e96e8e1ce70766b9474672ce427334d41c42",
            mb = 114, also = listOf(Shelf.SERVER),
        ),

        StoreApp(
            "com.neilturner.aerialviews", "Aerial Views", "Slow aerial films as a screensaver", Shelf.HOME,
            Source.GitHub("theothernt/AerialViews", arm64 = """aerial-views-.*\.apk"""),
            "383b3b2df6d2b17cec60542c576408b0deae502f37749eb5ac7fef2f206fa51b",
            mb = 10,
        ),
        StoreApp(
            "io.homeassistant.companion.android.minimal", "Home Assistant", "Your lights, heating and the rest of your smart home", Shelf.HOME,
            gh("home-assistant/android", "app-minimal-release.apk"),
            "11194ba809b42ddf0e1a7dec6842a59c7ff1119c5482e95febffd5c6014daa5a",
            mb = 78, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "nl.giejay.android.tv.immich", "Immich", "Your photo library from your Immich server", Shelf.HOME,
            Source.GitHub("giejay/Immich-Android-TV", arm64 = """ImmichTV-.*\.apk"""),
            "7a93fe91a13acf08b6a03ac30dba58eebf0b6d6641fabd945afb0e8554d39866",
            mb = 53, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.immichframe.immichframe", "ImmichFrame", "Turns the TV into a photo frame, from your ImmichFrame server", Shelf.HOME,
            Source.GitHub("immichFrame/ImmichFrame_Android", arm64 = """ImmichFrame_v.*\.apk"""),
            "12a28419259d6a6e3b74bd743f3615092c2ce235f33c2e0b79c71e083ccfbfb9",
            mb = 3, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "ua.com.radiokot.photoprism", "Gallery for PhotoPrism", "Your photo library from your PhotoPrism server", Shelf.HOME,
            Source.GitHub("Radiokot/photoprism-android-client", arm64 = """ua\.com\.radiokot\.photoprism-[0-9.]+\.apk"""),
            "e7da1b20559ba52c615cfddeb770e59db792718637678ae635e357a472455d0a",
            mb = 19, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "site.leos.apps.lespas", "Les Pas", "Photo albums from your Nextcloud", Shelf.HOME,
            Source.FDroid("site.leos.apps.lespas"),
            "d3619f34b38a005ed05ad0305bde31af3c5cab3043c855de6fc704197a965f1b",
            mb = 50, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "app.opah.tv", "Opah", "Your security cameras, live and recorded, from your Frigate server", Shelf.HOME,
            Source.GitHub("VibeCodingAntagonist/opah-frigate-tv-app", arm64 = """opah-latest\.apk"""),
            "fb7921827d842a78103a67f36f6504e10db790fcbc7499a2d4528908e56d44a2",
            mb = 52, also = listOf(Shelf.SERVER),
        ),
        StoreApp(
            "com.vladpen.cams", "Cams", "Live video from the network cameras in your home, no server needed", Shelf.HOME,
            Source.FDroid("com.vladpen.cams"),
            "0414f0f0ac5920da071c7c19fe8dfde5196e35b157ad41c7e7a145d0b2cdcf26",
            mb = 52, also = listOf(Shelf.SERVER),
        ),
        store("dev.trooped.tvquickbars", "QuickBars", "Your Home Assistant buttons and cameras, on top of what you watch", Shelf.HOME, also = listOf(Shelf.SERVER)),
        StoreApp(
            "org.openhab.habdroid.beta", "openHAB Beta", "Your smart home from your openHAB server. The test edition", Shelf.HOME,
            Source.FDroid("org.openhab.habdroid.beta"),
            "34a2f6cbd525c8887a254d4594f6432368ebc2cee451d21e4f26825032efa6e6",
            mb = 8, also = listOf(Shelf.SERVER),
        ),

        StoreApp(
            "org.jellyfin.androidtv", "Jellyfin", "Your own films, shows and music from your server", Shelf.SERVER,
            Source.GitHub("jellyfin/jellyfin-androidtv", arm64 = """jellyfin-androidtv-v.*-release\.apk"""),
            "d881796ed2a67ff6ef9f676828723c6b1fa18e09388962cba4abc4a594a69131",
            mb = 30, also = listOf(Shelf.VIDEO),
        ),
        StoreApp(
            "com.github.damontecres.wholphin", "Wholphin", "Another way to watch your Jellyfin server", Shelf.SERVER,
            Source.GitHub("damontecres/Wholphin", arm64 = """Wholphin-arm64-v8a\.apk""", arm = """Wholphin-armeabi-v7a\.apk"""),
            "e54fda99b452214b3522deb5de14e2dddc06da8de5db1fa7591dce2d80af96a8",
            mb = 42, also = listOf(Shelf.VIDEO),
        ),
        StoreApp(
            "org.moonfin.androidtv", "Moonfin", "One app for your Jellyfin, Emby and Plex servers", Shelf.SERVER,
            Source.GitHub("Moonfin-Client/Moonfin-Core", arm64 = """Moonfin_Android_v.*\.apk"""),
            "7d00411fa20a6fb82c0eddffb73daa91a101dbe5ccfb9387b720e836cf71d7a1",
            mb = 156, also = listOf(Shelf.VIDEO),
        ),
        store("com.plexapp.android", "Plex", "Your own films and shows from a Plex server", Shelf.SERVER, also = listOf(Shelf.VIDEO)),
        store("com.edde746.plezy", "Plezy", "Your Plex, Jellyfin or Emby server, with its own player", Shelf.SERVER, also = listOf(Shelf.VIDEO)),
        store("tv.emby.embyatv", "Emby", "Your own films and shows from an Emby server", Shelf.SERVER, also = listOf(Shelf.VIDEO)),
        StoreApp(
            "ca.devmesh.seerrtv", "SeerrTV", "Ask for films and shows on your Seerr, Jellyseerr or Overseerr server", Shelf.SERVER,
            Source.GitHub("devmesh-git/seerrtv", arm64 = """SeerrTV-v[0-9.]+\.apk"""),
            "5049b1d49dd740f41db54aaa9f0a62fc0802bee235279042ffb0a41101657157",
            mb = 4, also = listOf(Shelf.VIDEO),
        ),

        StoreApp(
            "org.fdroid.fdroid", "F-Droid", "A store with thousands of open-source apps", Shelf.STORES,
            Source.Url("https://f-droid.org/F-Droid.apk"),
            "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab",
            mb = 13,
        ),
        StoreApp(
            "com.aurora.store", "Aurora Store", "Play Store apps without a Google account", Shelf.STORES,
            Source.FDroid("com.aurora.store"),
            "5c83c7672b929955dc0a1db89a5e6ae4389e2eae7ec939956041694e5815f532",
            mb = 9,
        ),
        StoreApp(
            "com.looker.droidify", "Droid-ify", "A lighter store for the same open-source apps as F-Droid", Shelf.STORES,
            gh("Droid-ify/client", "app-release.apk"),
            "ed8859c55af311162658b94af982b9f091dcd27628d4de3486d1217ebf3c9935",
            mb = 6,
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
        store("com.getchannels.dvr.app", "Channels", "Live TV and recordings from your Channels DVR server"),
        store("com.apple.android.music", "Apple Music", "Music"),
        store("ar.tvplayer.tv", "TiviMate", "Plays TV channel lists from your provider"),
        store("psplay.grill.com", "PXPlay", "Play your PlayStation on the TV"),
        store("com.esaba.downloader", "Downloader", "Fetches a file from a web address"),
        store("com.lonelycatgames.Xplore", "X-plore", "File manager"),
        store("com.yablio.sendfilestotv", "Send files to TV", "Send files to the TV from a phone"),
        StoreApp(
            "com.zaneschepke.wireguardautotunnel", "WG Tunnel", "WireGuard that connects by itself, with rules per network", Shelf.TOOLS,
            Source.GitHub("wgtunnel/android", arm64 = """wgtunnel-standalone-v.*-arm64\.apk""", arm = """wgtunnel-standalone-v.*-armv7\.apk"""),
            "5204d82e766e8aa14dcbb06dc70aebae2bdd812d4d6203cd521a8a685d7d3d80",
            listed = false, mb = 19,
        ),
    )

    /** What one heading of Get apps shows: its own apps first, then the ones that belong there as well. */
    fun on(shelf: String): List<StoreApp> = apps.filter { it.listed && (it.group == shelf || shelf in it.also) }
        .sortedBy { if (shelf == Shelf.SERVER) Shelf.atHome.indexOf(it.group) else if (it.group == shelf) 0 else 1 }
}
