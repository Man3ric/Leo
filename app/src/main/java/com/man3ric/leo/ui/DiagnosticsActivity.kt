package com.man3ric.leo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.CapabilityProbe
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
 */
class DiagnosticsActivity : ComponentActivity() {

    private lateinit var reportText: TextView
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostics)

        reportText = findViewById(R.id.text_report)

        findViewById<Button>(R.id.button_refresh).setOnClickListener { runProbe() }
        findViewById<Button>(R.id.button_share).setOnClickListener { shareReport() }
        findViewById<Button>(R.id.button_copy).setOnClickListener { copyReport() }
        findViewById<Button>(R.id.button_close).setOnClickListener { finish() }

        runProbe()
    }

    private fun runProbe() {
        reportText.text = getString(R.string.diagnostics_running)
        val activity = this
        executor.execute {
            val report = try {
                CapabilityProbe.probe(activity)
            } catch (t: Throwable) {
                main.post {
                    reportText.text = withFailure(
                        getString(R.string.diagnostics_failed) + "\n" + t.javaClass.name +
                            (t.message?.let { ": $it" } ?: ""),
                    )
                }
                return@execute
            }
            main.post {
                reportText.text = withFailure(Diagnostics.format(report))
                // The media type probe needs a live WebView, so it runs here.
                MediaTypeProbe.probe(activity) { support ->
                    main.post {
                        reportText.text = withFailure(
                            Diagnostics.format(report.copy(mediaTypeSupport = support)),
                        )
                    }
                }
            }
        }
    }

    /**
     * Puts the last crash, if there was one, at the top of the report.
     *
     * This is the screen the user is told to photograph, so the one thing we
     * most want to see has to be on it.
     */
    private fun withFailure(report: String): String {
        val failure = try {
            leoPrefs().lastFailure()
        } catch (t: Throwable) {
            null
        }
        if (failure.isNullOrBlank()) return report
        return getString(R.string.diagnostics_last_failure) + "\n" +
            failure + "\n\n" + report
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

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
