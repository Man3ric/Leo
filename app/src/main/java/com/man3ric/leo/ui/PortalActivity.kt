package com.man3ric.leo.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.SiteStore

/**
 * Leo's home screen.
 *
 * Native views, not a web page: it starts instantly and costs no memory
 * beyond the views themselves. On a 2 GB TV that matters — a home screen
 * that has to load HTML is a home screen that competes with the video.
 *
 * One column of buttons: a D-pad only has to walk up and down. The first
 * thing in that column is the home site — the one the app exists for — and
 * it is twice the size of everything else.
 */
class PortalActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_portal)

        val home = SiteStore.homeSite()
        findViewById<Button>(R.id.button_home_site).apply {
            text = home.name
            setOnClickListener {
                startActivity(
                    Intent(this@PortalActivity, BrowserActivity::class.java)
                        .putExtra(BrowserActivity.EXTRA_URL, home.url),
                )
            }
        }

        findViewById<Button>(R.id.button_browse).setOnClickListener {
            startActivity(Intent(this, BrowserActivity::class.java))
        }

        findViewById<Button>(R.id.button_sites).setOnClickListener {
            startActivity(Intent(this, SitesActivity::class.java))
        }

        findViewById<Button>(R.id.button_history).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        findViewById<Button>(R.id.button_bookmarks).setOnClickListener {
            startActivity(Intent(this, BookmarksActivity::class.java))
        }

        findViewById<Button>(R.id.button_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        findViewById<Button>(R.id.button_diagnostics).setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
    }
}
