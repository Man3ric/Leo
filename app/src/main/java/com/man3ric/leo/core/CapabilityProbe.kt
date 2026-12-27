package com.man3ric.leo.core

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaDrm
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.webkit.WebView
import androidx.webkit.WebViewFeature

/**
 * Asks the device what it can do.
 *
 * Everything here is a local, offline question: no network, no telemetry, no
 * identifiers. The answers drive the performance profile and tell the user
 * *before* they blame us when a DRM site refuses to play.
 *
 * Call this off the main thread — enumerating codecs is not free.
 */
object CapabilityProbe {

    fun probe(context: Context, display: Display? = null): CapabilityReport {
        val appContext = context.applicationContext
        val activityManager = safe(null) {
            appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        }
        val memoryInfo = safe(null) {
            activityManager?.let { manager ->
                ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
            }
        }

        val metrics = DisplayMetrics()
        val resolvedDisplay = display ?: defaultDisplay(appContext)
        safe(Unit) {
            resolvedDisplay?.getRealMetrics(metrics)
            Unit
        }

        return CapabilityReport(
            deviceModel = safe("unknown") { Build.MODEL ?: "unknown" },
            manufacturer = safe("unknown") { Build.MANUFACTURER ?: "unknown" },
            androidRelease = safe("unknown") { Build.VERSION.RELEASE ?: "unknown" },
            sdkInt = Build.VERSION.SDK_INT,
            webViewPackage = safe(null) { webViewPackage() },
            webViewVersion = safe(null) { webViewVersion() },
            webViewFeatures = safe(emptyMap()) { webViewFeatures() },
            widevineSecurityLevel = safe(null) { widevineProperty("securityLevel") },
            widevineHdcpLevel = safe(null) { widevineProperty("hdcpLevel") },
            videoCodecs = safe(emptyList()) { videoCodecs() },
            audioCodecs = safe(emptyList()) { audioCodecs() },
            mediaTypeSupport = emptyMap(),
            totalRamBytes = memoryInfo?.totalMem ?: 0L,
            availableRamBytes = memoryInfo?.availMem ?: 0L,
            memoryClassMb = activityManager?.memoryClass ?: 0,
            lowRam = memoryInfo?.lowMemory ?: false,
            panelWidthPx = metrics.widthPixels,
            panelHeightPx = metrics.heightPixels,
            densityDpi = metrics.densityDpi,
            refreshRateHz = safe(60f) { resolvedDisplay?.refreshRate ?: 60f },
            glEsVersion = safe(null) { activityManager?.let { glEsVersion(it) } },
        )
    }

    /**
     * The main display, without asking a Context for it.
     *
     * `Context.getDisplay()` throws `UnsupportedOperationException` on
     * Android 11+ when the context is not a *visual* one, and an Application
     * is not — which killed the whole probe on a real TV. `DisplayManager`
     * has no such rule, so we go through it instead.
     */
    private fun defaultDisplay(context: Context): Display? = safe(null) {
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        manager.getDisplay(Display.DEFAULT_DISPLAY)
    }

    /**
     * Runs one step of the probe and swallows anything it throws.
     *
     * The point of the probe is to describe a device we know nothing about.
     * One unsupported API call must not turn the report into an error
     * message — the report is more useful than the exception.
     */
    private fun <T> safe(fallback: T, block: () -> T): T = try {
        block()
    } catch (t: Throwable) {
        fallback
    }

    /**
     * The WebView provider package, or null when the device has none.
     *
     * A null here is the single most important failure mode Leo has to handle:
     * on an AOSP TV without Play Store there is no Chromium WebView at all.
     */
    fun webViewPackage(): String? = webViewPackageInfo()?.packageName

    fun webViewVersion(): String? = webViewPackageInfo()?.versionName

    private fun webViewPackageInfo(): android.content.pm.PackageInfo? = try {
        @Suppress("DEPRECATION")
        WebView.getCurrentWebViewPackage()
    } catch (t: Throwable) {
        null
    }

