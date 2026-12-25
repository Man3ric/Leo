package com.man3ric.leo.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import androidx.activity.ComponentActivity
import com.man3ric.leo.R

/**
 * Leo's home screen.
 *
 * Native views, not a web page: it starts instantly and costs no memory
 * beyond the views themselves. On a 2 GB TV that matters — a home screen
 * that has to load HTML is a home screen that competes with the video.
 */
class PortalActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_portal)

        findViewById<Button>(R.id.button_browse).setOnClickListener {
            startActivity(Intent(this, BrowserActivity::class.java))
        }

        findViewById<Button>(R.id.button_diagnostics).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }

        findViewById<Button>(R.id.button_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }
}
