package com.man3ric.leo.web

import com.man3ric.leo.core.DeviceProfile

/** Which family of site layouts we ask for. */
enum class SiteProfile {
    /** Mobile/TV layouts: lighter DOM, smaller images, mobile players. */
    TV_TUNED,

    /** Desktop layouts: heavier, but some services only ship a desktop player. */
    DESKTOP,
}

/** Cache behaviour, kept free of Android constants so it stays testable. */
enum class CacheMode {
    DEFAULT,
    NO_CACHE,
}

/**
 * The complete description of how the WebView should be configured.
 *
 * This is pure data: the policy lives in one place, is unit-tested, and the
 * Android-facing applier in [BrowserHost] just obeys it.
 */
data class WebSettingsPlan(
    val siteProfile: SiteProfile,
    val userAgent: String,
    val javaScriptEnabled: Boolean,
    val domStorageEnabled: Boolean,
    val databaseEnabled: Boolean,
    val allowFileAccess: Boolean,
    val allowContentAccess: Boolean,
    val geolocationEnabled: Boolean,
    val javaScriptCanOpenWindowsAutomatically: Boolean,
    val supportMultipleWindows: Boolean,
    val mediaPlaybackRequiresUserGesture: Boolean,
    val safeBrowsingEnabled: Boolean,
    val allowThirdPartyCookies: Boolean,
    val mixedContentNeverAllow: Boolean,
    val cacheMode: CacheMode,
    val blockAds: Boolean,
    val injectCapabilityShim: Boolean,
    val supportsZoom: Boolean,
)

object SettingsPolicy {

    /**
     * Builds the plan for a device profile.
     *
     * The rules are deliberately blunt: turn things off unless a streaming site
     * demonstrably needs them. Every "on" here costs RAM or CPU on a device
     * that has very little of either.
     */
    fun plan(
        profile: DeviceProfile,
        providerVersion: String? = null,
        siteProfile: SiteProfile = SiteProfile.TV_TUNED,
        blockAds: Boolean = true,
    ): WebSettingsPlan = WebSettingsPlan(
        siteProfile = siteProfile,
        userAgent = UserAgent.forProvider(providerVersion, desktop = siteProfile == SiteProfile.DESKTOP),
        javaScriptEnabled = true,
        domStorageEnabled = true,
        databaseEnabled = true,
        allowFileAccess = false,
        allowContentAccess = false,
        geolocationEnabled = false,
        javaScriptCanOpenWindowsAutomatically = false,
        supportMultipleWindows = false,
        // Autoplay costs CPU and, on a metered connection, bandwidth.
        mediaPlaybackRequiresUserGesture = true,
        safeBrowsingEnabled = true,
        allowThirdPartyCookies = profile.allowsThirdPartyCookies,
        mixedContentNeverAllow = true,
        cacheMode = CacheMode.DEFAULT,
        blockAds = blockAds,
        injectCapabilityShim = true,
        supportsZoom = false,
    )
}
