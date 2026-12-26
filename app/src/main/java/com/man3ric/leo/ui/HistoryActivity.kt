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
import com.man3ric.leo.core.LeoApplication
import com.man3ric.leo.core.PrefStore

/**
 * Recently visited pages.
 *
 * Local only, on the device. Leo never sends this anywhere.
 */
class HistoryActivity : ComponentActivity() {

    private lateinit var container: LinearLayout
    private lateinit var prefs: PrefStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        prefs = (application as LeoApplication).prefs
        container = findViewById(R.id.list_container)

        findViewById<Button>(R.id.button_clear_history).setOnClickListener {
            prefs.clearHistory()
            render()
        }
        findViewById<Button>(R.id.button_history_done).setOnClickListener { finish() }

        render()
    }

    private fun render() {
        container.removeAllViews()
        val entries = prefs.history()
        if (entries.isEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = getString(R.string.history_empty)
                    setTextColor(Color.parseColor("#9AA4B2"))
                    textSize = 18f
                },
            )
            return
        }

        entries.forEach { url ->
            val row = TextView(this).apply {
                text = url
                setTextColor(Color.parseColor("#F3F5F9"))
                textSize = 18f
                maxLines = 2
                isFocusable = true
                val padding = (14 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding)
                setOnClickListener {
                    startActivity(
                        Intent(this@HistoryActivity, BrowserActivity::class.java)
                            .putExtra(BrowserActivity.EXTRA_URL, url),
                    )
                }
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }
}
