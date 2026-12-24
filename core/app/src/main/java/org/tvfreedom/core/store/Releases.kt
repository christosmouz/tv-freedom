package org.tvfreedom.core.store

import java.net.URLEncoder

/** The newest release of a project, as its page lists it. */
internal class Release(val tag: String, val files: List<File>) {
    class File(val name: String, val url: String)
}

/** Asks a release page for its newest release, and picks the file for this TV. */
internal object Releases {
    private const val MAX = 4 shl 20

    fun latest(source: Source.Page): Release {
        val base = source.site
        val url = when (source.forge) {
            Forge.GitHub -> "https://api.github.com/repos/${source.project}/releases/latest"
            Forge.GitLab -> "$base/api/v4/projects/${URLEncoder.encode(source.project, "UTF-8")}/releases/permalink/latest"
            Forge.Gitea -> "$base/api/v1/repos/${source.project}/releases/latest"
        }
        val body = Fetch.bytes(url, MAX) ?: throw Problem("That project has not published a release")
        return read(String(body, Charsets.UTF_8))
    }

    /** The newest release that has a file by this name, previews included. Null when there is none. */
    fun early(repo: String, file: Regex): Release? {
        val body = Fetch.bytes("https://api.github.com/repos/$repo/releases?per_page=10", MAX) ?: return null
        return newestWith(String(body, Charsets.UTF_8), file)
    }

    /** GitHub lists the newest first. A release that is still missing its file is passed over. */
    internal fun newestWith(json: String, file: Regex): Release? = (parse(json) as? List<*>).orEmpty()
        .filter { it.at("draft") != true }
        .mapNotNull { runCatching { read(it) }.getOrNull() }
        .firstOrNull { r -> r.files.any { file.matches(it.name) } }

    fun read(json: String): Release = read(parse(json))

    private fun parse(json: String): Any? = try {
        JsonStream.parse(json)
    } catch (e: JsonStream.Malformed) {
        throw Problem("That address is not a release page this app reads")
    }

    private fun read(o: Any?): Release {
        val assets = o.at("assets")
        // GitLab keeps its files one level further down.
        val files = (assets as? List<*> ?: assets.list("links")).mapNotNull { a ->
            val url = a.str("browser_download_url").ifEmpty { a.str("direct_asset_url") }.ifEmpty { a.str("url") }
            Release.File(clean(a.str("name"), 200), url).takeIf { url.startsWith("https://") }
        }
        val tag = clean(o.str("tag_name"), 60)
        if (tag.isEmpty()) throw Problem("That address is not a release page this app reads")
        return Release(tag, files)
    }

    private val CHIPS = mapOf(
        "arm64-v8a" to Regex("""arm64|aarch64|armv8"""),
        "armeabi-v7a" to Regex("""armeabi|armv7|arm32|arm-v7|(^|[^a-z0-9])arm([^a-z0-9]|$)|v7a"""),
        "x86_64" to Regex("""x86[_-]?64|x64|amd64"""),
        "x86" to Regex("""x86(?![_-]?64)|i686"""),
    )
    private val NOT_FOR_A_TV = Regex("""(^|[^a-z])(debug|unsigned|wear|wearos|automotive|auto|huawei|source)([^a-z]|$)""")
    private val FOR_A_TV = Regex("""(^|[^a-z])(tv|androidtv|leanback)([^a-z]|$)""")

    /**
     * The file for this TV among the ones in a release: made for its chip
     * first, then one that covers every chip. Null when there is none.
     */
    fun pick(files: List<Release.File>, abis: List<String>): Release.File? = files.mapNotNull { f ->
        val name = f.name.lowercase()
        if (!name.endsWith(".apk")) return@mapNotNull null
        val bare = name.removeSuffix(".apk")
        val made = CHIPS.filter { (_, r) -> r.containsMatchIn(bare) }.keys
        val chip = when {
            made.isEmpty() || made.size > 1 && abis.any { it in made } || "universal" in bare -> abis.size
            else -> abis.indexOfFirst { it in made }.also { if (it < 0) return@mapNotNull null }
        }
        val odd = if (NOT_FOR_A_TV.containsMatchIn(bare)) 1 else 0
        val tv = if (FOR_A_TV.containsMatchIn(bare)) 0 else 1
        f to listOf(odd, tv, chip, bare.length)
    }.minWithOrNull { a, b ->
        a.second.zip(b.second).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x - y } ?: 0
    }?.first
}