    /** Which optional WebView features this provider actually supports. */
    fun webViewFeatures(): Map<String, Boolean> = linkedMapOf(
        "ALGORITHMIC_DARKENING" to supported(WebViewFeature.ALGORITHMIC_DARKENING),
        "DOCUMENT_START_SCRIPT" to supported(WebViewFeature.DOCUMENT_START_SCRIPT),
        "OFF_SCREEN_PRERASTER" to supported(WebViewFeature.OFF_SCREEN_PRERASTER),
        // The constant for this one is restricted to androidx.webkit itself,
        // so the feature name is spelled out. The value is identical.
        "REQUESTED_WITH_HEADER_ALLOW_LIST" to supported("REQUESTED_WITH_HEADER_ALLOW_LIST"),
    )

    private fun supported(feature: String): Boolean = try {
        WebViewFeature.isFeatureSupported(feature)
    } catch (t: Throwable) {
        false
    }

    /**
     * A Widevine property such as "L1" (hardware) or "L3" (software).
     *
     * L1 means full HD is possible on certified services; L3 usually means the
     * service will cap us at 720p or lower. Worth showing the user early.
     */
    fun widevineProperty(property: String): String? {
        var drm: MediaDrm? = null
        return try {
            drm = MediaDrm(WIDEVINE_UUID)
            drm.getPropertyString(property)
        } catch (t: Throwable) {
            null
        } finally {
            try {
                drm?.close()
            } catch (ignored: Throwable) {
                // Nothing useful to do if closing fails.
            }
        }
    }

    /** Hardware video decoders, best first. */
    fun videoCodecs(): List<VideoCodec> {
        val result = mutableListOf<VideoCodec>()
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in codecs) {
            if (info.isEncoder) continue
            for (mime in info.supportedTypes) {
                if (!mime.startsWith("video/")) continue
                val capabilities = try {
                    info.getCapabilitiesForType(mime)
                } catch (t: Throwable) {
                    null
                } ?: continue

                val video = capabilities.videoCapabilities
                val widths = video.supportedWidths
                val heights = video.supportedHeights
                val frameRates = video.supportedFrameRates

                result += VideoCodec(
                    mimeType = mime,
                    maxWidth = maxOf(widths.lower, widths.upper),
                    maxHeight = maxOf(heights.lower, heights.upper),
                    maxFrameRate = normalizeFrameRate(maxOf(frameRates.lower, frameRates.upper)),
                    maxBitrate = if (video.bitrateRange.upper > 0) video.bitrateRange.upper else 0,
                    hardwareOnly = info.isHardwareAccelerated && !info.isSoftwareOnly,
                    implementation = info.name,
                )
            }
        }
        return result
            .distinctBy { it.mimeType to it.hardwareOnly }
            .sortedWith(
                compareByDescending<VideoCodec> { it.hardwareOnly }
                    .thenByDescending { it.maxWidth.toLong() * it.maxHeight },
            )
    }

    /** Audio decoders we can rely on, as MIME types. */
    fun audioCodecs(): List<String> {
        val result = mutableSetOf<String>()
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        for (info in codecs) {
            if (info.isEncoder) continue
            for (mime in info.supportedTypes) {
                if (mime.startsWith("audio/")) result += mime
            }
        }
        return result.sorted()
    }

    /**
     * Frame rates come back either as plain fps (30) or scaled by 1000 (30000),
     * depending on the OEM. Normalise so the report is comparable.
     */
    private fun normalizeFrameRate(raw: Int): Int = when {
        raw <= 0 -> 0
        raw > 1000 -> raw / 1000
        else -> raw
    }

    private fun glEsVersion(activityManager: ActivityManager): String? {
        val version = activityManager.deviceConfigurationInfo.reqGlEsVersion
        if (version <= 0) return null
        return "${version shr 16}.${version shr 8 and 0xFF}"
    }

    /**
     * The Widevine key system UUID: edef8ba9-79d6-4ace-a3c8-27dcd51d21ed.
     *
     * Spelled out rather than referenced from MediaDrm, which does not expose
     * a constant for it.
     */
    private val WIDEVINE_UUID: java.util.UUID =
        java.util.UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
}
