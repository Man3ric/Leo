package com.man3ric.leo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.CapabilityProbe
import com.man3ric.leo.core.CapabilityReport
import com.man3ric.leo.core.Diagnostics
import com.man3ric.leo.core.leoPrefs
import com.man3ric.leo.web.MediaTypeProbe
import java.util.concurrent.Executors

/**
 * The diagnostics screen.
 *
 * This is how we debug an unknown TV: the user opens it, and the report tells
 * us the WebView provider, the decoders, the Widevine level and the memory
 * situation. It ships in the first milestone on purpose — every assumption
 * in Leo's plan is a guess until a real device answers it.
 *
 * The report is long and the screen is a remote control, so two things matter:
 * the plain-English summary sits at the very top where it can be read without
 * scrolling, and the D-pad scrolls the rest. A `ScrollView` on its own does
 * not scroll with a D-pad — nothing inside it is focusable — so the scroll is
 * driven by hand here.
 */
class DiagnosticsActivity : ComponentActivity() {

    private lateinit var reportText: TextView
    private lateinit var scrollView: ScrollView
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)

        reportText = findViewById(R.id.text_report)
        scrollView = findViewById(R.id.scroll_report)

        findViewById<Button>(R.id.button_refresh).setOnClickListener { runProbe() }
        findViewById<Button>(R.id.button_share).setOnClickListener { shareReport() }
        findViewById<Button>(R.id.button_copy).setOnClickListener { copyReport() }
        findViewById<Button>(R.id.button_close).setOnClickListener { finish() }

        wireScrolling()
        runProbe()
    }

    private fun runProbe() {
        show(getString(R.string.diagnostics_running))
        val activity = this
        executor.execute {
            val report = try {
                CapabilityProbe.probe(activity)
            } catch (t: Throwable) {
                main.post {
                    show(
                        compose(null) +
                            "\n" + getString(R.string.diagnostics_failed) + "\n" +
                            t.javaClass.name + (t.message?.let { ": $it" } ?: ""),
                    )
                }
                return@execute
            }
            main.post {
                show(compose(report))
                // The media type probe needs a live WebView, so it runs here.
                MediaTypeProbe.probe(activity) { support ->
                    main.post {
                        show(compose(report.copy(mediaTypeSupport = support)))
                    }
                }
            }
        }
    }

    /**
     * Puts text on the screen and puts the focus on it.
     *
     * The focus matters: the D-pad scrolls the report, so the report has to
     * be the thing the remote is pointing at.
     */
    private fun show(text: String) {
        reportText.text = text
        reportText.requestFocus()
    }

    /**
     * The text on screen: summary first, then the last failure, then detail.
     *
     * The summary is what a person can read off a TV screen in a photograph
     * and understand, so it must never be pushed off the bottom by a stack
     * trace.
     */
    private fun compose(report: CapabilityReport?): String {
        val builder = StringBuilder()
        if (report != null) {
            builder.append(Diagnostics.summary(report)).append('\n')
        }
        val failure = try {
            leoPrefs().lastFailure()
        } catch (t: Throwable) {
            null
        }
        if (!failure.isNullOrBlank()) {
            builder.append('\n')
                .append(getString(R.string.diagnostics_last_failure)).append('\n')
                .append(failure).append('\n')
        }
        if (report != null) {
            builder.append('\n').append(Diagnostics.details(report))
        }
        return builder.toString()
    }

    private fun shareReport() {
        val text = reportText.text?.toString().orEmpty()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Leo device report")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, getString(R.string.diagnostics_share)))
    }

    private fun copyReport() {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Leo report", reportText.text?.toString().orEmpty()),
            )
            Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            // The report is on screen anyway.
        }
    }

    /**
     * Makes the D-pad scroll the report.
     *
     * A `ScrollView` scrolls when a focused child moves, and the report is a
     * single `TextView` — nothing to move. So the up and down keys scroll it
     * by hand while the report has focus, and the focus moves on to the
     * buttons once the report is at the end.
     *
     * The key listener sits on the report itself rather than on the
     * Activity: `ComponentActivity.dispatchKeyEvent` is a restricted API, and
     * a browser that will not compile is worse than a browser that scrolls
     * in a slightly different way.
     */
    private fun wireScrolling() {
        reportText.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) {
                false
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && scrollView.canScrollVertically(1)) {
                scrollView.scrollBy(0, scrollStep())
                true
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP && scrollView.canScrollVertically(-1)) {
                scrollView.scrollBy(0, -scrollStep())
                true
            } else {
                // Nothing more to scroll: let the focus move on to the buttons.
                false
            }
        }
    }

    /** About a third of the screen per press: enough to read, quick enough. */
    private fun scrollStep(): Int {
        val height = scrollView.height
        return if (height > 0) (height / 3).coerceAtLeast(120) else 240
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
