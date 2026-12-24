package org.tvfreedom.phone

import java.io.InputStream

/** Something another app handed over, to go to the TV. */
sealed interface Shared {
    data class Link(val url: String) : Shared
    /** A photo or a video. [open] is called once, away from the main thread, and says how long it is too. */
    class File(val type: String, val open: () -> Pair<Long, InputStream>) : Shared
    /** Nothing in it that a TV could show. */
    data object Nothing : Shared

    companion object {
        /** The first web link in what an app shared, which is often a title and a link. The same rule as in the TV app. */
        fun link(text: String?): Shared =
            Regex("""https?://[^\s"'<>]+""").find(text.orEmpty())?.value?.replace("|", "%7C")?.takeIf { it.length <= 1500 }?.let(::Link) ?: Nothing
    }
}

/** What the TV's page, open in the browser of this phone, hands to the app: which TV, and a pass that pairs once. */
data class Invitation(val at: String, val pass: String?) {
    companion object {
        private val FORM = Regex("^tvfremote://join/?\\?at=([a-z0-9.-]{1,80}(?::[0-9]{1,5})?)(?:&p=([0-9a-f]{64}))?$")

        /** Any page can make such a link, so only a TV at home is taken from one. */
        fun of(link: String?): Invitation? {
            val (at, pass) = FORM.matchEntire(link ?: return null)?.destructured ?: return null
            return if (org.tvfreedom.phone.tv.Address.page(at) == null) null else Invitation(at, pass.ifEmpty { null })
        }
    }
}
