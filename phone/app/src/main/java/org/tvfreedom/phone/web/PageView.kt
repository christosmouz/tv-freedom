package org.tvfreedom.phone.web

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.tvfreedom.phone.PageHands
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.PhoneKey

/**
 * The remote of a TV with tv-freedom: the page the TV itself serves, so the app has whatever the page has. One of these
 * is for one TV at one address. The TV has proved who it is before this is made, see Door.proves.
 *
 * The first half of the key is in the cookies only while the page is on the screen. The second is handed to the page
 * before it starts and is never stored by it.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class PageView(context: Context, private val origin: String, private val key: PhoneKey, private val app: App) : WebView(context), PageHands {
    interface App : PageBridge.App {
        fun failed()
        fun browse(url: String)
        fun appIcon(id: String)
        /** False when no app on the phone can pick one. */
        fun pick(params: WebChromeClient.FileChooserParams, take: ValueCallback<Array<Uri>>): Boolean
        /** A video that wants the whole screen, or null when it is over. */
        fun fullScreen(view: View?, leave: () -> Unit)
    }

    private var live = false
    private var opened = false
    private var reply: JavaScriptReplyProxy? = null
    private var edges = listOf(0, 0, 0, 0)
    private var over = false

    /** The microphone listens only to someone who is holding the screen. */
    var touched = false
        private set

    private val bridge = PageBridge(origin, { live }, app)
    private val forget = Runnable { if (!live) CookieManager.getInstance().run { setCookie(origin, "tvf=; Max-Age=0; Path=/"); flush() } }

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false // replies read aloud
            textZoom = 100
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = Client()
        webChromeClient = Chrome()
        WebViewCompat.addWebMessageListener(this, "tvfBridge", setOf(origin)) { view, message, from, mainFrame, answer ->
            if (bridge.hear(from.toString(), mainFrame, view.url, message.data)) reply = answer
        }
    }

    /** Whether the TV's page may be used: it is on the screen, and the TV has just shown that it is the one. */
    fun live(on: Boolean) {
        if (on == live || over) return
        live = on
        if (!on) {
            visibility = INVISIBLE
            onPause()
            // What the page says last, that the finger has lifted, still needs the key.
            postDelayed(forget, 1_500)
            return
        }
        removeCallbacks(forget)
        CookieManager.getInstance().setCookie(origin, "tvf=${key.key}; Path=/; HttpOnly; SameSite=Strict") {
            if (!live || over) return@setCookie
            visibility = VISIBLE
            onResume()
            if (!opened) {
                opened = true
                val script = context.assets.open("page.js").bufferedReader().use { it.readText() }
                WebViewCompat.addDocumentStartJavaScript(this, "$script('${key.half}', ${JSONArray(edges)});", setOf(origin))
                loadUrl("$origin/")
            }
        }
    }

    /** What the system's bars and the camera cover, in the page's pixels: top, right, bottom, left. */
    fun edges(at: List<Int>) {
        if (at == edges) return
        edges = at
        if (opened) tellEdges()
    }

    private fun tellEdges() {
        if (PageBridge.isPage(origin, url)) evaluateJavascript("window.tvfPhone && tvfPhone.edges(${JSONArray(edges)})", null)
    }

    /** What the microphone heard, or [no] when there is nothing. */
    fun heard(sound: ByteArray?, no: String? = null) {
        if (!live) return
        val o = JSONObject()
        if (sound != null) o.put("sound", Base64.encodeToString(sound, Base64.NO_WRAP)) else if (no != null) o.put("no", no)
        reply?.postMessage(o.toString())
    }

    /** Closes whatever is open on the page. [otherwise] when nothing is. */
    fun back(otherwise: () -> Unit) = ask("back()", otherwise)

    override fun key(key: Key, otherwise: () -> Unit) {
        val name = when (key) { Key.VOLUME_UP -> "volup"; Key.VOLUME_DOWN -> "voldown"; else -> key.name.lowercase() }
        ask("key('$name')", otherwise)
    }

    private fun ask(what: String, otherwise: () -> Unit) {
        if (!live || !PageBridge.isPage(origin, url)) return otherwise()
        evaluateJavascript("!!(window.tvfPage && tvfPage.$what)") { if (it != "true") otherwise() }
    }

    fun close() {
        if (over) return
        over = true
        live = false
        removeCallbacks(forget)
        forget.run()
        stopLoading()
        destroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touched = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touched = false
        }
        return super.dispatchTouchEvent(event)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            when (val way = Way.of(origin, request.url.toString(), request.isForMainFrame)) {
                Way.Stay -> return false
                is Way.Browser -> app.browse(way.url)
                is Way.AppIcon -> app.appIcon(way.id)
                Way.Nowhere -> {}
            }
            return true
        }

        // They may have changed while the page was on its way, as when the keyboard that took the code went down.
        override fun onPageFinished(view: WebView, url: String?) = tellEdges()
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) app.failed() }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) { if (request.isForMainFrame) app.failed() }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { app.failed(); return true }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, take: ValueCallback<Array<Uri>>, params: FileChooserParams) = app.pick(params, take)
        override fun onShowCustomView(view: View, callback: CustomViewCallback) = app.fullScreen(view) { callback.onCustomViewHidden() }
        override fun onHideCustomView() = app.fullScreen(null) {}
    }

    companion object {
        /** The WebView of a phone that has had no updates for years cannot keep the page and the app apart. */
        val works get() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
}
