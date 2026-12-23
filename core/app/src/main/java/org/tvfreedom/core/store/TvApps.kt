package org.tvfreedom.core.store

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Open-source apps made for a TV, from F-Droid's public index.
 *
 * The list ships with the app (tools/tvapps builds it), so a search sends
 * nothing anywhere. An app is on it when its newest version asks for a TV, or
 * its listing carries a TV banner or TV screenshots. Each entry holds the
 * certificate F-Droid records for the app, and an install is refused unless
 * the download is signed with it.
 *
 * Unlike [Catalog], these were not each opened on a test TV.
 */
object TvApps {
    const val GROUP = "Open source, from F-Droid"

    @Volatile
    private var loaded: List<StoreApp>? = null

    suspend fun load(context: Context): List<StoreApp> = loaded ?: withContext(Dispatchers.IO) {
        val known = Catalog.apps.map { it.pkg }.toSet()
        val list = try {
            val text = context.assets.open("catalog/fdroid-tv.json").bufferedReader().use { it.readText() }
            val apps = JSONObject(text).getJSONArray("apps")
            (0 until apps.length()).map { apps.getJSONObject(it) }
                .filter { it.getString("p") !in known }
                .map { StoreApp(it.getString("p"), it.getString("n"), it.optString("s"), GROUP, Source.FDroid(it.getString("p")), it.getString("c"), mb = it.optInt("m")) }
        } catch (e: Exception) {
            Log.w("tvf-store", "TV app list unreadable: ${e.message}")
            emptyList()
        }
        loaded = list
        list
    }

    /**
     * Apps whose name or description holds every word of [query], best first:
     * a name that starts with it, then a word in the name, then the rest.
     */
    fun search(query: String, pool: List<StoreApp>): List<StoreApp> {
        val words = query.lowercase().split(' ', '-', '+').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        return pool.mapNotNull { app ->
            val name = app.name.lowercase()
            val text = "$name ${app.blurb.lowercase()}"
            if (!words.all { it in text }) return@mapNotNull null
            val rank = when {
                name.startsWith(whole) -> 0
                words.all { w -> name.split(' ', '-', '+').any { it.startsWith(w) } } -> 1
                words.all { it in name } -> 2
                else -> 3
            }
            rank to app
        }.sortedBy { it.first }.map { it.second }
    }
}
