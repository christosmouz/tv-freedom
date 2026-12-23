package org.tvfreedom.core.services

import org.tvfreedom.core.store.Address
import org.tvfreedom.core.store.Fetch
import org.tvfreedom.core.store.Problem
import org.tvfreedom.core.store.clean
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.SSLException

/** What a service says about itself. */
internal class Seen(val answered: Boolean, val title: String = "", val kind: String = "", val page: String = "", val at: String = "")

/**
 * Asks one service for its start page. It never leaves the host it was given:
 * a redirect or an icon somewhere else is not followed, and little is read.
 */
internal object Probe {
    private const val MAX_PAGE = 256 * 1024
    private const val MAX_ICON = 512 * 1024
    private const val MAX_HOPS = 4

    fun address(typed: String): String {
        val bare = "://" !in typed
        val uri = Address.web(typed, anyHttp = true)
        val fixed = if (bare && uri.port in Kinds.secure) URI("https" + uri.toString().substring(uri.scheme.length)) else uri
        return fixed.toString().removeSuffix("/")
    }

    fun look(address: String, quick: Boolean = false): Seen {
        val base = root(address)
        val (page, at) = try {
            get(address, MAX_PAGE, quick) ?: return Seen(true)
        } catch (e: SSLException) {
            // Its own certificate, as most have at home. The browser asks the owner about it; here its
            // page is just not read, and the port is a fair guess at what it is.
            return Seen(true, kind = Kinds.byPort(URL(base).port)?.id.orEmpty())
        } catch (e: IOException) {
            return Seen(false)
        }
        val text = String(page, Charsets.UTF_8)
        val title = title(text)
        val port = URL(base).let { if (it.port > 0) it.port else it.defaultPort }
        val asked = Kinds.all.filter { it.asks.isNotEmpty() && (it.port == port || title.contains(it.name, true)) }.firstOrNull { k ->
            runCatching { get(base + k.asks, 16 * 1024, quick)?.let { String(it.first, Charsets.UTF_8) } }.getOrNull()?.contains(k.says) == true
        }
        val kind = asked ?: Kinds.byTitle(title)
        return Seen(true, title, kind?.id.orEmpty(), text, at)
    }

    /** The service's own icon: the one its page names, or the usual place for one. */
    fun icon(address: String, seen: Seen): ByteArray? {
        if (!seen.answered || seen.at.isEmpty()) return null
        for (link in iconLinks(seen.page) + "/favicon.ico") {
            val url = runCatching { URL(URL(seen.at), link) }.getOrNull() ?: continue
            if (!sameHost(url, URL(address))) continue
            val bytes = runCatching { get(url.toString(), MAX_ICON, false)?.first }.getOrNull() ?: continue
            if (Picture.isPicture(bytes)) return bytes
        }
        return null
    }

    internal fun title(page: String): String =
        clean(unescape(Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(page)?.groupValues?.get(1).orEmpty()), 40)

    /** Icons a page names, the large ones made for a home screen first. Drawings (SVG) cannot be read here. */
    internal fun iconLinks(page: String): List<String> =
        Regex("<link\\s[^>]*>", RegexOption.IGNORE_CASE).findAll(page).map { it.value }.mapNotNull { tag ->
            val rel = attribute(tag, "rel").lowercase()
            val href = unescape(attribute(tag, "href"))
            if ("icon" !in rel || "mask" in rel || href.isEmpty() || href.startsWith("data:") || href.substringBefore('?').endsWith(".svg", true)) null
            else ("apple" in rel) to href
        }.sortedByDescending { it.first }.map { it.second }.take(4).toList()

    private fun attribute(tag: String, name: String) =
        Regex("""\b$name\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE).find(tag)
            ?.groupValues?.drop(2)?.firstOrNull { it.isNotEmpty() }.orEmpty()

    private fun unescape(s: String) =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    /** A small file from a device, as it is. */
    fun raw(url: String): ByteArray? = get(url, 64 * 1024, quick = true)?.first

    private fun root(address: String) = URL(address).let { "${it.protocol}://${it.authority}" }

    internal fun sameHost(a: URL, b: URL) = a.host.equals(b.host, ignoreCase = true) && a.protocol in setOf("http", "https")

    /** The body at [url] and where it was in the end. Null when it answered with something other than a page. */
    private fun get(url: String, max: Int, quick: Boolean): Pair<ByteArray, String>? {
        var next = URL(url)
        repeat(MAX_HOPS) {
            val c = next.openConnection() as HttpURLConnection
            c.connectTimeout = if (quick) 1500 else 6000
            c.readTimeout = if (quick) 2500 else 8000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "tv-freedom")
            try {
                when (c.responseCode) {
                    200 -> return c.inputStream.use { Fetch.limited(it, max) }?.let { it to next.toString() }
                    301, 302, 303, 307, 308 -> {
                        val to = URL(next, c.getHeaderField("Location") ?: return null)
                        if (!sameHost(to, next)) return null
                        next = to
                    }
                    -1 -> throw Problem("Not a web page")
                    else -> return null
                }
            } finally {
                c.disconnect()
            }
        }
        return null
    }
}

/** Tells a picture from the page many servers send for anything they do not have. */
internal object Picture {
    fun isPicture(b: ByteArray): Boolean {
        fun starts(vararg v: Int) = b.size > v.size && v.indices.all { b[it] == v[it].toByte() }
        return starts(0x89, 0x50, 0x4e, 0x47) || starts(0xff, 0xd8, 0xff) || starts(0x47, 0x49, 0x46) || starts(0, 0, 1, 0) ||
            (starts(0x52, 0x49, 0x46, 0x46) && b.size > 12 && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP")
    }
}
