package com.man3ric.leo.core

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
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
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }

        val metrics = DisplayMetrics()
        val resolvedDisplay = display ?: appContext.display
        resolvedDisplay?.getRealMetrics(metrics)

        return CapabilityReport(
            deviceModel = Build.MODEL ?: "unknown",
            manufacturer = Build.MANUFACTURER ?: "unknown",
            androidRelease = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            webViewPackage = webViewPackage(),
            webViewVersion = webViewVersion(),
            webViewFeatures = webViewFeatures(),
            widevineSecurityLevel = widevineProperty("securityLevel"),
            widevineHdcpLevel = widevineProperty("hdcpLevel"),
            videoCodecs = videoCodecs(),
            audioCodecs = audioCodecs(),
            mediaTypeSupport = emptyMap(),
            totalRamBytes = memoryInfo.totalMem,
            availableRamBytes = memoryInfo.availMem,
            memoryClassMb = activityManager.memoryClass,
            lowRam = memoryInfo.lowMemory,
            panelWidthPx = metrics.widthPixels,
            panelHeightPx = metrics.heightPixels,
            densityDpi = metrics.densityDpi,
            refreshRateHz = resolvedDisplay?.refreshRate ?: 60f,
            glEsVersion = glEsVersion(activityManager),
        )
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
        "OFFSCREEN_PRE_RASTER" to supported(WebViewFeature.OFFSCREEN_PRE_RASTER),
        "ALGORITHMIC_DARKENING" to supported(WebViewFeature.ALGORITHMIC_DARKENING),
        "REQUESTED_WITH_HEADER_ORIGIN_ALLOW_LIST" to
            supported(WebViewFeature.REQUESTED_WITH_HEADER_ORIGIN_ALLOW_LIST),
        "DOCUMENT_START_SCRIPT" to supported(WebViewFeature.DOCUMENT_START_SCRIPT),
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
            drm = MediaDrm(MediaDrm.UUID_WIDEVINE)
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
                    maxWidth = widths.maxOrNull() ?: 0,
                    maxHeight = heights.maxOrNull() ?: 0,
                    maxFrameRate = normalizeFrameRate(frameRates.maxOrNull() ?: 0),
                    maxBitrate = video.bitrateRange.upper,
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
}
