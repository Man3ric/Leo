package com.man3ric.leo.web

import com.man3ric.leo.core.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPolicyTest {

    @Test
    fun `the plan never enables file or content access`() {
        val plan = SettingsPolicy.plan(DeviceProfile.BALANCED)
        assertFalse(plan.allowFileAccess)
        assertFalse(plan.allowContentAccess)
        assertFalse(plan.geolocationEnabled)
        assertFalse(plan.supportsZoom)
    }

    @Test
    fun `pop ups are allowed, because that is how players open`() {
        // A site that opens its player with window.open() shows nothing at
        // all when pop-ups are refused. Leo folds the pop-up back into the
        // one WebView it keeps.
        val plan = SettingsPolicy.plan(DeviceProfile.BALANCED)
        assertTrue(plan.supportMultipleWindows)
        assertTrue(plan.javaScriptCanOpenWindowsAutomatically)
    }

    @Test
    fun `safe browsing stays on by default and autoplay is allowed on a tv`() {
        // A player that opens in a pop-up has no user gesture of its own,
        // so the film would never start.
        assertTrue(SettingsPolicy.plan(DeviceProfile.BALANCED).safeBrowsingEnabled)
        assertFalse(SettingsPolicy.plan(DeviceProfile.BALANCED).mediaPlaybackRequiresUserGesture)
        assertFalse(SettingsPolicy.plan(DeviceProfile.TURBO).mediaPlaybackRequiresUserGesture)
        // Conservative included: on a 1.4 GB TV that profile used to require
        // a gesture, and the player simply never started.
        assertFalse(SettingsPolicy.plan(DeviceProfile.CONSERVATIVE).mediaPlaybackRequiresUserGesture)
    }

    @Test
    fun `safe browsing can be turned off for a site that gets flagged`() {
        // Safe Browsing judges a whole domain. A free streaming service with
        // a poor reputation gets its whole site blocked, which looks to the
        // user exactly like a broken browser.
        assertFalse(
            SettingsPolicy.plan(DeviceProfile.BALANCED, safeBrowsing = false).safeBrowsingEnabled,
        )
    }

    @Test
    fun `mixed content is allowed, because a blocked player is a black box`() {
        assertFalse(SettingsPolicy.plan(DeviceProfile.BALANCED).mixedContentNeverAllow)
        assertFalse(SettingsPolicy.plan(DeviceProfile.CONSERVATIVE).mixedContentNeverAllow)
    }

    @Test
    fun `third party cookies are on for every profile`() {
        // The player usually lives in another domain's frame and keeps its
        // session in a third-party cookie, and anti-bot guards set a
        // clearance cookie the same way. A cookie costs bytes, not RAM, so
        // no profile — not even Conservative — turns them off: on the
        // developer's TV that was a blank page.
        assertTrue(SettingsPolicy.plan(DeviceProfile.BALANCED).allowThirdPartyCookies)
        assertTrue(SettingsPolicy.plan(DeviceProfile.TURBO).allowThirdPartyCookies)
        assertTrue(SettingsPolicy.plan(DeviceProfile.CONSERVATIVE).allowThirdPartyCookies)
        assertTrue(DeviceProfile.CONSERVATIVE.allowsThirdPartyCookies)
    }

    @Test
    fun `algorithmic darkening is a turbo only extra`() {
        // Darkening can force full-page repaints; on a weak board that is
        // jank in exchange for a cosmetic. Turbo has RAM and GPU to spare.
        assertFalse(SettingsPolicy.plan(DeviceProfile.CONSERVATIVE).allowAlgorithmicDarkening)
        assertFalse(SettingsPolicy.plan(DeviceProfile.BALANCED).allowAlgorithmicDarkening)
        assertTrue(SettingsPolicy.plan(DeviceProfile.TURBO).allowAlgorithmicDarkening)
    }

    @Test
    fun `remote navigation and reduced motion are plan choices`() {
        assertTrue(SettingsPolicy.plan(DeviceProfile.BALANCED).dpadNavigationEnabled)
        assertFalse(
            SettingsPolicy.plan(DeviceProfile.BALANCED, dpadNavigation = false).dpadNavigationEnabled,
        )
        assertFalse(SettingsPolicy.plan(DeviceProfile.BALANCED).reduceMotion)
        assertTrue(
            SettingsPolicy.plan(DeviceProfile.BALANCED, reduceMotion = true).reduceMotion,
        )
    }

    @Test
    fun `the user agent matches the installed provider version`() {
        val plan = SettingsPolicy.plan(DeviceProfile.BALANCED, providerVersion = "122.0.6261.119")
        assertTrue(plan.userAgent.contains("Chrome/122.0.0.0"))
        assertTrue(plan.userAgent.contains("Android 11"))
    }

    @Test
    fun `the desktop profile is opt in`() {
        val desktop = SettingsPolicy.plan(
            DeviceProfile.BALANCED,
            providerVersion = "120.0.0.0",
            siteProfile = SiteProfile.DESKTOP,
        )
        assertTrue(desktop.userAgent.contains("X11; Linux x86_64"))
        assertTrue(desktop.userAgent.contains("Chrome/120.0.0.0"))
    }

    @Test
    fun `the major version is read from the provider string`() {
        assertEquals(122, UserAgent.majorVersion("122.0.6261.119"))
        assertEquals(99, UserAgent.majorVersion("99.0.4844.88"))
        assertEquals(UserAgent.DEFAULT_CHROME_MAJOR, UserAgent.majorVersion(null))
        assertEquals(UserAgent.DEFAULT_CHROME_MAJOR, UserAgent.majorVersion("garbage"))
    }

    @Test
    fun `the shim reports the capabilities we chose`() {
        val script = Shim.script(
            deviceMemoryGb = 2,
            hardwareConcurrency = 2,
            screenWidth = 1920,
            screenHeight = 1080,
        )
        assertTrue(script.contains("'deviceMemory', 2"))
        assertTrue(script.contains("'hardwareConcurrency', 2"))
        assertTrue(script.contains("'width', 1920"))
        assertTrue(script.contains("'height', 1080"))
        assertTrue(script.contains("'maxTouchPoints', 0"))
    }

    @Test
    fun `the shim supplies the builtins modern sites call on old engines`() {
        // Svelte calls String#replaceAll (Chrome 85) while rendering its
        // first fragment; on WebView 83 that throws and the page is blank.
        // The shim must carry the polyfills, and guard each one so a modern
        // engine keeps its native implementation.
        val script = Shim.script(
            deviceMemoryGb = 2,
            hardwareConcurrency = 2,
            screenWidth = 1920,
            screenHeight = 1080,
        )
        assertTrue(script.contains("'replaceAll'"))
        assertTrue(script.contains("!String.prototype.replaceAll"))
        assertTrue(script.contains("'any'"))
        assertTrue(script.contains("!Promise.any"))
        assertTrue(script.contains("'at'"))
        assertTrue(script.contains("'hasOwn'"))
        assertTrue(script.contains("'structuredClone'"))
        assertTrue(script.contains("'randomUUID'"))
        assertTrue(script.contains("'findLast'"))
        assertTrue(script.contains("'canParse'"))
    }

    @Test
    fun `the reduced motion script flattens css animation`() {
        val script = Shim.reducedMotionScript()
        assertTrue(script.contains("__leoMotion"))
        assertTrue(script.contains("animation-duration:0.01ms"))
        assertTrue(script.contains("transition-duration:0.01ms"))
        assertTrue(script.contains("scroll-behavior:auto"))
    }
}
