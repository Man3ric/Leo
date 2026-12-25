package com.man3ric.leo.ui

import android.os.Bundle
import android.widget.Button
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.LeoApplication

/**
 * Settings, kept to what a couch remote can operate: a few big buttons and
 * one toggle. No sliders, no text fields, no nested menus.
 */
class SettingsActivity : ComponentActivity() {

    private lateinit var app: LeoApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        app = application as LeoApplication

        val autoButton = findViewById<Button>(R.id.button_profile_auto)
        val conservativeButton = findViewById<Button>(R.id.button_profile_conservative)
        val balancedButton = findViewById<Button>(R.id.button_profile_balanced)
        val turboButton = findViewById<Button>(R.id.button_profile_turbo)
        val blockingButton = findViewById<Button>(R.id.button_toggle_blocking)

        findViewById<Button>(R.id.button_settings_close).setOnClickListener { finish() }

        fun render() {
            val selected = app.prefs.profileOverride
            val effective = selected ?: app.profile
            autoButton.text = getString(
                R.string.settings_profile_auto,
                effective.label,
            )
            conservativeButton.isActivated = selected == DeviceProfile.CONSERVATIVE
            balancedButton.isActivated = selected == DeviceProfile.BALANCED
            turboButton.isActivated = selected == DeviceProfile.TURBO
            blockingButton.text = getString(
                if (app.prefs.blockAds) R.string.settings_block_ads_on
                else R.string.settings_block_ads_off,
            )
        }

        autoButton.setOnClickListener {
            app.prefs.profileOverride = null
            render()
        }
        conservativeButton.setOnClickListener {
            app.prefs.profileOverride = DeviceProfile.CONSERVATIVE
            render()
        }
        balancedButton.setOnClickListener {
            app.prefs.profileOverride = DeviceProfile.BALANCED
            render()
        }
        turboButton.setOnClickListener {
            app.prefs.profileOverride = DeviceProfile.TURBO
            render()
        }
        blockingButton.setOnClickListener {
            app.prefs.blockAds = !app.prefs.blockAds
            render()
        }

        render()
    }
}
