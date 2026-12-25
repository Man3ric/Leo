package com.man3ric.leo.core

/**
 * Turns a [CapabilityReport] into the text we show on screen and share.
 *
 * Pure so it can be unit-tested without an Android device, and because the
 * exact wording is something we will iterate on while talking to users.
 */
object Diagnostics {

    fun format(report: CapabilityReport): String = buildString {
        line("DEVICE")
        kv("model", "${report.manufacturer} ${report.deviceModel}")
        kv("android", "${report.androidRelease} (API ${report.sdkInt})")
        kv("panel", "${report.panelWidthPx}x${report.panelHeightPx} @ ${fmt(report.refreshRateHz)} Hz")
        kv("density", "${report.densityDpi} dpi")
        kv("gles", report.glEsVersion ?: "unknown")

        line("MEMORY")
        kv("total", "${report.totalRamBytes / (1024 * 1024)} MB")
        kv("available", "${report.availableRamBytes / (1024 * 1024)} MB")
        kv("heap class", "${report.memoryClassMb} MB")
        kv("low-ram flag", report.lowRam.toString())

        line("WEBVIEW")
        kv("provider", report.webViewPackage ?: "NONE INSTALLED")
        kv("version", report.webViewVersion ?: "-")
        if (report.webViewFeatures.isNotEmpty()) {
            val supported = report.webViewFeatures.filterValues { it }.keys.joinToString(", ")
            kv("features", supported.ifEmpty { "none" })
        }

        line("WIDEVINE")
        kv("security level", report.widevineSecurityLevel ?: "not available")
        kv("hdcp level", report.widevineHdcpLevel ?: "-")

        line("VIDEO DECODERS (hardware preferred)")
        if (report.videoCodecs.isEmpty()) {
            kv("none", "no video decoders reported")
        } else {
            report.videoCodecs.forEach { codec ->
                val kind = if (codec.hardwareOnly) "hw" else "sw"
                kv(
                    codec.mimeType,
                    "${codec.maxWidth}x${codec.maxHeight}@${codec.maxFrameRate}fps " +
                        "${(codec.maxBitrate / 1_000_000.0).let { String.format("%.1f", it) }}Mbps [$kind]",
                )
            }
        }
        kv("1080p hardware", report.canDecode1080p().toString())

        line("AUDIO DECODERS")
        kv("supported", report.audioCodecs.joinToString(", ").ifEmpty { "none" })

        if (report.mediaTypeSupport.isNotEmpty()) {
            line("WEB MEDIA SUPPORT")
            report.mediaTypeSupport.forEach { (type, support) -> kv(type, support) }
        }

        line("BLOCKLIST")
        kv("hosts", Blocklist.size.toString())

        line("PROFILE")
        kv("selected", ProfileSelector.select(
            ProfileInputs(
                totalRamBytes = report.totalRamBytes,
                memoryClassMb = report.memoryClassMb,
                lowRam = report.lowRam,
                maxVideoWidth = report.bestHardwareVideo()?.maxWidth ?: 0,
                maxVideoHeight = report.bestHardwareVideo()?.maxHeight ?: 0,
                maxVideoFrameRate = report.bestHardwareVideo()?.maxFrameRate ?: 0,
                hasHardwareAvc = report.videoCodecs.any {
                    it.mimeType == "video/avc" && it.hardwareOnly
                },
            ),
        ).label)
    }

    private fun StringBuilder.line(title: String) {
        append('\n')
        append(title)
        append('\n')
        repeat(title.length, { append('-') })
        append('\n')
    }

    private fun StringBuilder.kv(key: String, value: String) {
        append("  ")
        append(key.padEnd(22))
        append(value)
        append('\n')
    }

    private fun fmt(value: Float): String = String.format("%.1f", value)
}
