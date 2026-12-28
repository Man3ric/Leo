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
    /** D-pad spatial navigation in pages (see DpadNav). */
    val dpadNavigationEnabled: Boolean,
    /** Flatten CSS animations/transitions for weak GPUs. */
    val reduceMotion: Boolean,
    /**
     * Algorithmic darkening. Turbo only: darkening can force the page to
     * repaint, and on a weak board that is jank bought with a cosmetic.
     */
    val allowAlgorithmicDarkening: Boolean,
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
        safeBrowsing: Boolean = true,
        dpadNavigation: Boolean = true,
        reduceMotion: Boolean = false,
    ): WebSettingsPlan = WebSettingsPlan(
        siteProfile = siteProfile,
        userAgent = UserAgent.forProvider(providerVersion, desktop = siteProfile == SiteProfile.DESKTOP),
        javaScriptEnabled = true,
        domStorageEnabled = true,
        databaseEnabled = true,
        allowFileAccess = false,
        allowContentAccess = false,
        geolocationEnabled = false,
        // Pop-ups are how a lot of streaming sites open their player. Leo has
        // exactly one WebView, so the pop-up is folded back into it — see
        // BrowserHost.onCreateWindow — rather than refused, which would leave
        // the user staring at a blank page.
        javaScriptCanOpenWindowsAutomatically = true,
        supportMultipleWindows = true,
        // Autoplay. On a phone the gesture requirement stops nuisance audio;
        // on a TV the job is to play the film, and a player that opens in a
        // pop-up has no gesture of its own — so the film would never start.
        // This is off for every profile, Conservative included: a user who
        // pressed OK on a title has given all the consent there is.
        mediaPlaybackRequiresUserGesture = false,
        // Safe Browsing judges a whole domain, and a free streaming service
        // with a poor reputation gets its whole site blocked — which looks to
        // the user exactly like a broken browser. The default stays on; the
        // Settings screen turns it off for that case.
        safeBrowsingEnabled = safeBrowsing,
        allowThirdPartyCookies = profile.allowsThirdPartyCookies,
        // A player served over http inside an https page is common on free
        // streaming sites. Refusing it gives a black rectangle where the film
        // should be, so we behave like Chrome does and allow it.
        mixedContentNeverAllow = false,
        cacheMode = CacheMode.DEFAULT,
        blockAds = blockAds,
        injectCapabilityShim = true,
        supportsZoom = false,
        dpadNavigationEnabled = dpadNavigation,
        reduceMotion = reduceMotion,
        allowAlgorithmicDarkening = profile == DeviceProfile.TURBO,
    )
}
