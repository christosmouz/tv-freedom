package org.tvfreedom.core.shield

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import org.json.JSONArray

/** One app the owner can cut off from the internet. */
class Candidate(
    val pkg: String,
    val name: String,
    /** What the catalog says it does. Null for the owner's own apps. */
    val reason: String?,
    /** Why it cannot be cut off on its own, if it cannot. */
    val blocker: String?,
    /** Other apps that share its connection and are cut off with it. */
    val alsoCuts: List<String>,
)

/**
 * Finds what is worth cutting off on this TV: packages the catalog knows as
 * content recognition, ads or usage reporting that are installed and still
 * switched on. The catalog is the same file the computer tool uses.
 */
object Trackers {
    private val categories = setOf("acr", "ads", "telemetry")

    /** Package name to note, for catalog entries in the tracker categories. */
    private fun catalog(context: Context): Map<String, String> = runCatching {
        val entries = JSONArray(context.assets.open("catalog/packages.json").bufferedReader().use { it.readText() })
        buildMap {
            for (i in 0 until entries.length()) {
                val e = entries.getJSONObject(i)
                if (e.optString("category") in categories) {
                    put(e.getString("package"), e.optString("note").substringBefore(". ").trimEnd('.'))
                }
            }
        }
    }.getOrDefault(emptyMap())

    /** Trackers found on this TV and still switched on. */
    fun found(context: Context): List<Candidate> {
        val pm = context.packageManager
        return catalog(context).mapNotNull { (pkg, note) ->
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
            if (!info.enabled) return@mapNotNull null
            candidate(context, info, note)
        }.sortedBy { it.name.lowercase() }
    }

    /** Any other app, by package name: the owner's own choice. */
    fun of(context: Context, pkg: String, name: String): Candidate? {
        val info = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return null
        return candidate(context, info, null, name)
    }

    private fun candidate(context: Context, info: ApplicationInfo, reason: String?, name: String? = null): Candidate {
        val pm = context.packageManager
        val sharing = pm.getPackagesForUid(info.uid).orEmpty().filter { it != info.packageName }
        val blocker = when {
            info.packageName == context.packageName -> "This is tv-freedom itself"
            // Android's own parts share one connection. Cutting one would cut the TV.
            info.uid < Process.FIRST_APPLICATION_UID -> "Part of the system. Turn it off with tvf instead"
            else -> null
        }
        return Candidate(
            pkg = info.packageName,
            name = name ?: pm.getApplicationLabel(info).toString().ifBlank { info.packageName },
            reason = reason,
            blocker = blocker,
            alsoCuts = if (blocker == null) sharing.map { p ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
            } else emptyList(),
        )
    }
}
