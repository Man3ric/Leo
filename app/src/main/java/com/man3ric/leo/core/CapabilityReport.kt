package com.man3ric.leo.core

/**
 * A hardware decoder Leo found on the device.
 *
 * [hardwareOnly] matters more than the resolution: a 1080p *software* decoder is
 * a slideshow on a weak SoC, and we would rather fail than melt the CPU.
 */
data class VideoCodec(
    val mimeType: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxFrameRate: Int,
    val maxBitrate: Int,
    val hardwareOnly: Boolean,
    val implementation: String,
)

/**
 * Everything Leo learned about the device it is running on.
 *
 * Kept free of Android types so the formatter and the profile selector stay
 * unit-testable on a plain JVM.
 */
data class CapabilityReport(
    val deviceModel: String,
    val manufacturer: String,
    val androidRelease: String,
    val sdkInt: Int,
    val webViewPackage: String?,
    val webViewVersion: String?,
    val webViewFeatures: Map<String, Boolean>,
    val widevineSecurityLevel: String?,
    val widevineHdcpLevel: String?,
    val videoCodecs: List<VideoCodec>,
    val audioCodecs: List<String>,
    val mediaTypeSupport: Map<String, String>,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val memoryClassMb: Int,
    val lowRam: Boolean,
    val panelWidthPx: Int,
    val panelHeightPx: Int,
    val densityDpi: Int,
    val refreshRateHz: Float,
    val glEsVersion: String?,
) {
    /** The largest frame this device can actually decode in hardware. */
    fun bestHardwareVideo(): VideoCodec? =
        videoCodecs.filter { it.hardwareOnly }.maxByOrNull { it.maxWidth.toLong() * it.maxHeight }

    /** True when the device can decode 1080p in hardware. */
    fun canDecode1080p(): Boolean {
        val best = bestHardwareVideo() ?: return false
        return best.maxWidth >= 1920 && best.maxHeight >= 1080
    }
}
