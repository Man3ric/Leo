package com.man3ric.leo.core

import java.net.URLEncoder

/**
 * Turns whatever the user typed on the remote into something loadable.
 *
 * Pure and JVM-testable on purpose: URL handling is where TV browsers usually
 * break, because a couch keyboard is not a keyboard.
 */
object UrlNormalizer {

    /** A bare host, optionally with a path: "example.com", "example.com/watch". */
    private val BARE_HOST = Regex("^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+(/.*)?$")

    private val SEARCH_ENGINE = "https://duckduckgo.com/?q="

    /**
     * @return a loadable URL, or null when the input is empty or unsafe.
     */
    fun normalize(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed

        // Never let a typed string become a script or a local file.
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:")
        ) {
            return null
        }

        if (BARE_HOST.matches(trimmed)) return "https://$trimmed"

        return SEARCH_ENGINE + URLEncoder.encode(trimmed, "UTF-8")
    }

    /** The host of a URL, or null when it has none. */
    fun hostOf(url: String): String? {
        var rest = url.trim()
        val schemeEnd = rest.indexOf("://")
        if (schemeEnd >= 0) rest = rest.substring(schemeEnd + 3)

        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (authorityEnd >= 0) rest = rest.substring(0, authorityEnd)

        val at = rest.lastIndexOf('@')
        if (at >= 0) rest = rest.substring(at + 1)

        val colon = rest.indexOf(':')
        if (colon >= 0) rest = rest.substring(0, colon)

        return rest.lowercase().takeIf { it.isNotEmpty() }
    }
}
