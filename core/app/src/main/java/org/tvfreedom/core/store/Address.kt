package org.tvfreedom.core.store

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL

/** Something the owner should be told in so many words. */
internal class Problem(message: String) : IOException(message)

/** The kinds of site that publish releases, by how they are asked for the newest one. */
enum class Forge { GitHub, GitLab, Gitea }

/** What the owner typed under "Add a source", once it has been made sense of. */
internal sealed interface Address {
    /** An F-Droid format repository. [fingerprint] is there when the address carried one. */
    data class Repo(val url: String, val fingerprint: String?) : Address

    /** A project's page on a site that publishes releases. */
    data class Release(val forge: Forge, val site: String, val project: String) : Address

    companion object {
        /** Reads a typed address. Throws a [Problem] that says what is wrong with it. */
        fun parse(typed: String): Address {
            var text = typed.filterNot { it.isWhitespace() || it.isISOControl() }
            if (text.isEmpty()) throw Problem("Type an address first")
            // The forms F-Droid's own links and QR codes use.
            if (text.startsWith("https://fdroid.link/", ignoreCase = true)) text = text.substringAfter('#', "")
            text = text.replaceFirst(Regex("^fdroidrepos://", RegexOption.IGNORE_CASE), "https://")
                .replaceFirst(Regex("^fdroidrepo://", RegexOption.IGNORE_CASE), "http://")
            // "owner/name" on its own is a GitHub project.
            Regex("""^([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)$""").find(text)?.let {
                return Release(Forge.GitHub, "https://github.com", it.value.removeSuffix(".git"))
            }
            val uri = web(text)
            val host = uri.host.lowercase().removePrefix("www.")
            val query = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
            val print = query["fingerprint"]?.let { fingerprint(it) ?: throw Problem("The fingerprint in that address is not complete") }
            val path = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
            if (path.any { it == ".." }) throw Problem("That address is not complete")
            val forge = when (host) {
                "github.com" -> Forge.GitHub
                "gitlab.com" -> Forge.GitLab
                "codeberg.org" -> Forge.Gitea
                else -> null
            }
            if (forge != null && print == null) {
                if (uri.scheme != "https") throw Problem("Use https:// for that address")
                val project = if (forge == Forge.GitLab) path.takeWhile { it != "-" } else path.take(2)
                if (project.size < 2) throw Problem("Add the project too, like $host/owner/app")
                return Release(forge, "https://$host", project.joinToString("/").removeSuffix(".git"))
            }
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return Repo("${uri.scheme}://${uri.host.lowercase()}$port" + path.joinToString("") { "/$it" }, print)
        }

        /**
         * A web address with its scheme filled in: https, or http for a name or
         * number on the home network, where most things have no certificate.
         */
        fun web(typed: String, anyHttp: Boolean = false): URI {
            val text = typed.trim()
            val full = if (Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(text)) text else {
                val host = runCatching { URI("http://$text").host }.getOrNull().orEmpty()
                (if (Home.name(host)) "http://" else "https://") + text
            }
            val uri = runCatching { URI(full).parseServerAuthority() }.getOrNull()
            if (uri?.host.isNullOrEmpty()) throw Problem("That does not look like an address")
            val scheme = uri!!.scheme.lowercase()
            if (scheme != "http" && scheme != "https") throw Problem("Only http:// and https:// addresses work here")
            // "name@host" shows one place and opens another, and a password does not belong in an address.
            if (uri.rawUserInfo != null) throw Problem("Leave the name and password out of the address")
            if (uri.port == 0 || uri.port > 65535) throw Problem("That port number does not exist")
            if (scheme == "http" && !anyHttp && !Home.name(uri.host)) {
                throw Problem("Use https:// for an address outside your home")
            }
            return URI(scheme + full.substring(full.indexOf(':')))
        }

        /** A SHA-256 fingerprint in any of the ways people write one, as 64 small letters and digits. */
        fun fingerprint(text: String): String? =
            text.lowercase().replace("%3a", "").filterNot { it == ':' || it == ' ' || it == '-' }
                .takeIf { Regex("[0-9a-f]{64}").matches(it) }
    }
}

