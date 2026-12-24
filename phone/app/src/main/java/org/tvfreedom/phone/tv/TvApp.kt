package org.tvfreedom.phone.tv

/**
 * An app to open by link, as the protocol cannot say which apps a TV has. [ownLink] is a link that only this app
 * answers to; without one, the TV's app store is asked to open the app.
 */
data class TvApp(val id: String, val name: String, val ownLink: String? = null) {
    companion object {
        /** A short list that most homes know. The order is the order on the screen. */
        val known = listOf(
            // The one link of its own that has been seen to work, by the Libremote project.
            TvApp("com.google.android.youtube.tv", "YouTube", ownLink = "vnd.youtube://"),
            TvApp("com.netflix.ninja", "Netflix"),
            TvApp("com.amazon.amazonvideo.livingroom", "Prime Video"),
            TvApp("com.disney.disneyplus", "Disney+"),
            TvApp("com.spotify.tv.android", "Spotify"),
            TvApp("com.apple.atve.androidtv.appletv", "Apple TV"),
            TvApp("com.plexapp.android", "Plex"),
            TvApp("tv.twitch.android.app", "Twitch"),
        )
    }
}
