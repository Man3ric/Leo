package com.man3ric.leo.web

/**
 * The user agent strings Leo sends.
 *
 * Pure functions so the choice can be unit-tested, and so the Chrome version
 * always matches the WebView provider actually installed on the device — a
 * mismatched Chrome version is the classic way to get served a broken player.
 */
object UserAgent {

    const val DEFAULT_CHROME_MAJOR = 122

    /**
     * The Android TV / mobile profile: lighter DOM, smaller images, mobile
     * players. This is the default, because it is the cheapest to render.
     */
    fun androidTv(chromeMajor: Int = DEFAULT_CHROME_MAJOR): String =
        "Mozilla/5.0 (Linux; Android 11; Leo TV Build/RTT2.210101.001; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
            "Chrome/$chromeMajor.0.0.0 Mobile Safari/537.36"

    /**
     * The desktop profile: heavier page, but some services only ship a desktop
     * player. Offered as an escape hatch, not as the default.
     */
    fun desktop(chromeMajor: Int = DEFAULT_CHROME_MAJOR): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chromeMajor.0.0.0 Safari/537.36"

    /**
     * The major version of the installed WebView provider, so our user agent
     * matches the engine that will actually run the page.
     */
    fun majorVersion(providerVersion: String?): Int {
        if (providerVersion.isNullOrBlank()) return DEFAULT_CHROME_MAJOR
        val major = providerVersion.substringBefore('.').trim()
        return major.toIntOrNull() ?: DEFAULT_CHROME_MAJOR
    }

    /** The user agent for a given provider version. */
    fun forProvider(providerVersion: String?, desktop: Boolean = false): String {
        val major = majorVersion(providerVersion)
        return if (desktop) desktop(major) else androidTv(major)
    }
}
