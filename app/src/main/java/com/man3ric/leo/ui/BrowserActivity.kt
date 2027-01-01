package com.man3ric.leo.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.man3ric.leo.R
import com.man3ric.leo.core.BookmarkStore
import com.man3ric.leo.core.CapabilityProbe
import com.man3ric.leo.core.CapabilityReport
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.PrefStore
import com.man3ric.leo.core.ProfileSelector
import com.man3ric.leo.core.SiteStore
import com.man3ric.leo.core.SubmitGuard
import com.man3ric.leo.core.UrlNormalizer
import com.man3ric.leo.core.leoApplication
import com.man3ric.leo.core.leoPrefs
import com.man3ric.leo.web.BrowserHost
import com.man3ric.leo.web.SettingsPolicy
import com.man3ric.leo.web.Shim
import com.man3ric.leo.web.SiteProfile

/**
 * The browser itself: one WebView, a URL field, and the handful of buttons a
 * remote can actually hit.
 */
class BrowserActivity : ComponentActivity() {

    private lateinit var prefs: PrefStore
    private lateinit var host: BrowserHost
    private lateinit var urlField: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var errorText: TextView
    private lateinit var webContainer: FrameLayout
    private lateinit var fullscreenHost: FrameLayout
    private lateinit var saveButton: Button
    private lateinit var chromeBar: View
    private lateinit var hintText: TextView

    /** True while the floating toolbar is on screen. */
    private var chromeVisible = false

    /** True while a page video owns the screen; the toolbar stays away. */
    private var fullscreenActive = false