/** What counts as the home network. */
internal object Home {
    private val ENDINGS = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

    /** Whether a name or number in an address points into the home, going by how it is written. */
    fun name(host: String): Boolean {
        val h = host.lowercase().trim('[', ']').trimEnd('.')
        if (h.isEmpty()) return false
        if (h.contains(':')) return runCatching { address(InetAddress.getByName(h)) }.getOrDefault(false)
        if (Regex("""\d+(\.\d+){3}""").matches(h)) {
            val n = h.split('.').map { it.toIntOrNull() ?: 256 }
            if (n.any { it > 255 }) return false
            return address(InetAddress.getByAddress(ByteArray(4) { n[it].toByte() }))
        }
        return '.' !in h || ENDINGS.any { h.endsWith(it) }
    }

    /** Whether an address is private: never one on the internet, and never the TV itself. */
    fun address(a: InetAddress): Boolean = when (a) {
        is Inet4Address -> a.isSiteLocalAddress || a.isLinkLocalAddress
        is Inet6Address -> a.isLinkLocalAddress || (a.address[0].toInt() and 0xfe) == 0xfc
        else -> false
    }
}

/**
 * Downloads for the owner's own sources. Everything goes over https. Plain
 * http is only for a server at home: what the name stands for is looked up,
 * and has to be a private address too. A redirect has to follow the same rules.
 */
internal object Fetch {
    private const val MAX_HOPS = 5

    fun open(url: String): HttpURLConnection {
        var next = url
        repeat(MAX_HOPS) {
            check(next)
            val c = URL(next).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "tv-freedom")
            val code = try {
                c.responseCode
            } catch (e: javax.net.ssl.SSLException) {
                throw Problem("The connection to ${URL(next).host} is not safe, so it was not used")
            } catch (e: java.net.UnknownHostException) {
                throw Problem("${URL(next).host} was not found. Check the address and the connection")
            } catch (e: IOException) {
                throw Problem("${URL(next).host} did not answer")
            }
            if (code !in setOf(301, 302, 303, 307, 308)) return c
            val to = c.getHeaderField("Location")
            c.disconnect()
            next = redirect(next, to ?: throw Problem("The download site answered $code"))
        }
        throw Problem("The download site keeps sending the TV elsewhere")
    }

    /** Where a redirect leads. Out of https, or out of the home, is refused. */
    fun redirect(from: String, to: String): String {
        val next = URL(URL(from), to)
        val same = next.host.equals(URL(from).host, ignoreCase = true)
        if (next.protocol != "https" && !(from.startsWith("http://") && next.protocol == "http" && same)) {
            throw Problem("The download site sent the TV to an address that is not safe")
        }
        return next.toString()
    }

    private fun check(url: String) {
        if (url.startsWith("https://")) return
        val host = URL(url).host
        if (!url.startsWith("http://") || !Home.name(host)) throw Problem("Refusing a download that is not encrypted")
        val found = try {
            InetAddress.getAllByName(host.trim('[', ']'))
        } catch (e: IOException) {
            throw Problem("$host was not found. Check the address and the connection")
        }
        if (!found.all(Home::address)) throw Problem("$host is not on your home network, so it needs https://")
    }

    /** The whole answer, up to [max] bytes. Null when there is nothing at that address. */
    fun bytes(url: String, max: Int): ByteArray? {
        val c = open(url)
        try {
            when (c.responseCode) {
                200 -> {}
                404, 410 -> return null
                403, 429 -> throw Problem("The download site is limiting requests. Try again later")
                else -> throw Problem("The download site answered ${c.responseCode}")
            }
            return c.inputStream.use { limited(it, max) } ?: throw Problem("The answer is larger than expected")
        } finally {
            c.disconnect()
        }
    }

    /** Everything in [input], or null when that is more than [max] bytes. */
    fun limited(input: java.io.InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 14)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }
}
