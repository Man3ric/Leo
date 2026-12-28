package com.man3ric.leo.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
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
import com.man3ric.leo.R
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

    /** Where the WebView lives, so it can be rebuilt if its renderer dies. */
    private var contentContainer: ViewGroup? = null

    /** The last http(s) page we navigated to — what a rebuild reloads. */
    private var lastUrl: String? = null

    private var lastJsError: String = ""
    private var lastJsErrorAt: Long = 0L
    private var lastRecreateAt: Long = 0L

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
     * Called when the page itself fails to load.
     *
     * A blank page with no explanation is the hardest kind of bug to report
     * from a couch, so the reason is passed on and written down where the
     * Diagnostics screen can show it.
     */
    var onLoadError: ((url: String, description: String) -> Unit)? = null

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
        return buildWebView() != null
    }

    /**
     * Builds and configures a fresh WebView with the current plan. Used at
     * start-up and again when a page's renderer process dies: on a low-RAM
     * TV that is a when, not an if, and the alternative to rebuilding is a
     * black screen the user has to interpret as a broken site.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView? {
        val web = try {
            WebView(activity)
        } catch (t: Throwable) {
            creationError = t
            return null
        }
        webView = web
        creationError = null
        web.isFocusable = true
        web.isFocusableInTouchMode = true

        try {
            applySettings(web, plan)
        } catch (t: Throwable) {
            // A provider that rejects a setting is not worth crashing over.
        }

        web.webViewClient = LeoWebViewClient()
        web.webChromeClient = LeoWebChromeClient()
        // Installs the shim at document start where the provider supports
        // it; older providers get the onPageStarted fallback instead. (This
        // call was missing — the function existed but nothing invoked it, so
        // on supporting providers the shim simply never ran.)
        injectShim(web)
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            onDownload?.invoke(url, userAgent, contentDisposition, mimeType, contentLength)
        }

        val debuggable = (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)
        return web
    }

    /** Attaches the WebView to the view hierarchy. */
    fun attach(container: ViewGroup) {
        contentContainer = container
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
        if (url.startsWith("http")) lastUrl = url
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

    /** Gives the page keyboard focus, so the remote drives the page. */
    fun requestPageFocus() {
        try {
            webView?.requestFocus()
        } catch (t: Throwable) {
            // A dead renderer must not take the key handling down with it.
        }
    }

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

    /**
     * Rebuilds the WebView after its renderer process died and reloads the
     * page that was on screen. Guarded against a renderer that dies again
     * immediately: one rebuild per few seconds, then the error state stands
     * and the user sees the message instead of a black screen.
     */
    private fun recreateAfterRendererGone(dead: WebView) {
        if (released) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRecreateAt < RENDERER_RECREATE_GUARD_MILLIS) {
            listener.onStateChanged(State.ERROR)
            return
        }
        lastRecreateAt = now
        val container = contentContainer
        val url = lastUrl ?: dead.url
        try {
            (dead.parent as? ViewGroup)?.removeView(dead)
        } catch (t: Throwable) {
            // Best effort: destroying a dead view is the part that matters.
        }
        try {
            dead.destroy()
        } catch (t: Throwable) {
            // Ignore: the renderer is already gone.
        }
        if (webView === dead) webView = null
        if (container == null) return
        buildWebView() ?: return
        attach(container)
        if (!url.isNullOrBlank()) loadUrl(url) else listener.onStateChanged(State.LOADED)
    }

    /**
     * Records a page JavaScript error where Diagnostics can show it.
     *
     * A blank page with no explanation was the hardest failure to report
     * from a couch: the HTML loaded, the app script threw (on an old engine,
     * usually a builtin that does not exist yet), and nothing on screen said
     * why. The same error repeated within a few seconds is recorded once.
     */
    private fun noteJsError(text: String) {
        val trimmed = text.take(300)
        val now = SystemClock.elapsedRealtime()
        if (trimmed == lastJsError && now - lastJsErrorAt < JS_ERROR_REPEAT_MILLIS) return
        lastJsError = trimmed
        lastJsErrorAt = now
        onLoadError?.invoke(currentUrl().orEmpty(), "JavaScript error: $trimmed")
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
            // Chrome's own default: an http resource inside an https page is
            // allowed. Free streaming sites serve their video this way, and
            // refusing it leaves a black rectangle where the film should be.
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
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

        try {
            // Ask the system not to kill our renderer first when memory is
            // tight. A renderer death mid-scroll is the single worst kind
            // of jank this device can produce.
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        } catch (t: Throwable) {
            // A hint, not a requirement.
        }

        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.setBackgroundColor(BACKGROUND_COLOR)

        try {
            // First-party cookies are what an anti-bot guard (DDoS-Guard and
            // friends) relies on: it sets its clearance cookie, then serves
            // the real page once the browser sends it back. Accept them
            // explicitly rather than trusting a provider default, and accept
            // third-party ones per policy — which is every profile now.
            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(web, settingsPlan.allowThirdPartyCookies)
        } catch (t: Throwable) {
            // Ignore: cookie policy is a preference, not a requirement.
        }

        maybeEnableDarkening(web)
    }

    /**
     * Free dark mode, when the provider supports it. Turbo only (see
     * [WebSettingsPlan.allowAlgorithmicDarkening]): on weaker profiles the
     * repaint cost is not worth a cosmetic.
     *
     * It is a real win on a TV: a dark page at night is easier on the eyes
     * and, on an OLED panel, cheaper to drive.
     */
    private fun maybeEnableDarkening(web: WebView) {
        if (!plan.allowAlgorithmicDarkening) return
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, true)
            }
        } catch (t: Throwable) {
            // Cosmetic only.
        }
    }

    /**
     * Everything a page gets at document start: the capability shim, the
     * D-pad navigation, and (optionally) flattened motion. Built fresh each
     * time because the plan is the only input that changes.
     */
    private fun pageScript(): String? {
        val parts = mutableListOf<String>()
        shimScript?.takeIf { it.isNotBlank() }?.let { parts += it }
        if (plan.dpadNavigationEnabled) parts += DpadNav.script(accentHex())
        if (plan.reduceMotion) parts += Shim.reducedMotionScript()
        return parts.joinToString("\n").takeIf { it.isNotBlank() }
    }

    /** Leo's accent colour as #RRGGBB, for the D-pad focus ring. */
    private fun accentHex(): String = try {
        val rgb = activity.getColor(R.color.leo_accent) and 0xFFFFFF
        "#" + Integer.toHexString(rgb).uppercase().padStart(6, '0')
    } catch (t: Throwable) {
        DpadNav.FALLBACK_ACCENT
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
        val script = pageScript() ?: return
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
            if (url.startsWith("http")) lastUrl = url
            listener.onStateChanged(State.LOADING)
            listener.onProgress(0)
            // Fallback path for providers without document-start scripts.
            val script = pageScript()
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
            if (!request.isForMainFrame) return
            listener.onStateChanged(State.ERROR)
            onLoadError?.invoke(
                request.url?.toString().orEmpty(),
                "error ${error.errorCode} ${error.description?.toString().orEmpty()}",
            )
        }

        /**
         * A 4xx/5xx main-frame response still renders (an anti-bot challenge
         * page is usually a 403 with a body), so this is not an error state —
         * but it is exactly the fact needed to tell "the site refused us"
         * from "the page broke", so it is written down.
         */
        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            if (!request.isForMainFrame) return
            val status = errorResponse.statusCode
            if (status >= 400) {
                onLoadError?.invoke(
                    request.url?.toString().orEmpty(),
                    "the site answered HTTP $status",
                )
            }
        }

        /**
         * The render process behind the page was killed — OOM on a small TV
         * is the usual reason. Without this override the dead WebView keeps
         * showing a black screen; with it, Leo rebuilds the WebView and
         * reloads the page, and the death is recorded for Diagnostics.
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            onLoadError?.invoke(
                view.url.orEmpty(),
                if (detail.didCrash()) {
                    "the page renderer crashed — reopening the page"
                } else {
                    "the page renderer was closed by the system — reopening the page"
                },
            )
            recreateAfterRendererGone(view)
            // True: we have taken responsibility for the dead view and
            // destroyed it, which is what the contract asks for.
            return true
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val scheme = request.url?.scheme?.lowercase() ?: return false
            // http and https are the web. `about:blank` is what a pop-up
            // starts life as, and `blob:` is what a MediaSource player
            // streams from — refusing either leaves a blank page.
            if (scheme == "http" || scheme == "https" ||
                scheme == "about" || scheme == "blob"
            ) {
                return false
            }
            // intent://, market://, file://, javascript:, data: and friends.
            return true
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
        /**
         * Page JavaScript errors, recorded for Diagnostics.
         *
         * This is how a blank page explains itself: on an old engine the app
         * script throws on startup (a missing builtin is the classic case)
         * and the DOM stays empty. Without this callback that failure is
         * invisible from the couch; with it, Diagnostics names the error.
         */
        override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
            if (message != null && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                val source = message.sourceId().orEmpty().substringAfterLast('/')
                noteJsError("${message.message()} ($source:${message.lineNumber()})")
            }
            return true
        }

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
         * A pop-up window.
         *
         * A lot of streaming sites open their player with `window.open()`.
         * With pop-ups refused, the script gets nothing back and the user
         * gets a blank page — which is exactly the symptom we were chasing.
         *
         * Leo keeps exactly one WebView, so the pop-up's first real
         * navigation is moved into the WebView the user is already looking
         * at, and the throwaway window is destroyed.
         */
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            return try {
                val popup = WebView(activity)
                popup.settings.javaScriptEnabled = true
                popup.settings.domStorageEnabled = true
                popup.settings.mediaPlaybackRequiresUserGesture = plan.mediaPlaybackRequiresUserGesture
                popup.settings.allowFileAccess = false
                popup.settings.allowContentAccess = false
                try {
                    CookieManager.getInstance()
                        .setAcceptThirdPartyCookies(popup, plan.allowThirdPartyCookies)
                } catch (t: Throwable) {
                    // Cookie policy is a preference, not a requirement.
                }
                popup.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                        if (url.isBlank() || url == "about:blank") return
                        v.stopLoading()
                        val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }
                            .getOrNull()
                        if (scheme != "http" && scheme != "https") {
                            // Not something the browser should follow.
                            destroyLater(v)
                            return
                        }
                        destroyLater(v)
                        view.loadUrl(url)
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                true
            } catch (t: Throwable) {
                false
            }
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

    /**
     * Destroys a throwaway pop-up WebView.
     *
     * The framework still owns the pop-up for a moment after the callback
     * returns, so the destroy is delayed: doing it inline can take Chromium
     * down with it.
     */
    private fun destroyLater(popup: WebView) {
        activity.window.decorView.postDelayed({
            try {
                popup.stopLoading()
                popup.destroy()
            } catch (t: Throwable) {
                // A pop-up that will not die is not fatal.
            }
        }, POPUP_LIFETIME_MILLIS)
    }

    private companion object {
        val BACKGROUND_COLOR: Int = Color.parseColor("#0A0C10")

        /** How long a throwaway pop-up is allowed to live, in milliseconds. */
        const val POPUP_LIFETIME_MILLIS = 300L

        /** The same JavaScript error is written down at most this often. */
        const val JS_ERROR_REPEAT_MILLIS = 30_000L

        /** Minimum gap between automatic WebView rebuilds after a renderer death. */
        const val RENDERER_RECREATE_GUARD_MILLIS = 10_000L
    }
}
