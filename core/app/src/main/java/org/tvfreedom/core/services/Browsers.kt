package org.tvfreedom.core.services

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** The web browsers people have on a TV. */
object Browsers {
    /** The one tv-freedom suggests. */
    const val SUGGESTED = "com.phlox.tvwebbrowser"

    /** Made for a TV or usable on one, best first. */
    val packages = listOf(
        // For a TV.
        SUGGESTED, "com.phlox.tvwebbrowser.gecko", "com.tcl.browser", "com.seraphic.openinet.pre", "com.vewd.core.integration.dia",
        "com.amazon.cloud9", "com.jio.web.androidtv", "com.internet.tvbrowser", "com.cloudmosa.puffinTV",
        // For phones, which work with a mouse.
        "net.slions.fulguris.full.fdroid", "net.slions.fulguris.full.download", "net.slions.fulguris.full.playstore",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar", "org.mozilla.fennec_fdroid",
        "org.ironfoxoss.ironfox", "us.spotco.fennec_dos", "org.torproject.torbrowser", "org.cromite.cromite", "org.bromite.bromite",
        "com.brave.browser", "com.brave.browser_beta", "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome",
        "com.microsoft.emmx", "com.vivaldi.browser", "com.opera.browser", "com.opera.mini.native", "com.opera.gx", "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android", "com.kiwibrowser.browser", "com.ecosia.android", "com.qwant.liberty", "com.cloudmosa.puffinFree",
        "com.yandex.browser", "com.yandex.browser.lite", "com.UCMobile.intl", "com.mi.globalbrowser", "mark.via.gp", "acr.browser.lightning", "org.lineageos.jelly",
        "com.stoutner.privacybrowser.standard", "de.baumann.browser", "info.plateaukao.einkbro",
    )

    /** An installed browser, the best one first, or null. */
    fun installed(context: Context): String? {
        val page = Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val able = context.packageManager.queryIntentActivities(page, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
            // Android TV answers web addresses with a stand-in that only says it cannot open them.
            .filterNot { it.endsWith("frameworkpackagestubs") || it == context.packageName }
        return packages.firstOrNull { it in able } ?: able.firstOrNull()
    }

    fun open(context: Context, address: String): Boolean {
        val browser = installed(context) ?: return false
        val page = Intent(Intent.ACTION_VIEW, Uri.parse(address)).setPackage(browser).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(page) }.isSuccess
    }
}