    /** True between launching the Leo player and coming back from it. */
    private var awaitingPlayerReturn = false

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Learns how the Leo player visit ended. A failure latches the film
     * to the site's player; either way the result carries how far the
     * film had played, so the site's player resumes at the same spot.
     * (The position is applied in the callback on failure, and in
     * [onResume] on a plain close.)
     */
    private val playerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        playerReturnPositionMs = result.data?.getLongExtra(
            PlayerActivity.EXTRA_POSITION_MS,
            0L,
        ) ?: 0L
        if (result.resultCode == PlayerActivity.RESULT_FAILED) {
            playerFailed = true
            host.noteNativePlayerFailed(playerReturnPositionMs)
        } else if (result.resultCode == PlayerActivity.RESULT_NEXT_EPISODE) {
            playerNextEpisode = true
        }
    }

    /** Position the Leo player reached, from its result; consumed when handled. */
    private var playerReturnPositionMs = 0L

    /** True when the player result was a failure already handled above. */
    private var playerFailed = false

    /** True when the player ended an episode and the next one should play. */
    private var playerNextEpisode = false

    /** Tucks the toolbar away after a few seconds without a key press. */
    private val hideChromeRunnable = Runnable {
        if (::urlField.isInitialized && !urlField.hasFocus()) hideChrome()
    }
    private lateinit var bookmarks: BookmarkStore

    /** What the device probe found, kept for the Home button's summary line. */
    private var report: CapabilityReport? = null

    /** Guards against an on-screen keyboard sending ENTER twice. */
    private val submitGuard = SubmitGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)

        val app = leoApplication()
        prefs = leoPrefs()
        bookmarks = BookmarkStore(prefs)

        urlField = findViewById(R.id.edit_url)
        progressBar = findViewById(R.id.progress)
        errorText = findViewById(R.id.text_error)
        webContainer = findViewById(R.id.web_container)
        fullscreenHost = findViewById(R.id.fullscreen_host)
        saveButton = findViewById(R.id.button_save)
        chromeBar = findViewById(R.id.chrome_bar)
        hintText = findViewById(R.id.text_chrome_hint)

        report = app?.capabilityReport
        val profile = prefs.profileOverride ?: app?.profile ?: DeviceProfile.BALANCED
        val plan = SettingsPolicy.plan(
            profile = profile,
            providerVersion = CapabilityProbe.webViewVersion(),
            siteProfile = if (prefs.desktopLayout) SiteProfile.DESKTOP else SiteProfile.TV_TUNED,
            blockAds = prefs.blockAds,
            safeBrowsing = prefs.safeBrowsing,
            dpadNavigation = prefs.dpadNavigation,
            reduceMotion = prefs.reduceMotion,
        )

        host = BrowserHost(this, prefs, listener)
        val created = host.create(
            settingsPlan = plan,
            capabilityShim = buildShim(report?.totalRamBytes ?: 0L, report?.panelWidthPx ?: 0, report?.panelHeightPx ?: 0),
            host = fullscreenHost,
        )
        if (!created) {
            // No WebView provider on this device. Say so plainly instead of
            // leaving the user staring at a blank screen.
            errorText.visibility = View.VISIBLE
            errorText.text = getString(R.string.browser_no_webview)
            progressBar.visibility = View.GONE
            app?.let {
                it.prefs.recordFailure(
                    "could not create the WebView: " +
                        (host.creationError?.javaClass?.name ?: "unknown reason"),
                )
            }
            return
        }
        host.attach(webContainer)
        app?.registerHost(host)

        host.onDownload = { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
        // A page that will not load is the single most common problem on an
        // unknown TV, so the reason is written where Diagnostics can show it.
        host.onLoadError = { url, reason ->
            prefs.recordFailure("could not load $url — $reason")
        }
        host.nativePlayerEnabled = prefs.preferNativePlayer
        host.onOpenNativePlayer = {
            url, positionMs, headers, audioLanguage,
            subtitleUrls, subtitleLanguages, subtitleLabels, preferredSubtitle, hasNext ->
            awaitingPlayerReturn = true
            playerLauncher.launch(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_URL, url)
                    .putExtra(PlayerActivity.EXTRA_POSITION_MS, positionMs)
                    .putExtra(PlayerActivity.EXTRA_AUDIO_LANGUAGE, audioLanguage)
                    .putExtra(
                        PlayerActivity.EXTRA_SUBTITLE_URLS,
                        subtitleUrls.toTypedArray(),
                    )
                    .putExtra(
                        PlayerActivity.EXTRA_SUBTITLE_LANGUAGES,
                        subtitleLanguages.toTypedArray(),
                    )
                    .putExtra(
                        PlayerActivity.EXTRA_SUBTITLE_LABELS,
                        subtitleLabels.toTypedArray(),
                    )
                    .putExtra(PlayerActivity.EXTRA_SUBTITLE_PREFERRED, preferredSubtitle)
                    .putExtra(PlayerActivity.EXTRA_HAS_NEXT, hasNext)
                    .putExtra(
                        PlayerActivity.EXTRA_HEADER_KEYS,
                        headers.keys.toTypedArray(),
                    )
                    .putExtra(
                        PlayerActivity.EXTRA_HEADER_VALUES,
                        headers.values.toTypedArray(),
                    ),
            )
        }
        host.onNextEpisodeFailed = {
            Toast.makeText(this, R.string.player_no_more_episodes, Toast.LENGTH_LONG).show()
        }

        wireToolbar()
        wireBack()

        // Defer the first load until the WebView is attached to the window:
        // loading into a not-yet-attached WebView is a classic cause of a
        // first frame that never presents (black page until a keypress).
        // View.post queues the action until attachment when detached.
        webContainer.post { openInitial() }

        // App-style boot: full-screen page, no toolbar, remote drives the
        // page. MENU floats the toolbar back over it.
        hideChrome()
        applyImmersive()
        showBootHint()
    }

    /** What the browser shows when it opens: a site, or the tile page. */
    private fun openInitial() {
        val url = intent?.getStringExtra(EXTRA_URL)
        when {
            !url.isNullOrBlank() -> host.loadUrl(url)
            intent?.getBooleanExtra(EXTRA_START_PAGE, false) == true -> showStartPage()
            // The default homepage is the home site. This is the app's whole
            // reason to exist on this TV.
            else -> host.loadUrl(SiteStore.homeSite().url)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = intent.getStringExtra(EXTRA_URL)
        if (!url.isNullOrBlank()) {
            host.loadUrl(url)
        } else if (intent.getBooleanExtra(EXTRA_START_PAGE, false)) {
            showStartPage()
        }
    }

    /** The start page: the user's tiles, and one line about this device. */
    private fun showStartPage() {
        host.loadStartPage(
            sites = SiteStore(prefs).sites(),
            summary = deviceSummary(report),
        )
    }

    /** One line about this device, shown on the start page. */
    private fun deviceSummary(report: CapabilityReport?): String {
        if (report == null) return "Leo is starting up…"
        val mb = 1024L * 1024L
        val profile = com.man3ric.leo.core.Diagnostics.profileFor(report)
        return "Leo · ${report.totalRamBytes / mb} MB RAM · ${report.androidRelease} " +
            "· $profile profile · 1080p: ${if (report.canDecode1080p()) "yes" else "no"}"
    }

    private fun buildShim(totalRamBytes: Long, panelWidth: Int, panelHeight: Int): String {
        val memory = ProfileSelector.deviceMemoryGb(totalRamBytes)
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val width = if (panelWidth > 0) minOf(panelWidth, 1920) else 1920
        val height = if (panelHeight > 0) minOf(panelHeight, 1080) else 1080
        return Shim.script(memory, cores, width, height, 1)
    }

    private fun wireToolbar() {
        findViewById<Button>(R.id.button_back).setOnClickListener { host.goBack() }
        findViewById<Button>(R.id.button_forward).setOnClickListener { host.goForward() }
        findViewById<Button>(R.id.button_reload).setOnClickListener { host.reload() }
        findViewById<Button>(R.id.button_go).setOnClickListener { submitUrl() }
        findViewById<Button>(R.id.button_home).setOnClickListener {
            host.loadUrl(SiteStore.homeSite().url)
        }
        findViewById<Button>(R.id.button_sites).setOnClickListener { showStartPage() }
        findViewById<Button>(R.id.button_menu).setOnClickListener {
            startActivity(Intent(this, PortalActivity::class.java))
        }
        findViewById<Button>(R.id.button_bookmarks).setOnClickListener {
            startActivity(Intent(this, BookmarksActivity::class.java))
        }
        findViewById<Button>(R.id.button_downloads).setOnClickListener { showDownloads() }
        findViewById<Button>(R.id.button_player_retry).setOnClickListener {
            if (!host.nativePlayerEnabled) {
                Toast.makeText(this, R.string.browser_player_off, Toast.LENGTH_LONG).show()
            } else {
                host.retryNativePlayer()
                Toast.makeText(
                    this, R.string.browser_player_retry_done, Toast.LENGTH_SHORT,
                ).show()
            }
        }
        findViewById<Button>(R.id.button_skip_server).setOnClickListener {
            when (val skipped = host.skipCurrentServer()) {
                null -> Toast.makeText(
                    this, R.string.browser_skip_server_unknown, Toast.LENGTH_LONG,
                ).show()

                else -> {
                    val (hostName, newly) = skipped
                    Toast.makeText(
                        this,
                        getString(
                            if (newly) R.string.browser_skip_server_done
                            else R.string.browser_skip_server_already,
                            hostName,
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        saveButton.setOnClickListener { toggleBookmark() }

        urlField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submitUrl()
                true
            } else {
                false
            }
        }

        // A TV's on-screen keyboard often sends ENTER as a key event rather
        // than as an editor action, so both are handled. Without this the
        // user has to move the focus to the Go button by hand.
        urlField.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    submitUrl()
                }
                true
            } else {
                false
            }
        }
    }

    /**
     * Saves or unsaves the page on screen.
     *
     * The button says what it will do: "Save" when the page is not saved
     * yet, "Saved" when it is. A remote user should not have to remember
     * which state they are in.
     */
    private fun toggleBookmark() {
        val url = host.currentUrl() ?: return
        if (!url.startsWith("http")) {
            Toast.makeText(this, R.string.browser_save_no_page, Toast.LENGTH_SHORT).show()
            return
        }
        val title = host.currentTitle()
        val added = bookmarks.toggle(url, title)
        saveButton.setText(if (added) R.string.browser_saved else R.string.browser_save)
        Toast.makeText(
            this,
            if (added) R.string.bookmark_added else R.string.bookmark_removed,
            Toast.LENGTH_SHORT,
        ).show()
    }

    /** Keeps the Save button honest as the user moves between pages. */
    private fun refreshSaveButton() {
        val url = host.currentUrl()
        val saved = url != null && url.startsWith("http") && bookmarks.isBookmarked(url)
        saveButton.setText(if (saved) R.string.browser_saved else R.string.browser_save)
    }

    /**
     * Hands a download to the system download manager.
     *
     * Leo does not write files itself: the system manager already knows how
     * to put a file in the TV's Downloads folder, and it tells the user when
     * the download finishes.
     */
    private fun startDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
    ) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
            request.setMimeType(mimeType)
            if (userAgent.isNotBlank()) {
                request.addRequestHeader("User-Agent", userAgent)
            }
            request.setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
            request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            request.setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                URLUtil.guessFileName(url, contentDisposition, mimeType),
            )
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, R.string.browser_download_started, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.browser_download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /** Opens whatever the TV uses to show downloads. */
    private fun showDownloads() {
        try {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            Toast.makeText(this, R.string.browser_downloads_hint, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Loads whatever is in the URL field.
     *
     * The field takes a URL or a search, so the user never has to know the
     * difference. Both the on-screen keyboard's ENTER and the Go button come
     * through here.
     */
    private fun submitUrl() {
        val target = UrlNormalizer.normalize(urlField.text?.toString().orEmpty()) ?: return
        // An on-screen keyboard can deliver ENTER as a key event *and* as an
        // editor action. Loading twice would restart the page under the user.
        if (!submitGuard.shouldSubmit(target, SystemClock.elapsedRealtime())) return
        urlField.setText(target)
        host.loadUrl(target)
        // The keyboard has done its job: close it and hand the remote back
        // to the page, or every arrow press would just move the caret.
        urlField.clearFocus()
        hideIme()
        host.requestPageFocus()
        if (chromeVisible) scheduleAutoHide()
    }

    /** True while a BACK-press drag check is in flight. */
    private var backDropCheckPending = false

    private fun wireBack() {
        onBackPressedDispatcher.addCallback(this) {
            // A picked-up remote drag owns BACK first: dropping the
            // row is what BACK means mid-drag. (Page JS never sees
            // the BACK key, so the host asks it explicitly.) Only
            // when no drag is active does BACK do its usual job.
            if (!backDropCheckPending) {
                backDropCheckPending = true
                host.dropDragIfActive { dropped ->
                    backDropCheckPending = false
                    if (!dropped) performBack()
                }
            }
        }
    }

    private fun performBack() {
        when {
            // In page fullscreen, BACK leaves fullscreen — the site's
            // own controls may never appear for a remote user.
            fullscreenActive -> host.exitFullscreen()

            urlField.hasFocus() -> {
                // Typing: BACK closes the keyboard, nothing more.
                urlField.clearFocus()
                hideIme()
                host.requestPageFocus()
                scheduleAutoHide()
            }

            host.canGoBack() -> {
                // With the toolbar up, BACK tucks it away first —
                // taking the user away from the page they just opened
                // the toolbar over would be a nasty surprise.
                if (chromeVisible) hideChrome() else host.goBack()
            }

            chromeVisible -> finish()

            // Start of the history, toolbar hidden: bring the toolbar
            // up (one more BACK then leaves, via the branch above).
            else -> showChrome()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                toggleChrome()
            }
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            -> {
                host.sendMediaKey("toggle")
                return true
            }

            KeyEvent.KEYCODE_MEDIA_STOP -> {
                host.sendMediaKey("pause")
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * Any interaction while the toolbar is up counts as use: the idle
     * timer restarts. While the URL field has focus (typing) the timer is
     * paused entirely — hiding the toolbar mid-sentence would be
     * unforgivable.
     *
     * This uses onUserInteraction rather than dispatchKeyEvent: the latter
     * is a restricted ComponentActivity API that lint rejects, and this
     * hook exists precisely for "the user just did something" timing.
     */
    override fun onUserInteraction() {
        super.onUserInteraction()
        if (chromeVisible && !urlField.hasFocus()) scheduleAutoHide()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersive()
            host.pokeRendering()
        }
    }

    /** Hides the system bars. Leo is full-screen; the page is the app. */
    private fun applyImmersive() {
        try {
            val controller = window.decorView.windowInsetsController ?: return
            controller.hide(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars(),
            )
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (t: Throwable) {
            // Cosmetic on any device that refuses it.
        }
    }

    private fun showChrome() {
        if (fullscreenActive) return
        chromeVisible = true
        chromeBar.visibility = View.VISIBLE
        findViewById<Button>(R.id.button_back).requestFocus()
        scheduleAutoHide()
    }

    private fun hideChrome() {
        chromeVisible = false
        cancelHideTimer()
        if (::chromeBar.isInitialized) chromeBar.visibility = View.GONE
        if (::host.isInitialized) host.requestPageFocus()
    }

    private fun toggleChrome() {
        // In page fullscreen MENU means "get me out of this".
        if (fullscreenActive) {
            host.exitFullscreen()
            return
        }
        if (chromeVisible) {
            if (::urlField.isInitialized && urlField.hasFocus()) {
                urlField.clearFocus()
                hideIme()
            }
            hideChrome()
        } else {
            showChrome()
        }
    }

    private fun scheduleAutoHide() {
        cancelHideTimer()
        handler.postDelayed(hideChromeRunnable, CHROME_IDLE_MILLIS)
    }

    private fun cancelHideTimer() {
        handler.removeCallbacks(hideChromeRunnable)
    }

    private fun hideIme() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(urlField.windowToken, 0)
        } catch (t: Throwable) {
            // Best effort: a keyboard that stays is an annoyance, not a crash.
        }
    }

    /** Shows "Press MENU…" for a few seconds so the hidden toolbar is discoverable. */
    private fun showBootHint() {
        hintText.visibility = View.VISIBLE
        handler.postDelayed({ hintText.visibility = View.GONE }, CHROME_HINT_MILLIS)
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        if (awaitingPlayerReturn) {
            // Back from the Leo player: give the web player a minute
            // before the handoff may hijack it again, and resume it
            // where Leo's left off (a failure already latched the film
            // and resumed it, in the result callback above).
            awaitingPlayerReturn = false
            if (playerNextEpisode) {
                // Series flow: straight to the next episode's page —
                // its probe handoff starts the Leo player again.
                host.openNextEpisode()
            } else if (!playerFailed) {
                host.noteNativePlayerClosed(playerReturnPositionMs)
            }
            playerNextEpisode = false
            playerFailed = false
            playerReturnPositionMs = 0L
        }
        host.webView?.onResume()
        host.pokeRendering()
    }

    override fun onPause() {
        host.webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        cancelHideTimer()
        leoApplication()?.unregisterHost(host)
        host.release()
        super.onDestroy()
    }

    private val listener = object : BrowserHost.Listener {
        override fun onStateChanged(state: BrowserHost.State) {
            when (state) {
                BrowserHost.State.LOADING -> {
                    errorText.visibility = View.GONE
                    progressBar.visibility = View.VISIBLE
                }

                BrowserHost.State.LOADED -> {
                    errorText.visibility = View.GONE
                    progressBar.visibility = View.GONE
                    host.currentUrl()?.let { urlField.setText(it) }
                    refreshSaveButton()
                    host.pokeRendering()
                }

                BrowserHost.State.ERROR -> {
                    errorText.visibility = View.VISIBLE
                    progressBar.visibility = View.GONE
                }

                BrowserHost.State.IDLE -> Unit
            }
        }

        override fun onProgress(progress: Int) {
            progressBar.progress = progress
            progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onTitle(title: String) {
            refreshSaveButton()
        }

        override fun onFullscreenChanged(fullscreen: Boolean) {
            fullscreenActive = fullscreen
            if (fullscreen) {
                hideChrome()
                host.requestPageFocus()
            } else {
                applyImmersive()
            }
        }
    }

    companion object {
        const val EXTRA_URL = "url"

        /** Show the tile page instead of the default homepage. */
        const val EXTRA_START_PAGE = "start_page"

        /** How long the floating toolbar stays up without a key press. */
        const val CHROME_IDLE_MILLIS = 4_500L

        /** How long the boot hint ("Press MENU…") stays on screen. */
        const val CHROME_HINT_MILLIS = 4_500L
    }
}
