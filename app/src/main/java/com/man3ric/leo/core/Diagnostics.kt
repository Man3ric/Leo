package com.man3ric.leo.core

/**
 * Turns a [CapabilityReport] into the text we show on screen and share.
 *
 * Two audiences:
 *
 * - the **summary**, in plain English, at the top — this is what a person can
 *   read off a TV screen in a photograph and understand;
 * - the **details**, for the people who will act on it (us).
 */
object Diagnostics {

    private const val MB = 1024L * 1024L

    /**
     * The oldest WebView major that can run a modern web app.
     *
     * 96 is the floor the Svelte documentation asks for (and SvelteKit's
     * default build aims higher still, at 111). Below it, a current site
     * commonly dies on its first render -- a builtin such as
     * `String#replaceAll` (Chrome 85) does not exist yet -- and all the user
     * sees is a blank page. Leo's own shim covers many of those builtins,
     * but an engine this old is a warning worth printing, because the fix
     * (update Android System WebView / Chrome on the TV) is the user's to
     * make and no browser setting substitutes for it.
     */
    const val MIN_MODERN_WEBVIEW_MAJOR = 96

    /** The profile the device would get, ignoring any user override. */
    fun profileFor(report: CapabilityReport): DeviceProfile = ProfileSelector.select(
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
    )

    /** Plain English, five lines, readable from across a room. */
    fun summary(report: CapabilityReport): String = buildString {
        val provider = report.webViewPackage
        if (provider == null) {
            appendLine("Web browser : MISSING - this device has no WebView provider")
            appendLine("               Leo can play direct media links only")
        } else {
            appendLine("Web browser : OK ($provider ${report.webViewVersion ?: ""})".trim())
            val major = report.webViewVersion?.substringBefore('.')?.toIntOrNull()
            if (major != null && major < MIN_MODERN_WEBVIEW_MAJOR) {
                appendLine(
                    "               TOO OLD for many modern sites (version $major, needs $MIN_MODERN_WEBVIEW_MAJOR+)",
                )
                appendLine(
                    "               update Android System WebView or Chrome, then reopen Leo",
                )
            }
        }

        appendLine(
            if (report.canDecode1080p()) {
                "Video        : 1080p hardware decode OK"
            } else {
                "Video        : no 1080p hardware decode found"
            }
        )
        appendLine(
            "Memory       : ${report.totalRamBytes / MB} MB total, ${report.availableRamBytes / MB} MB free",
        )
        appendLine("Profile      : ${profileFor(report).label}")
        appendLine(
            "DRM          : ${report.widevineSecurityLevel ?: "none"} " +
                "(${widevineMeaning(report.widevineSecurityLevel)})",
        )
    }

    private fun widevineMeaning(level: String?): String = when (level) {
        "L1" -> "full HD possible"
        "L3" -> "services may cap at 720p"
        else -> "DRM sites will not play"
    }

    /** The full report: the plain-English summary, then the detail. */
    fun format(report: CapabilityReport): String = buildString {
        line("SUMMARY")
        append(summary(report))
        append('\n')
        append(details(report))
    }

    /** The technical half of the report, without the summary. */
    fun details(report: CapabilityReport): String = buildString {
        line("DEVICE")
        kv("model", "${report.manufacturer} ${report.deviceModel}")
        kv("android", "${report.androidRelease} (API ${report.sdkInt})")
        kv("panel", "${report.panelWidthPx}x${report.panelHeightPx} @ ${fmt(report.refreshRateHz)} Hz")
        kv("density", "${report.densityDpi} dpi")
        kv("gles", report.glEsVersion ?: "unknown")

        line("MEMORY")
        kv("total", "${report.totalRamBytes / MB} MB")
        kv("available", "${report.availableRamBytes / MB} MB")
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
                        "${String.format("%.1f", codec.maxBitrate / 1_000_000.0)}Mbps [$kind]",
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
        kv("selected", profileFor(report).label)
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
