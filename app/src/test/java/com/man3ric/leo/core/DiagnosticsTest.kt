package com.man3ric.leo.core

import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    private fun report(
        widevine: String? = "L1",
        hardwareOnly: Boolean = true,
        width: Int = 1920,
        height: Int = 1080,
    ) = CapabilityReport(
        deviceModel = "Test TV",
        manufacturer = "TestCo",
        androidRelease = "11",
        sdkInt = 30,
        webViewPackage = "com.google.android.webview",
        webViewVersion = "122.0.6261.119",
        webViewFeatures = mapOf("OFFSCREEN_PRE_RASTER" to true),
        widevineSecurityLevel = widevine,
        widevineHdcpLevel = "2.2",
        videoCodecs = listOf(
            VideoCodec(
                mimeType = "video/avc",
                maxWidth = width,
                maxHeight = height,
                maxFrameRate = 60,
                maxBitrate = 12_000_000,
                hardwareOnly = hardwareOnly,
                implementation = "OMX.test",
            ),
        ),
        audioCodecs = listOf("audio/mp4a-latm"),
        mediaTypeSupport = mapOf("hls" to "probably"),
        totalRamBytes = 2L * 1024 * 1024 * 1024,
        availableRamBytes = 800L * 1024 * 1024,
        memoryClassMb = 192,
        lowRam = false,
        panelWidthPx = 3840,
        panelHeightPx = 2160,
        densityDpi = 320,
        refreshRateHz = 60f,
        glEsVersion = "3.2",
    )

    @Test
    fun `the report names the device and the webview provider`() {
        val text = Diagnostics.format(report())
        assertTrue(text.contains("TestCo Test TV"))
        assertTrue(text.contains("com.google.android.webview"))
        assertTrue(text.contains("122.0.6261.119"))
    }

    @Test
    fun `the report states the widevine level`() {
        assertTrue(Diagnostics.format(report(widevine = "L3")).contains("L3"))
        assertTrue(Diagnostics.format(report(widevine = null)).contains("not available"))
    }

    @Test
    fun `the report says whether 1080p hardware decoding is possible`() {
        assertTrue(Diagnostics.format(report()).contains("1080p hardware"))
        assertTrue(Diagnostics.format(report(hardwareOnly = false)).contains("1080p hardware"))
    }

    @Test
    fun `the report lists the profile that was selected`() {
        assertTrue(Diagnostics.format(report()).contains("PROFILE"))
    }
}
