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
import com.man3ric.leo.core.LanguageHint
import com.man3ric.leo.core.NextEpisode
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.PrefStore
import com.man3ric.leo.core.SiteEntry
import com.man3ric.leo.R
import org.json.JSONObject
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

    /** Leo's native player handoff switch (Settings -> Leo player). */
    var nativePlayerEnabled: Boolean = true

    /** A stream was found playing in the page; the activity opens the Leo player. */
    var onOpenNativePlayer: ((
        url: String,
        positionMs: Long,
        headers: Map<String, String>,
        audioLanguage: String,
        subtitleUrls: List<String>,
        subtitleLanguages: List<String>,
        subtitleLabels: List<String>,
        preferredSubtitle: Int,
        hasNext: Boolean,
    ) -> Unit)? = null

    /**
     * One master playlist per stream HOST (url/headers + first/last
     * seen). The first playlist a host serves is its master (later
     * ones are video-only renditions — keeping the last was the
     * silent-film bug). Different hosts are different servers: when
     * the user switches servers mid-page we must hand over the NEW
     * server's master, not the previous server's stale one. The map
     * snapshot is replaced atomically (the sniffer writes from
     * Chromium threads); [playlistLock] serialises updates/resets.
     */
    private class PlaylistRecord(
        val url: String,
        val headers: Map<String, String>,
        val firstAt: Long,
        var lastAt: Long,
    )

    private val playlistLock = Any()

    @Volatile
    private var playlistsByHost: Map<String, PlaylistRecord> = emptyMap()

    /** Last playlist request seen anywhere (trial freshness). */
    @Volatile
    private var lastPlaylistSniffAt: Long = 0L

    private var lastHandoffAt: Long = 0L
    private var suppressHandoffUntil: Long = 0L

    /**
     * The user left Leo's player on purpose: stay with the site's
     * player until the toolbar "Leo player: retry" re-arms takeover.
     * (Previously a timed suppression merely delayed the next grab.)
     */
    private var handoffHeldByUser: Boolean = false

    /** Stream (query-free) the Leo player last failed on; never re-grab it. */
    private var failedStreamKey: String? = null

    /** Page the Leo player last failed on; never re-grab from it. */
    private var failedPageUrl: String? = null

    private var lastHandoffUrl: String = ""

    /**
     * Where the Leo player had got to when it handed the film back.
     * Applied to the site's player at once, and kept for a few minutes
     * in case the page had to reload (dead renderer) before its video
     * element exists again.
     */
    private var pendingResumePositionMs: Long = 0L
    private var pendingResumePageUrl: String = ""
    private var pendingResumeDeadlineMs: Long = 0L

    // Site-player audio-stall detection (decoded byte counters).
    private var stallLastAudioBytes: Long = -1L
    private var stallLastVideoBytes: Long = -1L
    private var stallAudioLastChangeAt: Long = 0L
    private var stallVideoLastChangeAt: Long = 0L
    private var stallAudioSeen: Boolean = false
    private var lastAudioNudgeAt: Long = 0L

    /**
     * Host that served the most recent (sniffed or handed-over) stream.
     * Written on the background thread by the sniffer and on the main
     * thread at handoff; read by "Skip server".
     */
    @Volatile private var lastStreamHost: String = ""

    /** Every playlist URL seen on this page (newest last, capped). */
    @Volatile private var sniffedPlaylistUrls: List<String> = emptyList()

    /** Subtitle files (.vtt/.srt) seen on this page (newest last, capped). */
    @Volatile private var subtitleUrls: List<String> = emptyList()
    @Volatile private var subtitleSniffedAt: Long = 0L

    /** "Next Episode" link from the latest probe, if the page offers one. */
    private var lastNextEpisodeUrl: String = ""

    /** Page the "Next Episode" link was captured on (SPA-safe). */
    private var nextEpisodePageUrl: String = ""

    /** Subtitle tracks the page's player declares (latest probe). */
    @Volatile private var domSubtitleTracks: List<DomSubtitleTrack> = emptyList()

    /**
     * Auto-next trial state: [trialCandidates] are being verified by
     * loading them in turn; [trialIndex] >= 0 while a trial runs. The
     * poll declares success when the candidate page actually plays,
     * and moves on (or gives up) at the trial deadline.
     */
    private var trialCandidates: List<String> = emptyList()
    private var trialIndex: Int = -1
    private var trialStartedAt: Long = 0L
    private var trialDeadlineAt: Long = 0L

    /** Called when every next-episode candidate proved a dud. */
    var onNextEpisodeFailed: (() -> Unit)? = null

    /** Page the current sniffed playlist belongs to (SPA-safe reset). */
    @Volatile private var sniffPageUrl: String? = null

    /**
     * The page address as last seen on the main thread. The playlist
     * sniffer runs on Chromium's background thread, where touching the
     * WebView is a fatal error — it reads this cached copy instead.
     * Refreshed on page start/finish and on every poll.
     */
    @Volatile private var currentPageUrl: String = ""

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
        startPolling(web)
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

    /**
     * Asks the WebView to draw again.
     *
     * Some TV WebViews leave the first frame undrawn — a black page until
     * any key press happens to invalidate the surface. An explicit poke on
     * load-finish and on window focus is the cheap cure.
     */
    /**
     * Forces a frame out of the compositor.
     *
     * View.invalidate() alone does not do this on a hardware-accelerated
     * WebView: the renderer composites into the surface itself and only
     * produces frames when the page paints. The visible symptom was a
     * black page that stayed black until the first D-pad press (our JS
     * focus/scroll forced a paint). So the poke also asks the page to
     * repaint (a resize dispatch plus a 1px scroll wiggle) and repeats
     * itself a couple of times — right after a navigation the first
     * frames are the ones that stall, and script-heavy apps repaint
     * again as they hydrate.
     */
    fun pokeRendering() {
        applyRenderPoke()
        val web = webView ?: return
        try {
            web.removeCallbacks(renderPokeRunnable)
            web.postDelayed(renderPokeRunnable, FIRST_FRAME_RETRY_MILLIS)
            web.postDelayed(renderPokeRunnable, FIRST_FRAME_RETRY_MILLIS * 2)
        } catch (t: Throwable) {
            // A dead renderer will be rebuilt by the gone-handler.
        }
    }

    private val renderPokeRunnable = Runnable { applyRenderPoke() }

    private fun applyRenderPoke() {
        val web = webView ?: return
        try {
            web.invalidate()
            web.postInvalidateOnAnimation()
            web.requestLayout()
            web.onResume()
            web.evaluateJavascript(FIRST_FRAME_NUDGE_SCRIPT, null)
        } catch (t: Throwable) {
            // A dead renderer will be rebuilt by the gone-handler.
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
        // The drag helper must register its capture listener BEFORE
        // DpadNav's, so it can claim OK/arrows on draggable rows.
        if (prefs.remoteDrag) parts += DragHelper.script()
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
            noteSubtitleRequest(request)
            notePlaylistRequest(request)
            if (isSkippedStreamRequest(request)) {
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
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
            // A manual navigation cancels an auto-next trial; our own
            // candidate load (url == current candidate) keeps it alive.
            if (trialIndex >= 0 && url != trialCandidates.getOrNull(trialIndex)) {
                trialIndex = -1
                trialCandidates = emptyList()
            }
            if (url.startsWith("http")) lastUrl = url
            synchronized(playlistLock) { playlistsByHost = emptyMap() }
            lastPlaylistSniffAt = 0L
            sniffPageUrl = url
            sniffedPlaylistUrls = emptyList()
            subtitleUrls = emptyList()
            subtitleSniffedAt = 0L
            lastNextEpisodeUrl = ""
            nextEpisodePageUrl = ""
            domSubtitleTracks = emptyList()
            currentPageUrl = url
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
            currentPageUrl = url
            listener.onStateChanged(State.LOADED)
            view.invalidate()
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
            if (nativePlayerEnabled && !handoffHeldByUser && request.isForMainFrame) {
                val target = request.url?.toString().orEmpty()
                if (isDirectMediaUrl(target)) {
                    onOpenNativePlayer?.invoke(
                        target,
                        0L,
                        mapOf("User-Agent" to plan.userAgent),
                        "",
                        emptyList(),
                        emptyList(),
                        emptyList(),
                        -1,
                        false,
                    )
                    return true
                }
            }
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
            hideCustomViewNow()
        }
    }

    /**
     * Leaves page fullscreen video, if any. MENU/BACK in fullscreen call
     * this: a remote user whose player controls never appear (they wake on
     * mousemove) must never be trapped in a black rectangle.
     */
    fun exitFullscreen() {
        if (customView != null) hideCustomViewNow()
    }

    private fun hideCustomViewNow() {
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

    /**
     * The user just came back from the Leo player: do not re-hijack for
     * a while (now: until the user re-arms via the toolbar retry),
     * and put the site's player back where Leo's left off —
     * it was paused at the handoff spot, which reads as "the film
     * restarted" otherwise.
     */
    fun noteNativePlayerClosed(positionMs: Long = 0L) {
        // Leaving on purpose means staying with the site's player:
        // no automatic re-grab until the user re-arms via the toolbar
        // retry. The position hand-back still applies.
        handoffHeldByUser = true
        resumeWebVideoAt(positionMs)
    }

    /**
     * The Leo player came back with a failure (stream with no audio
     * track, or a playback error). Latch the stream and the page so
     * the handoff never grabs this film again: the site's own player
     * is the fallback, and re-grabbing every suppress-window expiry
     * turned the native player into a nuisance that stole the film
     * every minute. A different film (different stream and page) is
     * unaffected.
     */
    fun noteNativePlayerFailed(positionMs: Long = 0L) {
        val key = streamKeyOf(lastHandoffUrl)
        if (key.isNotBlank()) failedStreamKey = key
        val page = webView?.url
        if (!page.isNullOrBlank()) failedPageUrl = page
        // The site's player takes over — at the spot Leo's reached,
        // not back at the beginning.
        resumeWebVideoAt(positionMs)
    }

    private fun streamKeyOf(url: String): String =
        url.substringBefore('?').substringBefore('#')

    /**
     * The playlist to hand over for [pageUrl]: the most recently
     * active server host's MASTER playlist (its first-seen one).
     * Switching servers mid-page fetches the new server's master, so
     * its host becomes the freshest and wins — the previous server's
     * stream is never handed over stale.
     */
    private fun chosenPlaylist(pageUrl: String?): PlaylistRecord? {
        if (pageUrl.isNullOrBlank() || sniffPageUrl != pageUrl) return null
        val now = SystemClock.elapsedRealtime()
        val record = playlistsByHost.values.maxByOrNull { it.lastAt } ?: return null
        return if (now - record.lastAt < PLAYLIST_FRESH_MILLIS ||
            now - record.firstAt < PLAYLIST_FRESH_MILLIS
        ) {
            record
        } else {
            null
        }
    }

    /**
     * Polls the page for a playing <video> and hands it to the Leo player.
     *
     * The probe takes the largest video on the page. A direct media URL is
     * handed over as-is; a blob: (MSE) URL cannot be, so the first
     * playlist request of this page load (.m3u8/.mpd) is used instead —
     * usually the master playlist, which carries the audio renditions
     * the later video-only variant playlists lack. MSE players fetch
     * their playlists over the network, where we can see them, and the
     * headers they sent ride along.
     */
    private fun startPolling(web: WebView) {
        web.postDelayed(
            object : Runnable {
                override fun run() {
                    if (released || webView !== web) return
                    pollVideo(web)
                    web.postDelayed(this, VIDEO_POLL_MILLIS)
                }
            },
            VIDEO_POLL_MILLIS,
        )
    }

    private fun pollVideo(web: WebView) {
        if (!nativePlayerEnabled || released) return
        // Refresh the cached page address from the main thread (the
        // background-thread sniffer reads it) and clear a stale
        // playlist left over from a previous SPA page.
        val pageNow = web.url
        if (!pageNow.isNullOrBlank()) {
            currentPageUrl = pageNow
            if (sniffPageUrl != null && sniffPageUrl != pageNow) {
                synchronized(playlistLock) { playlistsByHost = emptyMap() }
                lastPlaylistSniffAt = 0L
                sniffPageUrl = pageNow
                sniffedPlaylistUrls = emptyList()
                subtitleUrls = emptyList()
                subtitleSniffedAt = 0L
                lastNextEpisodeUrl = ""
                nextEpisodePageUrl = ""
                domSubtitleTracks = emptyList()
            }
        }
        try {
            web.evaluateJavascript(VIDEO_PROBE_SCRIPT) { result -> onVideoProbe(result) }
        } catch (t: Throwable) {
            // A page that refuses the probe is left in peace.
        }
    }

    private fun onVideoProbe(result: String?) {
        if (result.isNullOrBlank() || result == "null") {
            // No video at all: a running auto-next trial still times out.
            checkNextEpisodeTrial(playingNow = false)
            return
        }
        val obj = try {
            JSONObject(result.trim())
        } catch (t: Throwable) {
            return
        }
        val src = obj.optString("src", "")
        val paused = obj.optBoolean("p", true)
        val readyState = obj.optInt("r", 0)
        val positionSec = obj.optDouble("t", 0.0)
        val nextUrl = obj.optString("nx", "")
        if (nextUrl.startsWith("http")) {
            lastNextEpisodeUrl = nextUrl
            nextEpisodePageUrl = webView?.url.orEmpty()
        }
        parseDomSubtitleTracks(obj.optString("st", ""))
        val durationSec = obj.optDouble("d", 0.0)
        val audioBytes = obj.optLong("ab", -1L)
        val videoBytes = obj.optLong("vb", -1L)
        maybeApplyPendingResume(positionSec, readyState)
        checkAudioStall(
            audioBytes, videoBytes, paused, readyState, positionSec, durationSec,
        )
        checkNextEpisodeTrial(playingNow = !paused && readyState >= 2)
        if (paused || readyState < 2) return

        val now = SystemClock.elapsedRealtime()
        if (handoffHeldByUser || now < suppressHandoffUntil ||
            now - lastHandoffAt < HANDOFF_COOLDOWN_MILLIS
        ) return

        val pageNow = webView?.url
        val chosenUrl: String
        val headers = mutableMapOf<String, String>()
        when {
            isDirectMediaUrl(src) -> chosenUrl = src

            (src.startsWith("blob:") || src.isBlank()) &&
                chosenPlaylist(pageNow) != null -> {
                val record = chosenPlaylist(pageNow)!!
                chosenUrl = record.url
                headers.putAll(record.headers)
            }

            else -> return
        }

        // A stream/page the Leo player already failed on stays with the
        // site's player — no repeated grabbing.
        if ((failedStreamKey != null && streamKeyOf(chosenUrl) == failedStreamKey) ||
            (failedPageUrl != null && pageNow == failedPageUrl)) {
            return
        }

        lastHandoffUrl = chosenUrl
        lastHandoffAt = now
        try {
            Uri.parse(chosenUrl).host?.lowercase()?.takeIf { it.isNotBlank() }?.let {
                lastStreamHost = it
            }
        } catch (t: Throwable) {
            // Host tracking is best-effort.
        }
        if (!headers.containsKey("User-Agent")) headers["User-Agent"] = plan.userAgent
        pauseWebVideos()
        val audioHint = LanguageHint.audioHintFrom(sniffedPlaylistUrls, chosenUrl)
            .ifBlank { LanguageHint.pageAudioHint(pageNow.orEmpty()) }
        val subs = buildSubtitleHandoff(audioHint)
        onOpenNativePlayer?.invoke(
            chosenUrl,
            (positionSec * 1000).toLong(),
            headers,
            audioHint,
            subs.urls,
            subs.languages,
            subs.labels,
            subs.preferred,
            computeNextCandidates(pageNow.orEmpty()).isNotEmpty(),
        )
    }

    /** Seeks the site's player to [positionMs] and plays; remembers it for a reload. */
    private fun resumeWebVideoAt(positionMs: Long) {
        val safeMs = positionMs.coerceAtLeast(0L)
        pendingResumePositionMs = safeMs
        pendingResumePageUrl = webView?.url.orEmpty()
        pendingResumeDeadlineMs =
            SystemClock.elapsedRealtime() + PENDING_RESUME_WINDOW_MILLIS
        try {
            webView?.evaluateJavascript(resumeVideoScript(safeMs), null)
        } catch (t: Throwable) {
            // The poll re-applies the pending resume when a video appears.
        }
    }

    /** "Seek to N seconds and play" for the page's largest video. */
    private fun resumeVideoScript(positionMs: Long): String {
        val seconds = (positionMs / 1000).toString() + "." +
            (positionMs % 1000).toString().padStart(3, '0')
        return "(function(){try{var vs=document.querySelectorAll('video');var best=null;var ba=-1;" +
            "for(var i=0;i<vs.length;i++){var v=vs[i];var r=v.getBoundingClientRect();" +
            "var a=r.width*r.height;if(a>ba){ba=a;best=v;}}if(!best)return;" +
            "var t=" + seconds + ";if(t>0&&(!isFinite(best.duration)||t<best.duration-2))" +
            "{try{best.currentTime=t;}catch(e){}}" +
            "try{var pr=best.play();if(pr&&pr.catch)pr.catch(function(){});}catch(e){}" +
            "}catch(e){}})()"
    }

    /**
     * Applies a remembered Leo-player position to the site's player once
     * its video element is back (after a renderer-death reload, say).
     * Runs from the poll, so it also validates page and deadline.
     */
    private fun maybeApplyPendingResume(positionSec: Double, readyState: Int) {
        val targetMs = pendingResumePositionMs
        if (targetMs <= 0) return
        val now = SystemClock.elapsedRealtime()
        val pageNow = webView?.url
        if (now > pendingResumeDeadlineMs ||
            (pageNow != null && pageNow != pendingResumePageUrl)
        ) {
            pendingResumePositionMs = 0L
            return
        }
        if (readyState < 1) return
        if (kotlin.math.abs(positionSec * 1000.0 - targetMs.toDouble()) <= 5_000.0) {
            pendingResumePositionMs = 0L // Already there (the immediate seek landed).
            return
        }
        try {
            webView?.evaluateJavascript(resumeVideoScript(targetMs), null)
        } catch (t: Throwable) {
            return // Try again next poll.
        }
        pendingResumePositionMs = 0L
    }

    /**
     * Works around the site player's dying-audio glitch: on some
     * servers (Cinejoy's "Light" is the known one) the audio
     * rendition's signed URL expires after minutes, the picture
     * plays on in silence, and only a page reload (fresh URLs)
     * brings the sound back. If decoded-audio bytes flatline while
     * video keeps flowing, nudge the player 10s ahead — that forces
     * a fresh fragment load, the same cure as the reload, without
     * losing the film's place or the page itself.
     */
    private fun checkAudioStall(
        audioBytes: Long,
        videoBytes: Long,
        paused: Boolean,
        readyState: Int,
        positionSec: Double,
        durationSec: Double,
    ) {
        if (audioBytes < 0 || videoBytes < 0) return // Counters unsupported here.
        val now = SystemClock.elapsedRealtime()
        if (paused || readyState < 2) {
            // Re-baseline while not playing: a pause is not a stall.
            stallLastAudioBytes = audioBytes
            stallLastVideoBytes = videoBytes
            stallAudioLastChangeAt = now
            stallVideoLastChangeAt = now
            return
        }
        if (audioBytes > stallLastAudioBytes) {
            if (stallLastAudioBytes >= 0) stallAudioSeen = true
            stallLastAudioBytes = audioBytes
            stallAudioLastChangeAt = now
        } else if (audioBytes < stallLastAudioBytes) {
            stallLastAudioBytes = audioBytes // Counter reset (new stream).
            stallAudioLastChangeAt = now
        }
        if (videoBytes > stallLastVideoBytes) {
            stallLastVideoBytes = videoBytes
            stallVideoLastChangeAt = now
        } else if (videoBytes < stallLastVideoBytes) {
            stallLastVideoBytes = videoBytes
            stallVideoLastChangeAt = now
        }
        val audioStalled = stallAudioSeen &&
            now - stallAudioLastChangeAt > AUDIO_STALL_MILLIS &&
            now - stallVideoLastChangeAt < AUDIO_STALL_MILLIS
        val nearEnd = durationSec > 0 && durationSec - positionSec < 20.0
        if (audioStalled && !nearEnd &&
            now - lastAudioNudgeAt > AUDIO_NUDGE_COOLDOWN_MILLIS
        ) {
            lastAudioNudgeAt = now
            stallAudioLastChangeAt = now // Give the nudge time to work.
            try {
                prefs.recordFailure("site player audio stall: nudged +10s")
            } catch (t: Throwable) {
                // Diagnostics are best-effort.
            }
            try {
                webView?.evaluateJavascript(AUDIO_NUDGE_SCRIPT, null)
            } catch (t: Throwable) {
                // A nudge that fails to run changes nothing.
            }
        }
    }

    /** A subtitle track the page's player declares (from the probe). */
    private data class DomSubtitleTrack(
        val src: String,
        val language: String,
        val label: String,
        val kind: String,
        val mode: String,
    )

    /** Subtitle candidates handed to the Leo player, plus the pick. */
    private data class SubtitleHandoff(
        val urls: List<String>,
        val languages: List<String>,
        val labels: List<String>,
        val preferred: Int,
    )

    private fun parseDomSubtitleTracks(raw: String) {
        val tracks = if (raw.isBlank()) {
            emptyList()
        } else {
            raw.split(';').mapNotNull { entry ->
                val fields = entry.split('~')
                if (fields.size < 5) {
                    null
                } else {
                    DomSubtitleTrack(
                        fields[0].trim(), fields[1].trim(), fields[2].trim(),
                        fields[3].trim(), fields[4].trim(),
                    )
                }
            }
        }
        domSubtitleTracks = tracks
    }

    /**
     * Builds the subtitle handoff: every candidate the Leo player can
     * show (the page's declared tracks first, then sniffed subtitle
     * files), and the index to prefer — the track the SITE's player is
     * actually showing wins, then the device language, then the site's
     * audio language. With no external candidate, the site's showing
     * language (or an in-band rendition hint) still rides along as a
     * single blank-url hint so the player can mirror it in-band.
     */
    private fun buildSubtitleHandoff(audioHint: String): SubtitleHandoff {
        val urls = mutableListOf<String>()
        val languages = mutableListOf<String>()
        val labels = mutableListOf<String>()
        fun add(url: String, language: String, label: String) {
            if (url.isBlank() || url in urls || urls.size >= 8) return
            urls += url
            languages += language
            labels += label
        }
        for (track in domSubtitleTracks) {
            if (track.src.isBlank()) continue
            val lang = track.language.ifBlank { LanguageHint.tokenOf(track.src).orEmpty() }
            add(track.src, lang, track.label.ifBlank { LanguageHint.nameFor(lang) ?: lang })
        }
        val fresh = if (subtitleUrls.isNotEmpty() &&
            SystemClock.elapsedRealtime() - subtitleSniffedAt < PLAYLIST_FRESH_MILLIS
        ) {
            subtitleUrls
        } else {
            emptyList()
        }
        for (url in fresh) {
            val lang = LanguageHint.tokenOf(url).orEmpty()
            add(url, lang, LanguageHint.nameFor(lang) ?: lang)
        }
        if (urls.isEmpty()) {
            val showing = domSubtitleTracks.firstOrNull { it.mode == "showing" }
            val lang = showing?.language?.takeIf { it.isNotBlank() }
                ?: LanguageHint.subtitleHintFrom(sniffedPlaylistUrls).orEmpty()
            return if (lang.isNotBlank()) {
                SubtitleHandoff(listOf(""), listOf(lang), listOf(""), 0)
            } else {
                SubtitleHandoff(emptyList(), emptyList(), emptyList(), -1)
            }
        }
        return SubtitleHandoff(
            urls, languages, labels,
            preferredSubtitleCandidateIndex(languages, labels, audioHint),
        )
    }

    private fun preferredSubtitleCandidateIndex(
        languages: List<String>,
        labels: List<String>,
        audioHint: String,
    ): Int {
        val showing = domSubtitleTracks.firstOrNull { it.mode == "showing" }
        val deviceLang = java.util.Locale.getDefault().language.lowercase()
        val wanted = listOfNotNull(
            showing?.language?.takeIf { it.isNotBlank() },
            deviceLang.takeIf { it.isNotBlank() },
            audioHint.takeIf { it.isNotBlank() },
        ).distinct()
        for (code in wanted) {
            for (i in languages.indices) {
                if (LanguageHint.matches(languages[i], labels.getOrNull(i), code)) return i
            }
        }
        if (showing != null && showing.label.isNotBlank()) {
            for (i in labels.indices) {
                if (labels[i].contains(showing.label, ignoreCase = true)) return i
            }
        }
        return 0
    }

    /**
     * Next-episode candidates for [pageUrl]: the page's own "Next
     * Episode" link when the probe captured one HERE, then the
     * addresses derived from the episode URL itself (same-season next,
     * then next season's first). Empty for films.
     */
    private fun computeNextCandidates(pageUrl: String): List<String> {
        val out = mutableListOf<String>()
        val dom = lastNextEpisodeUrl
        if (dom.startsWith("http") && nextEpisodePageUrl.isNotBlank() &&
            nextEpisodePageUrl == pageUrl
        ) {
            out += dom
        }
        for (candidate in NextEpisode.candidatesFor(pageUrl)) {
            if (candidate !in out) out += candidate
        }
        return out
    }

    /**
     * The Leo player ended an episode and another may follow: load the
     * first candidate and watch (via the poll) whether it truly plays.
     * A candidate that does not play within the trial window falls
     * through to the next (e.g. next season's opener after a finale),
     * and the chain stops when none play. False when nothing follows
     * (a film, or no derivable episode address).
     */
    fun openNextEpisode(): Boolean {
        val candidates = computeNextCandidates(webView?.url.orEmpty())
        if (candidates.isEmpty()) return false
        clearFailureLatch()
        trialCandidates = candidates
        trialIndex = 0
        trialStartedAt = SystemClock.elapsedRealtime()
        trialDeadlineAt = trialStartedAt + NEXT_TRIAL_TIMEOUT_MILLIS
        loadUrl(candidates[0])
        return true
    }

    /** Poll-time verdict on a running auto-next trial; see [openNextEpisode]. */
    private fun checkNextEpisodeTrial(playingNow: Boolean) {
        if (trialIndex < 0) return
        val now = SystemClock.elapsedRealtime()
        if (playingNow || lastPlaylistSniffAt > trialStartedAt) {
            trialIndex = -1
            trialCandidates = emptyList()
            return
        }
        if (now >= trialDeadlineAt) advanceNextEpisodeTrial()
    }

    private fun advanceNextEpisodeTrial() {
        trialIndex += 1
        val next = trialCandidates.getOrNull(trialIndex)
        if (next == null) {
            trialIndex = -1
            trialCandidates = emptyList()
            try {
                onNextEpisodeFailed?.invoke()
            } catch (t: Throwable) {
                // The toast is best-effort.
            }
            return
        }
        trialStartedAt = SystemClock.elapsedRealtime()
        trialDeadlineAt = trialStartedAt + NEXT_TRIAL_TIMEOUT_MILLIS
        loadUrl(next)
    }

    private fun pauseWebVideos() {
        try {
            webView?.evaluateJavascript(PAUSE_VIDEOS_SCRIPT, null)
        } catch (t: Throwable) {
            // The native player covers the screen anyway.
        }
    }

    private fun noteSubtitleRequest(request: WebResourceRequest) {
        // Runs on Chromium's background thread: plain fields only.
        try {
            val url = request.url?.toString() ?: return
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            val isSubFile = SUBTITLE_EXTENSIONS.any { path.endsWith(it) }
            val isSubPath = path.contains("subtitle") || path.contains("caption")
            if (!isSubFile && !isSubPath) return
            subtitleUrls = (subtitleUrls + url).takeLast(24)
            subtitleSniffedAt = SystemClock.elapsedRealtime()
        } catch (t: Throwable) {
            // Best-effort, like the playlist sniffer.
        }
    }

    private fun notePlaylistRequest(request: WebResourceRequest) {
        // Runs on Chromium's background thread: never touch the WebView
        // here (a 0.3.6 crash — WebView methods are main-thread only).
        // The current page address comes from the main-thread cache.
        try {
            val url = request.url?.toString() ?: return
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            if (!path.endsWith(".m3u8") && !path.endsWith(".mpd")) return
            try {
                request.url.host?.lowercase()?.takeIf { it.isNotBlank() }?.let {
                    lastStreamHost = it
                }
            } catch (t: Throwable) {
                // Host tracking is best-effort.
            }
            sniffedPlaylistUrls = (sniffedPlaylistUrls + url).takeLast(16)
            val now = SystemClock.elapsedRealtime()
            lastPlaylistSniffAt = now
            // First playlist PER HOST wins (see chosenPlaylist): later ones
            // from the same host are usually video-only renditions, while
            // a new host is a new server whose master must replace the old
            // server's. A page change (including SPA navigation, which
            // never fires onPageStarted) resets the slate. Blocked hosts
            // (ads/trackers) never enter the map, so they cannot pose as
            // the current server.
            val pageNow = currentPageUrl.takeIf { it.isNotBlank() }
            val hostKey = try {
                request.url.host?.lowercase().orEmpty()
            } catch (t: Throwable) {
                ""
            }
            synchronized(playlistLock) {
                if (pageNow != null && pageNow != sniffPageUrl) {
                    sniffPageUrl = pageNow
                    playlistsByHost = emptyMap()
                }
                if (hostKey.isNotBlank() && !Blocklist.isBlocked(url)) {
                    val existing = playlistsByHost[hostKey]
                    if (existing != null) {
                        existing.lastAt = now
                    } else {
                        val headers = try {
                            HashMap(request.requestHeaders)
                        } catch (t: Throwable) {
                            emptyMap()
                        }
                        playlistsByHost = playlistsByHost +
                            (hostKey to PlaylistRecord(url, headers, now, now))
                    }
                }
            }
        } catch (t: Throwable) {
            // Sniffing is best-effort; it must never kill a page load.
        }
    }

    /**
     * True when this request belongs to a host the user skipped via
     * "Skip server" (the main frame is never blocked). The whole host
     * is blocked, not just media: Cinejoy only falls through to its
     * next server when this one yields no stream at selection time,
     * which a media-only block did not achieve. Runs on Chromium's
     * background thread: prefs reads only, never the WebView.
     */
    private fun isSkippedStreamRequest(request: WebResourceRequest): Boolean {
        return try {
            if (request.isForMainFrame) return false
            val blocked = prefs.blockedStreamHosts
            if (blocked.isEmpty()) return false
            val host = request.url?.host?.lowercase().orEmpty()
            if (host.isEmpty()) return false
            blocked.any { host == it || host.endsWith(".$it") }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Toolbar "Skip server": blocks the host serving the current stream
     * so the site falls through to its next server on the next play,
     * and clears the failure latch (it is keyed to the page too).
     *
     * @return the host and whether it was newly blocked, or null when
     *   no stream host is known yet (nothing has played).
     */
    fun skipCurrentServer(): Pair<String, Boolean>? {
        val host = lastStreamHost.takeIf { it.isNotBlank() } ?: return null
        val newly = prefs.blockStreamHost(host)
        clearFailureLatch()
        try {
            prefs.recordFailure(
                if (newly) "stream server skipped: $host"
                else "stream server already skipped: $host",
            )
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
        return host to newly
    }

    /** Toolbar "Leo player: retry": forgets the failure latch on demand. */
    fun retryNativePlayer() {
        handoffHeldByUser = false
        clearFailureLatch()
        // Take over the currently-playing stream right away (the user
        // explicitly re-armed; do not wait for the next poll tick).
        try {
            webView?.let { pollVideo(it) }
        } catch (t: Throwable) {
            // The poll picks it up within a second anyway.
        }
        try {
            prefs.recordFailure("Leo player re-armed by user (toolbar)")
        } catch (t: Throwable) {
            // Diagnostics are best-effort.
        }
    }

    /**
     * Drops an in-progress remote drag in the page, if one is active.
     * BACK never reaches page JS (Android takes it), so the activity
     * asks here first: [onResult] hears whether a drag was dropped
     * (true) or there was nothing to drop (false).
     */
    fun dropDragIfActive(onResult: (Boolean) -> Unit) {
        try {
            val web = webView
            if (web == null) {
                onResult(false)
            } else {
                web.evaluateJavascript(
                    "(window.__leoDropDrag?__leoDropDrag():false)",
                ) { result -> onResult(result == "true") }
            }
        } catch (t: Throwable) {
            onResult(false)
        }
    }

    /** Forgets everything that keeps the handoff away from the current film. */
    private fun clearFailureLatch() {
        failedStreamKey = null
        failedPageUrl = null
        suppressHandoffUntil = 0L
        lastHandoffAt = 0L
        stallLastAudioBytes = -1L
        stallLastVideoBytes = -1L
        stallAudioLastChangeAt = 0L
        stallVideoLastChangeAt = 0L
        stallAudioSeen = false
        lastAudioNudgeAt = 0L
    }

    private fun isDirectMediaUrl(url: String): Boolean {
        if (!url.startsWith("http")) return false
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return MEDIA_EXTENSIONS.any { path.endsWith(it) }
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

        const val FIRST_FRAME_RETRY_MILLIS = 450L
        const val VIDEO_POLL_MILLIS = 1_000L
        const val HANDOFF_COOLDOWN_MILLIS = 20_000L
        const val PLAYLIST_FRESH_MILLIS = 10 * 60_000L

        /** How long a Leo-player return position waits for the site's video to reappear. */
        const val PENDING_RESUME_WINDOW_MILLIS = 5 * 60_000L

        /** Decoded-audio silence (with video flowing) that counts as a stall. */
        const val AUDIO_STALL_MILLIS = 15_000L

        /** Minimum gap between site-player audio-stall nudges. */
        const val AUDIO_NUDGE_COOLDOWN_MILLIS = 120_000L

        val MEDIA_EXTENSIONS: List<String> =
            listOf(".m3u8", ".mpd", ".mp4", ".webm", ".mov", ".m4v")

        /** Subtitle file extensions worth sniffing (web players vary). */
        val SUBTITLE_EXTENSIONS: List<String> = listOf(
            ".vtt", ".srt", ".ass", ".ssa", ".stl", ".sbv", ".ttml", ".dfxp", ".lrc",
        )

        /** How long a next-episode candidate gets to prove it plays. */
        const val NEXT_TRIAL_TIMEOUT_MILLIS = 20_000L

        /** Largest <video> on the page, as JSON. duration is unused: live has none. */
        val VIDEO_PROBE_SCRIPT: String =
            "(function(){try{var vs=document.querySelectorAll('video');var best=null;var ba=-1;" +
                "for(var i=0;i<vs.length;i++){var v=vs[i];var r=v.getBoundingClientRect();" +
                "var a=r.width*r.height;if(a>ba){ba=a;best=v;}}if(!best)return null;" +
                "var nx='';var as2=document.querySelectorAll('a[href],button');" +
                "for(var q=0;q<as2.length;q++){var at=((as2[q].textContent||'')+' '+(as2[q].getAttribute('aria-label')||''));" +
                "if(/next\\s*episode|next\\s+ep\\b/i.test(at)){nx=as2[q].href||as2[q].getAttribute('data-href')||'';if(nx)break;}}" +
                "var sts='';try{var els=best.querySelectorAll('track');var tts=best.textTracks||[];var seen={};var seenL={};" +
                "for(var i2=0;i2<els.length&&i2<12;i2++){var te=els[i2];var tt=tts[i2];" +
                "var f=[te.src||'',te.srclang||te.lang||'',tt?(tt.label||te.label||''):te.label||'',tt?tt.kind:(te.kind||'subtitles'),tt?tt.mode:'disabled'];" +
                "for(var j2=0;j2<f.length;j2++){f[j2]=(''+f[j2]).replace(/[~;|]/g,' ');}" +
                "var kk=f[0]+'|'+f[1]+'|'+f[2];if(seen[kk])continue;seen[kk]=1;" +
                "seenL[(f[1]+'|'+f[2]).toLowerCase()]=1;" +
                "sts+=(sts?';':'')+f.join('~');}" +
                "for(var i3=0;i3<tts.length&&i3<12;i3++){var tx=tts[i3];var lk=((tx.language||'')+'|'+(tx.label||'')).toLowerCase();" +
                "if(seenL[lk])continue;seenL[lk]=1;" +
                "var g=['',tx.language||'',tx.label||'',tx.kind||'',tx.mode||''];" +
                "for(var j3=0;j3<g.length;j3++){g[j3]=(''+g[j3]).replace(/[~;|]/g,' ');}" +
                "sts+=(sts?';':'')+g.join('~');}}catch(e2){}" +
                "return {src:best.currentSrc||best.src||'',t:best.currentTime||0," +
                "d:best.duration||0,p:best.paused,r:best.readyState," +
                "ab:(typeof best.webkitAudioDecodedByteCount==='number'?best.webkitAudioDecodedByteCount:-1)," +
                "vb:(typeof best.webkitVideoDecodedByteCount==='number'?best.webkitVideoDecodedByteCount:-1),nx:nx,st:sts};" +
                "}catch(e){return null;}})()"

        /**
         * Makes the page repaint: a resize event forces layout+paint in the
         * renderer, and the 1px scroll wiggle guarantees a compositor frame.
         * Single quotes only, so the Kotlin string needs no escapes.
         */
        val FIRST_FRAME_NUDGE_SCRIPT: String =
            "(function(){try{window.dispatchEvent(new Event('resize'));}catch(e){}" +
                "try{var y=window.pageYOffset||0;var x=window.pageXOffset||0;" +
                "window.scrollTo(x,y+1);window.scrollTo(x,y);}catch(e){}})()"

        val PAUSE_VIDEOS_SCRIPT: String =
            "(function(){try{var vs=document.querySelectorAll('video');" +
                "for(var i=0;i<vs.length;i++){try{vs[i].pause();}catch(e){}}}catch(e){}})()"

        /** Forces the site's player onto fresh fragments (the audio-stall cure). */
        val AUDIO_NUDGE_SCRIPT: String =
            "(function(){try{var vs=document.querySelectorAll('video');var best=null;var ba=-1;" +
                "for(var i=0;i<vs.length;i++){var v=vs[i];var r=v.getBoundingClientRect();" +
                "var a=r.width*r.height;if(a>ba){ba=a;best=v;}}if(!best||best.paused)return;" +
                "try{best.currentTime=best.currentTime+10;}catch(e){}})()"
    }
}
