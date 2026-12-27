package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    private fun report(
        widevine: String? = "L1",
        hardwareOnly: Boolean = true,
        width: Int = 1920,
        height: Int = 1080,
        webViewVersion: String? = "122.0.6261.119",
    ) = CapabilityReport(
        deviceModel = "Test TV",
        manufacturer = "TestCo",
        androidRelease = "11",
        sdkInt = 30,
        webViewPackage = "com.google.android.webview",
        webViewVersion = webViewVersion,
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

    @Test
    fun `the summary is short enough to read from a photograph`() {
        val summary = Diagnostics.summary(report())
        // Five lines: browser, video, memory, profile, DRM. The point of the
        // summary is that a person can read it off a TV from across a room.
        assertEquals(5, summary.trim().lines().size)
        assertTrue(summary.contains("Web browser : OK"))
        assertTrue(summary.contains("1080p hardware decode OK"))
        assertTrue(summary.contains("L1 (full HD possible)"))
    }

    @Test
    fun `the summary warns when the webview engine is too old for modern sites`() {
        // The developer's TV ships WebView 83. Modern app frameworks (Svelte
        // asks for Chrome 96+) call builtins that do not exist there, so the
        // page dies on load with no visible error — the summary must say so.
        val old = Diagnostics.summary(report(webViewVersion = "83.0.4103.120"))
        assertTrue(old.contains("TOO OLD"))
        assertTrue(old.contains("version 83"))
        assertTrue(old.contains("update Android System WebView or Chrome"))

        val modern = Diagnostics.summary(report(webViewVersion = "122.0.6261.119"))
        assertTrue(!modern.contains("TOO OLD"))
    }

    @Test
    fun `the summary says so when there is no webview provider`() {
        val text = Diagnostics.summary(report().copy(webViewPackage = null, webViewVersion = null))
        assertTrue(text.contains("MISSING"))
    }

    @Test
    fun `the details carry the technical half`() {
        val details = Diagnostics.details(report())
        assertTrue(details.contains("WEBVIEW"))
        assertTrue(details.contains("com.google.android.webview"))
        assertTrue(details.contains("VIDEO DECODERS"))
        assertTrue(details.contains("AUDIO DECODERS"))
        // The summary is not repeated in the details: it is shown separately.
        assertTrue(!details.contains("Web browser : OK"))
    }

    @Test
    fun `the full report has the summary first and the details second`() {
        val text = Diagnostics.format(report())
        val summaryAt = text.indexOf("Web browser : OK")
        val detailsAt = text.indexOf("WEBVIEW")
        assertTrue(summaryAt > 0)
        assertTrue(detailsAt > summaryAt)
    }
}
