package com.man3ric.leo.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.SiteEntry
import com.man3ric.leo.core.SiteStore
import com.man3ric.leo.core.UrlNormalizer
import com.man3ric.leo.core.leoPrefs

/**
 * The user's sites.
 *
 * Editable on the TV, because the sites somebody watches are their business,
 * not ours — and because waiting for a new build to add one tile is not a
 * workflow.
 */
class SitesActivity : ComponentActivity() {

    private lateinit var store: SiteStore
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sites)

        val prefs = leoPrefs()
        store = SiteStore(prefs)
        container = findViewById(R.id.list_container)

        findViewById<Button>(R.id.button_add_site).setOnClickListener { showAddDialog() }
        findViewById<Button>(R.id.button_reset_sites).setOnClickListener {
            store.reset()
            render()
        }
        findViewById<Button>(R.id.button_sites_done).setOnClickListener { finish() }

        render()
    }

    private fun render() {
        container.removeAllViews()
        val sites = store.sites()
        if (sites.isEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = getString(R.string.sites_empty)
                    setTextColor(Color.parseColor("#9AA4B2"))
                    textSize = 18f
                },
            )
            return
        }

        sites.forEachIndexed { index, site ->
            container.addView(row(site, index))
        }
    }

    private fun row(site: SiteEntry, index: Int): ViewGroup {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padding = (12 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, padding / 2)
        }

        val label = TextView(this).apply {
            text = site.name
            setTextColor(Color.parseColor("#F3F5F9"))
            textSize = 20f
            maxLines = 2
            isFocusable = true
            setOnClickListener {
                startActivity(
                    Intent(this@SitesActivity, BrowserActivity::class.java)
                        .putExtra(BrowserActivity.EXTRA_URL, site.url),
                )
            }
        }
        row.addView(
            label,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

        // The home site is pinned: it is the app's front door, so it is not
        // offered for removal.
        if (site.url == SiteStore.homeSite().url) {
            val pinned = TextView(this).apply {
                text = getString(R.string.sites_pinned)
                setTextColor(Color.parseColor("#4ADE80"))
                textSize = 15f
            }
            row.addView(pinned)
            return row
        }

        val remove = Button(this).apply {
            text = getString(R.string.sites_remove)
            setTextColor(Color.parseColor("#F3F5F9"))
            textSize = 15f
            isFocusable = true
            setBackgroundResource(R.drawable.bg_button)
            setOnClickListener {
                store.removeAt(index)
                render()
            }
        }
        row.addView(
            remove,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        return row
    }

    private fun showAddDialog() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
        }

        val nameField = EditText(this).apply {
            hint = getString(R.string.sites_name_hint)
            setTextColor(Color.parseColor("#F3F5F9"))
            textSize = 18f
            isSingleLine = true
        }
        val urlField = EditText(this).apply {
            hint = getString(R.string.sites_url_hint)
            setTextColor(Color.parseColor("#F3F5F9"))
            textSize = 18f
            isSingleLine = true
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        form.addView(nameField)
        form.addView(urlField)

        AlertDialog.Builder(this)
            .setTitle(R.string.sites_add)
            .setView(form)
            .setPositiveButton(R.string.sites_add) { _, _ ->
                val name = nameField.text?.toString()?.trim().orEmpty()
                val url = UrlNormalizer.normalize(urlField.text?.toString().orEmpty())
                if (name.isNotEmpty() && url != null) {
                    store.add(name, url)
                    render()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
