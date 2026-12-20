package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.tvfreedom.core.BuildConfig
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * A plain-text list of what came on this TV: the set, its Android, and every
 * preinstalled package with whether it is on and what the catalog knows of
 * it. It is what someone needs to see to add a new TV to the catalog, or to
 * help when something misbehaves.
 *
 * Left out on purpose: the serial number, accounts, network names and
 * addresses, and which apps the owner installed (only their number).
 */
class Report(val text: String, val preinstalled: Int, val off: Int, val known: Int, val unknown: Int)

fun buildReport(context: Context): Report {
    val pm = context.packageManager
    val catalog = HashMap<String, Pair<String, String>>()
    runCatching {
        val list = JSONArray(context.assets.open("catalog/packages.json").bufferedReader().use { it.readText() })
        for (i in 0 until list.length()) {
            val e = list.getJSONObject(i)
            catalog[e.getString("package")] = e.optString("category") to e.optString("level")
        }
    }
    val launchable = (
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0) +
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        ).mapNotNull { it.activityInfo?.packageName }.toSet()
    val all = pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
    val system = all.filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }.sortedBy { it.packageName }
    var off = 0
    var known = 0
    val lines = system.map { app ->
        val entry = catalog[app.packageName]
        if (!app.enabled) off++
        if (entry != null) known++
        val version = runCatching { pm.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
        listOf(
            if (app.enabled) "on " else "off",
            app.packageName,
            pm.getApplicationLabel(app).toString().replace('\t', ' ').replace('\n', ' '),
            version,
            if (app.packageName in launchable) "has a tile" else "",
            entry?.let { "catalog: ${it.first}, ${it.second}" } ?: "",
        ).joinToString("\t").trimEnd()
    }
    val text = buildString {
        appendLine("tv-freedom report")
        appendLine("Made " + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + " by tv-freedom " + BuildConfig.VERSION_NAME)
        appendLine()
        appendLine("Brand:        " + Build.BRAND)
        appendLine("Maker:        " + Build.MANUFACTURER)
        appendLine("Model:        " + Build.MODEL)
        appendLine("Device:       " + Build.DEVICE)
        appendLine("Product:      " + Build.PRODUCT)
        appendLine("Chip:         " + Build.HARDWARE + if (Build.VERSION.SDK_INT >= 31) " (" + Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL + ")" else "")
        appendLine("Processor:    " + Build.SUPPORTED_ABIS.joinToString(", "))
        appendLine("Android:      " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
        appendLine("Patch level:  " + Build.VERSION.SECURITY_PATCH)
        appendLine("Build:        " + Build.FINGERPRINT)
        appendLine()
        appendLine("Preinstalled packages: ${system.size} (${off} off, ${known} in the catalog)")
        appendLine("Installed by the owner: ${all.size - system.size} (not listed)")
        appendLine()
        appendLine("state\tpackage\tname\tversion\ttile\tcatalog")
        lines.forEach { appendLine(it) }
    }
    return Report(text, system.size, off, known, system.size - known)
}

/** The TV's address on the home network, or null when it has none. */
fun lanAddress(context: Context): String? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    @Suppress("DEPRECATION")
    val networks = cm.allNetworks.filter { n ->
        val caps = cm.getNetworkCapabilities(n)
        // A VPN's tunnel has an address too, but nothing at home can reach it.
        caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }
    return networks.firstNotNullOfOrNull { n ->
        cm.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }
}

/**
 * Hands the report to a phone or computer on the same network, for as long
 * as the report's page is open. It answers one thing, the report, and takes
 * nothing in.
 */
class ReportServer(private val text: String) {
    /** Part of the address shown on the TV, so only someone who can see the screen can read the report. */
    val code: String = (1..6).map { "abcdefghjkmnpqrstuvwxyz23456789"[java.security.SecureRandom().nextInt(31)] }.joinToString("")

    private var socket: ServerSocket? = null

    /** Starts answering. Returns the port. */
    fun start(): Int {
        val s = runCatching { ServerSocket(PORT) }.getOrElse { ServerSocket(0) }
        socket = s
        thread(isDaemon = true, name = "tvf-report") {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { serve(client) } }
            }
        }
        return s.localPort
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
    }

    private fun serve(client: Socket) = client.use { c ->
        c.soTimeout = 5_000
        val input = c.getInputStream().bufferedReader()
        val request = input.readLine().orEmpty().split(' ')
        // Read past the headers; nothing in them matters.
        var n = 0
        while (n++ < 100 && !input.readLine().isNullOrEmpty()) Unit
        val path = request.getOrNull(1).orEmpty().substringBefore('?')
        val ok = request.firstOrNull() == "GET" && (path == "/$code" || path == "/$code/report.txt")
        val body = (if (ok) text else "Nothing here. Type the address the TV shows, with the letters at its end\n").toByteArray()
        val head = buildString {
            append(if (ok) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 404 Not Found\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            if (path.endsWith("/report.txt")) append("Content-Disposition: attachment; filename=\"tv-freedom-report.txt\"\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\nConnection: close\r\n\r\n")
        }
        c.getOutputStream().apply {
            write(head.toByteArray())
            write(body)
            flush()
        }
    }

    private companion object {
        const val PORT = 8765
    }
}
