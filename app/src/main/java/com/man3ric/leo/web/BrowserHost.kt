package com.man3ric.leo.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.man3ric.leo.core.Blocklist
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.PrefStore
import com.man3ric.leo.core.SiteEntry
import java.io.ByteArrayInputStream

/**
 * Owns the one and only WebView in the app.
 *
 * Leo deliberately keeps exactly one: a second WebView doubles the memory
 * floor of the whole application, and on a 2 GB TV that is the difference
 * between a smooth stream and an OOM kill.
 *
 * The host applies the [WebSettingsPlan] the policy produced, installs the
 * clients that make a browser behave on a remote control, and can be torn
 * down completely when the device is short on memory.
 */
class BrowserHost(
    private val activity: Activity,
    private val prefs: PrefStore,
    private val listener: Listener,
) {

    interface Listener {
        fun onStateChanged(state: State)
        fun onProgress(progress: Int)
        fun onTitle(title: String)
        fun onFullscreenChanged(fullscreen: Boolean)
    }

    enum class State { IDLE, LOADING, LOADED, ERROR }

    var plan: WebSettingsPlan = SettingsPolicy.plan(DeviceProfile.BALANCED)
        private set

    var webView: WebView? = null
        private set

    private var shimScript: String? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenHost: ViewGroup? = null
    private var released = false

    /** Why the WebView could not be created, if it could not. */
    var creationError: Throwable? = null
        private set

    /**
     * Called when the page asks the browser to download a file.
     *
     * The browser does not download anything itself: it hands the URL to the
     * system [android.app.DownloadManager], which already knows how to write
     * to the TV's Downloads folder without another permission.
     */
    var onDownload: ((url: String, userAgent: String, contentDisposition: String, mimeType: String, length: Long) -> Unit)? =
        null

    /**
     * Creates and configures the WebView. Call once per Activity.
     *
     * @return false when the device has no WebView provider at all. That is a
     *   real possibility on an AOSP TV without Play Store, and it must be a
     *   message, not a crash.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(settingsPlan: WebSettingsPlan, capabilityShim: String?, host: ViewGroup?): Boolean {
        plan = settingsPlan
        shimScript = capabilityShim
        fullscreenHost = host
        released = false

        val web = try {
            WebView(activity)
        } catch (t: Throwable) {
            creationError = t
            return false
        }
        webView = web
        creationError = null

        try {
            applySettings(web, settingsPlan)
        } catch (t: Throwable) {
            // A provider that rejects a setting is not worth crashing over.
        }

        web.webViewClient = LeoWebViewClient()
        web.webChromeClient = LeoWebChromeClient()
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            onDownload?.invoke(url, userAgent, contentDisposition, mimeType, contentLength)
        }

        val debuggable = (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)
        return true
    }

    /** Attaches the WebView to the view hierarchy. */
    fun attach(container: ViewGroup) {
        val web = webView ?: return
        container.removeAllViews()
        container.addView(
            web,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    fun loadUrl(url: String) {
        webView?.loadUrl(url)
    }

    /**
     * Shows the built-in start page.
     *
     * Handed to the WebView as a data URL: no file access, no asset loader,
     * no download before the first frame.
     */
    fun loadStartPage(sites: List<SiteEntry>, summary: String = "") {
        webView?.loadDataWithBaseURL(
            "https://leo.local/",
            StartPage.html(sites = sites, summary = summary),
            "text/html",
            "UTF-8",
            null,
        )
    }

    fun currentUrl(): String? = webView?.url

    /** The title of the page on screen, used as a bookmark's label. */
    fun currentTitle(): String = pageTitle

    private var pageTitle: String = ""

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun canGoForward(): Boolean = webView?.canGoForward() == true

    fun goBack() {
        webView?.goBack()
    }

    fun goForward() {
        webView?.goForward()
    }

    fun reload() {
        webView?.reload()
    }

    fun stop() {
        webView?.stopLoading()
    }

    /** Sends a media key to whatever is playing on the page. */
    fun sendMediaKey(action: String) {
        val web = webView ?: return
        val script = """
            (function () {
              try {
                var v = document.querySelector('video');
                if (!v) return;
                if ('$action' === 'play') v.play();
                else if ('$action' === 'pause') v.pause();
                else if ('$action' === 'toggle') { v.paused ? v.play() : v.pause(); }
              } catch (e) {}
            })();
        """.trimIndent()
        web.evaluateJavascript(script, null)
    }

    /**
     * The cold reset: destroy the WebView and give every byte back.
     *
     * Cheaper and far more reliable than trying to shrink a Chromium renderer.
     * A fresh WebView costs a few hundred milliseconds to come back.
     */
    fun release() {
        if (released) return
        released = true
        val web = webView ?: return
        webView = null
        try {
            web.stopLoading()
            web.loadUrl("about:blank")
            web.webChromeClient = NoopWebChromeClient()
            web.webViewClient = WebViewClient()
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        } catch (t: Throwable) {
            // A WebView that fails to tear down must never take the app down.
        }
    }

    /** Frees caches without destroying the WebView. */
    fun trimCaches(aggressive: Boolean) {
        val web = webView ?: return
        try {
            web.clearCache(aggressive)
            web.clearHistory()
        } catch (t: Throwable) {
            // Ignore: trimming is best effort by definition.
        }
        if (aggressive) {
            try {
                CookieManager.getInstance().flush()
            } catch (t: Throwable) {
                // Ignore.
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applySettings(web: WebView, settingsPlan: WebSettingsPlan) {
        val s = web.settings
        s.javaScriptEnabled = settingsPlan.javaScriptEnabled
        s.domStorageEnabled = settingsPlan.domStorageEnabled
        s.databaseEnabled = settingsPlan.databaseEnabled
        s.allowFileAccess = settingsPlan.allowFileAccess
        s.allowContentAccess = settingsPlan.allowContentAccess
        s.javaScriptCanOpenWindowsAutomatically = settingsPlan.javaScriptCanOpenWindowsAutomatically
        s.setSupportMultipleWindows(settingsPlan.supportMultipleWindows)
        s.mediaPlaybackRequiresUserGesture = settingsPlan.mediaPlaybackRequiresUserGesture
        s.setSafeBrowsingEnabled(settingsPlan.safeBrowsingEnabled)
        s.mixedContentMode = if (settingsPlan.mixedContentNeverAllow) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        s.cacheMode = when (settingsPlan.cacheMode) {
            CacheMode.DEFAULT -> WebSettings.LOAD_DEFAULT
            CacheMode.NO_CACHE -> WebSettings.LOAD_NO_CACHE
        }
        s.userAgentString = settingsPlan.userAgent
        s.setSupportZoom(settingsPlan.supportsZoom)
        s.builtInZoomControls = false
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        try {
            s.setGeolocationEnabled(settingsPlan.geolocationEnabled)
        } catch (t: Throwable) {
            // Some providers refuse this outright; we do not need it anyway.
        }

        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.setBackgroundColor(BACKGROUND_COLOR)

        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, settingsPlan.allowThirdPartyCookies)
        } catch (t: Throwable) {
            // Ignore: cookie policy is a preference, not a requirement.
        }

        maybeEnableDarkening(web)
    }

    /**
     * Free dark mode, when the provider supports it.
     *
     * It is a real win on a TV: a dark page at night is easier on the eyes
     * and, on an OLED panel, cheaper to drive.
     */
    private fun maybeEnableDarkening(web: WebView) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, true)
            }
        } catch (t: Throwable) {
            // Cosmetic only.
        }
    }

    /**
     * Injects the capability shim as early as possible.
     *
     * Document-start injection is the good path: it runs before the page's own
     * player script measures the device. When the provider is too old for
     * that, we fall back to injecting on every page start, which still beats
     * never.
     */
    private fun injectShim(web: WebView) {
        val script = shimScript ?: return
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))
                return
            }
        } catch (t: Throwable) {
            // Fall through to the page-start injection below.
        }
    }

    private inner class LeoWebViewClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            if (!plan.blockAds) return null
            if (request.isForMainFrame) return null
            val url = request.url?.toString() ?: return null
            if (!Blocklist.isBlocked(url)) return null
            // An empty 200 beats letting a tracker script run.
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                ByteArrayInputStream(ByteArray(0)),
            )
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            listener.onStateChanged(State.LOADING)
            listener.onProgress(0)
            // Fallback path for providers without document-start scripts.
            val script = shimScript
            if (script != null &&
                !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            ) {
                view.evaluateJavascript(script, null)
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            listener.onStateChanged(State.LOADED)
            listener.onProgress(100)
            if (url.startsWith("http")) prefs.recordVisit(url)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) listener.onStateChanged(State.ERROR)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val scheme = request.url?.scheme?.lowercase() ?: return false
            // Let http(s) through; refuse intent://, market://, file:// and friends.
            return scheme != "http" && scheme != "https"
        }
    }

    private inner class LeoWebChromeClient : WebChromeClient() {

        /**
         * Widevine permission.
         *
         * This is the only permission Leo ever grants: it is what lets a page
         * run EME and talk to the DRM module. Camera, microphone and sensors
         * are refused, always.
         */
        override fun onPermissionRequest(request: PermissionRequest) {
            val wanted = request.resources.filter {
                it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            }
            if (wanted.isEmpty()) {
                request.deny()
            } else {
                request.grant(wanted.toTypedArray())
            }
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            listener.onProgress(newProgress)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            pageTitle = title.orEmpty()
            listener.onTitle(pageTitle)
        }

        /**
         * Fullscreen video.
         *
         * The page hands us its own video surface; we reparent it over the
         * browser and keep the screen awake while it plays.
         */
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customCallback = callback
            val host = fullscreenHost
            if (host != null) {
                host.addView(
                    view,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                host.visibility = View.VISIBLE
                host.bringToFront()
            }
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            listener.onFullscreenChanged(true)
        }

        override fun onHideCustomView() {
            val view = customView
            val host = fullscreenHost
            if (view != null && host != null) host.removeView(view)
            host?.visibility = View.GONE
            customView = null
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            listener.onFullscreenChanged(false)
            // Tell the page last, and only once: several players keep the
            // video paused forever if onCustomViewHidden() never arrives.
            val callback = customCallback
            customCallback = null
            callback?.onCustomViewHidden()
        }
    }

    /** Used while tearing down, so Chromium never calls back into a dead view. */
    private class NoopWebChromeClient : WebChromeClient()

    private companion object {
        val BACKGROUND_COLOR: Int = Color.parseColor("#0A0C10")
    }
}
