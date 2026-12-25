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
        assertFalse(plan.javaScriptCanOpenWindowsAutomatically)
        assertFalse(plan.supportMultipleWindows)
        assertFalse(plan.supportsZoom)
    }

    @Test
    fun `autoplay stays off and safe browsing stays on`() {
        val plan = SettingsPolicy.plan(DeviceProfile.BALANCED)
        assertTrue(plan.mediaPlaybackRequiresUserGesture)
        assertTrue(plan.safeBrowsingEnabled)
        assertTrue(plan.mixedContentNeverAllow)
    }

    @Test
    fun `third party cookies are off for every profile`() {
        DeviceProfile.entries.forEach { profile ->
            assertFalse(SettingsPolicy.plan(profile).allowThirdPartyCookies)
        }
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
}
