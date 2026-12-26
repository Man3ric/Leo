package com.man3ric.leo.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.BookmarkStore
import com.man3ric.leo.core.SiteEntry
import com.man3ric.leo.core.leoPrefs

/**
 * The user's bookmarks.
 *
 * Kept local, like the history: nothing is uploaded, and nothing is uploaded
 * *from* here either. The list is a single column so a D-pad only has to walk
 * up and down.
 */
class BookmarksActivity : ComponentActivity() {

    private lateinit var store: BookmarkStore
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_bookmarks)

        store = BookmarkStore(leoPrefs())
        container = findViewById(R.id.list_container)

        findViewById<Button>(R.id.button_clear_bookmarks).setOnClickListener {
            store.clear()
            render()
        }
        findViewById<Button>(R.id.button_bookmarks_done).setOnClickListener { finish() }

        render()
    }

    private fun render() {
        container.removeAllViews()
        val bookmarks = store.bookmarks()
        if (bookmarks.isEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = getString(R.string.bookmarks_empty)
                    setTextColor(Color.parseColor("#9AA4B2"))
                    textSize = 18f
                },
            )
            return
        }

        bookmarks.forEachIndexed { index, entry ->
            container.addView(row(entry, index))
        }
    }

    private fun row(entry: SiteEntry, index: Int): ViewGroup {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padding = (12 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, padding / 2)
        }

        val label = TextView(this).apply {
            text = entry.name
            setTextColor(Color.parseColor("#F3F5F9"))
            textSize = 20f
            maxLines = 2
            isFocusable = true
            setOnClickListener {
                startActivity(
                    Intent(this@BookmarksActivity, BrowserActivity::class.java)
                        .putExtra(BrowserActivity.EXTRA_URL, entry.url),
                )
            }
        }
        row.addView(
            label,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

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
}
