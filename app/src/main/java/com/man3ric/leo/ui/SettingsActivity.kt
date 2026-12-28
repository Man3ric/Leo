package com.man3ric.leo.ui

import android.graphics.Rect
import android.os.Bundle
import android.view.ViewTreeObserver
import android.widget.Button
import androidx.activity.ComponentActivity
import com.man3ric.leo.R
import com.man3ric.leo.core.DeviceProfile
import com.man3ric.leo.core.PrefStore
import com.man3ric.leo.core.leoApplication
import com.man3ric.leo.core.leoPrefs

/**
 * Settings, kept to what a couch remote can operate: a few big buttons and
 * one toggle. No sliders, no text fields, no nested menus.
 */
class SettingsActivity : ComponentActivity() {

    private lateinit var prefs: PrefStore

    /**
     * Keeps the focused row on screen: whenever the remote moves focus,
     * ask the scroll container to bring the newly focused button into
     * view. The framework often does this itself; doing it explicitly is
     * what makes DOWN past the fold actually scroll on a TV.
     */
    private val focusScrollListener =
        ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (newFocus != null && newFocus.width > 0 && newFocus.height > 0) {
                newFocus.requestRectangleOnScreen(
                    Rect(0, 0, newFocus.width, newFocus.height),
                    true,
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(focusScrollListener)

        prefs = leoPrefs()
        val app = leoApplication()

        val autoButton = findViewById<Button>(R.id.button_profile_auto)
        val conservativeButton = findViewById<Button>(R.id.button_profile_conservative)
        val balancedButton = findViewById<Button>(R.id.button_profile_balanced)
        val turboButton = findViewById<Button>(R.id.button_profile_turbo)
        val blockingButton = findViewById<Button>(R.id.button_toggle_blocking)
        val tvLayoutButton = findViewById<Button>(R.id.button_layout_tv)
        val desktopLayoutButton = findViewById<Button>(R.id.button_layout_desktop)
        val safeBrowsingButton = findViewById<Button>(R.id.button_toggle_safe_browsing)
        val dpadNavButton = findViewById<Button>(R.id.button_toggle_dpad_nav)
        val reduceMotionButton = findViewById<Button>(R.id.button_toggle_reduce_motion)
        val nativePlayerButton = findViewById<Button>(R.id.button_toggle_native_player)
        val stretchVideoButton = findViewById<Button>(R.id.button_toggle_stretch_video)
        val skippedServersButton = findViewById<Button>(R.id.button_skipped_servers)
        val remoteDragButton = findViewById<Button>(R.id.button_toggle_remote_drag)

        findViewById<Button>(R.id.button_settings_close).setOnClickListener { finish() }

        fun render() {
            val selected = prefs.profileOverride
            val effective = selected ?: app?.profile ?: DeviceProfile.BALANCED
            autoButton.text = getString(
                R.string.settings_profile_auto,
                effective.label,
            )
            conservativeButton.isActivated = selected == DeviceProfile.CONSERVATIVE
            balancedButton.isActivated = selected == DeviceProfile.BALANCED
            turboButton.isActivated = selected == DeviceProfile.TURBO
            blockingButton.text = getString(
                if (prefs.blockAds) R.string.settings_block_ads_on
                else R.string.settings_block_ads_off,
            )
            tvLayoutButton.isActivated = !prefs.desktopLayout
            desktopLayoutButton.isActivated = prefs.desktopLayout
            safeBrowsingButton.text = getString(
                if (prefs.safeBrowsing) R.string.settings_safe_browsing_on
                else R.string.settings_safe_browsing_off,
            )
            dpadNavButton.text = getString(
                if (prefs.dpadNavigation) R.string.settings_remote_nav_on
                else R.string.settings_remote_nav_off,
            )
            reduceMotionButton.text = getString(
                if (prefs.reduceMotion) R.string.settings_reduce_motion_on
                else R.string.settings_reduce_motion_off,
            )
            nativePlayerButton.text = getString(
                if (prefs.preferNativePlayer) R.string.settings_native_player_on
                else R.string.settings_native_player_off,
            )
            stretchVideoButton.text = getString(
                if (prefs.stretchVideo) R.string.settings_stretch_on
                else R.string.settings_stretch_off,
            )
            remoteDragButton.text = getString(
                if (prefs.remoteDrag) R.string.settings_remote_drag_on
                else R.string.settings_remote_drag_off,
            )
            val skippedCount = prefs.blockedStreamHosts.size
            skippedServersButton.text = getString(
                if (skippedCount > 0) R.string.settings_skipped_servers
                else R.string.settings_skipped_servers_none,
                skippedCount,
            )
        }

        autoButton.setOnClickListener {
            prefs.profileOverride = null
            render()
        }
        conservativeButton.setOnClickListener {
            prefs.profileOverride = DeviceProfile.CONSERVATIVE
            render()
        }
        balancedButton.setOnClickListener {
            prefs.profileOverride = DeviceProfile.BALANCED
            render()
        }
        turboButton.setOnClickListener {
            prefs.profileOverride = DeviceProfile.TURBO
            render()
        }
        blockingButton.setOnClickListener {
            prefs.blockAds = !prefs.blockAds
            render()
        }
        tvLayoutButton.setOnClickListener {
            prefs.desktopLayout = false
            render()
        }
        desktopLayoutButton.setOnClickListener {
            prefs.desktopLayout = true
            render()
        }
        safeBrowsingButton.setOnClickListener {
            prefs.safeBrowsing = !prefs.safeBrowsing
            render()
        }
        dpadNavButton.setOnClickListener {
            prefs.dpadNavigation = !prefs.dpadNavigation
            render()
        }
        reduceMotionButton.setOnClickListener {
            prefs.reduceMotion = !prefs.reduceMotion
            render()
        }
        nativePlayerButton.setOnClickListener {
            prefs.preferNativePlayer = !prefs.preferNativePlayer
            render()
        }
        stretchVideoButton.setOnClickListener {
            prefs.stretchVideo = !prefs.stretchVideo
            render()
        }
        remoteDragButton.setOnClickListener {
            prefs.remoteDrag = !prefs.remoteDrag
            render()
        }
        skippedServersButton.setOnClickListener {
            if (prefs.blockedStreamHosts.isNotEmpty()) {
                prefs.blockedStreamHosts = emptySet()
            }
            render()
        }

        render()
    }

    override fun onDestroy() {
        try {
            val observer = window.decorView.viewTreeObserver
            if (observer.isAlive) {
                observer.removeOnGlobalFocusChangeListener(focusScrollListener)
            }
        } catch (t: Throwable) {
            // The window is going away either way.
        }
        super.onDestroy()
    }
}
