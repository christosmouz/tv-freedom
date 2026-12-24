package org.tvfreedom.phone.web

import org.json.JSONObject

/**
 * What the TV's page may ask of the app, and nothing else is possible: each thing is named here. Android already lets
 * only [origin] speak, see PageView. This checks each call once more, because a phone's TV is one address among many.
 */
class PageBridge(
    /** `http://192.168.1.20:8770`, the TV whose page is open. */
    private val origin: String,
    /** Whether this phone is paired with that TV, and its page is the one on the screen. */
    private val open: () -> Boolean,
    private val app: App,
) {
    interface App {
        /** The TV does not know this phone's key. */
        fun refused()
        /** The TV has been silent for a while, or is back. */
        fun lost(on: Boolean)
        fun tick()
        fun say(words: String, language: String)
        fun hush()
        /** Listens until [heard]. */
        fun record()
        fun heard()
        /** The list of TVs. */
        fun tvs()
    }

    /** [from] is who speaks, [page] what the window shows. True when it was done. */
    fun hear(from: String?, mainFrame: Boolean, page: String?, text: String?): Boolean {
        if (from != origin || !mainFrame || !isPage(origin, page) || !open()) return false
        if (text == null || text.length > MOST) return false
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return false
        when (o.optString("do")) {
            "refused" -> app.refused()
            "lost" -> app.lost(o.optBoolean("on"))
            "tick" -> app.tick()
            "say" -> o.optString("words").trim().takeIf { it.isNotEmpty() }?.let { app.say(it, o.optString("language").take(12)) } ?: return false
            "hush" -> app.hush()
            "record" -> app.record()
            "heard" -> app.heard()
            "tvs" -> app.tvs()
            else -> return false
        }
        return true
    }

    companion object {
        private const val MOST = 20_000

        /** The remote itself, `/`, and no other thing at the TV's address. */
        fun isPage(origin: String, url: String?): Boolean {
            if (url == null || !url.startsWith("$origin/")) return false
            return url.removePrefix("$origin/").let { it.isEmpty() || it[0] == '?' || it[0] == '#' }
        }
    }
}

/** What to do with a place the page wants to go to. */
sealed interface Way {
    /** The remote itself. */
    data object Stay : Way
    /** Another site: the browser's business. */
    data class Browser(val url: String) : Way
    /** The page's own way of asking for an icon on the phone's home screen. */
    data class AppIcon(val id: String) : Way
    data object Nowhere : Way

    companion object {
        private val ICON = Regex("^\\?k=[0-9a-f]+&app=([A-Za-z0-9._%-]{1,200})$")

        fun of(origin: String, url: String?, mainFrame: Boolean): Way {
            url ?: return Nowhere
            // The one thing the page shows from elsewhere is YouTube's own player.
            if (!mainFrame) return if (url == "about:blank" || url.startsWith("https://www.youtube.com/")) Stay else Nowhere
            if (PageBridge.isPage(origin, url)) {
                val app = ICON.matchEntire(url.removePrefix("$origin/"))?.groupValues?.get(1) ?: return Stay
                return AppIcon(java.net.URLDecoder.decode(app, "UTF-8"))
            }
            if (url == origin || url.startsWith("$origin/")) return Nowhere
            return if (url.startsWith("https://") || url.startsWith("http://")) Browser(url) else Nowhere
        }
    }
}
