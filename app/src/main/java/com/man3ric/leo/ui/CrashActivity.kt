package com.man3ric.leo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.man3ric.leo.R

/**
 * The crash screen.
 *
 * When something goes wrong on an unfamiliar TV, the stack trace is the only
 * thing that matters. This screen shows it, and offers to copy it, so the
 * user can send it back instead of describing a symptom.
 *
 * It runs in its own process (see the manifest), so it still works when the
 * main process is in a bad way.
 */
class CrashActivity : ComponentActivity() {

    private var report: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_crash)

        report = intent?.getStringExtra(EXTRA_ERROR).orEmpty()

        val text = findViewById<TextView>(R.id.text_crash)
        text.text = if (report.isBlank()) {
            getString(R.string.crash_unknown)
        } else {
            report
        }

        findViewById<Button>(R.id.button_copy_crash).setOnClickListener { copyReport() }
        findViewById<Button>(R.id.button_crash_close).setOnClickListener { finishAndRemoveTask() }
    }

    private fun copyReport() {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Leo crash", report))
        } catch (t: Throwable) {
            // Nothing to do; the text is on screen anyway.
        }
    }

    companion object {
        const val EXTRA_ERROR = "error"
    }
}
