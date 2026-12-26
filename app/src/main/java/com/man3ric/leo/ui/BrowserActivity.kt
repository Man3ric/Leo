package com.man3ric.leo.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.URLUtil
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import com.man3ric.leo.R
import com.man3ric.leo.core.BookmarkStore
import com.man3ric.leo.core.CapabilityProbe
import com.man3ric.leo.core.CapabilityReport
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.PrefStore
import com.man3ric.leo.core.ProfileSelector
import com.man3ric.leo.core.SiteStore
import com.man3ric.leo.core.UrlNormalizer
import com.man3ric.leo.core.leoApplication
import com.man3ric.leo.core.leoPrefs
import com.man3ric.leo.web.BrowserHost
import com.man3ric.leo.web.SettingsPolicy
import com.man3ric.leo.web.Shim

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
    private lateinit var bookmarks: BookmarkStore

    /** What the device probe found, kept for the Home button's summary line. */
    private var report: CapabilityReport? = null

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

        report = app?.capabilityReport
        val profile = prefs.profileOverride ?: app?.profile ?: DeviceProfile.BALANCED
        val plan = SettingsPolicy.plan(
            profile = profile,
            providerVersion = CapabilityProbe.webViewVersion(),
            blockAds = prefs.blockAds,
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

        wireToolbar()
        wireBack()

        val startUrl = intent?.getStringExtra(EXTRA_URL)
        if (!startUrl.isNullOrBlank()) {
            host.loadUrl(startUrl)
        } else {
            goHome()
        }
    }

    /** The start page: the user's tiles, and one line about this device. */
    private fun goHome() {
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
        findViewById<Button>(R.id.button_home).setOnClickListener { goHome() }
        findViewById<Button>(R.id.button_bookmarks).setOnClickListener {
            startActivity(Intent(this, BookmarksActivity::class.java))
        }
        findViewById<Button>(R.id.button_downloads).setOnClickListener { showDownloads() }
        saveButton.setOnClickListener { toggleBookmark() }

        urlField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submitUrl()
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
            val uri = Uri.parse(url)
            val request = DownloadManager.Request(uri)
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

    private fun submitUrl() {
        val target = UrlNormalizer.normalize(urlField.text?.toString().orEmpty()) ?: return
        urlField.setText(target)
        host.loadUrl(target)
    }

    private fun wireBack() {
        onBackPressedDispatcher.addCallback(this) {
            if (host.canGoBack()) {
                host.goBack()
            } else {
                finish()
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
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

    override fun onResume() {
        super.onResume()
        host.webView?.onResume()
    }

    override fun onPause() {
        host.webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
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
            // Reserved for M2 polish: hide the toolbar in fullscreen.
        }
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}
