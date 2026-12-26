package com.man3ric.leo.core

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The user's list of sites.
 *
 * Stored as one line per site (`name|url`) in shared preferences — no
 * database, no JSON library, a few hundred bytes for a hundred sites.
 *
 * JSON was the obvious choice and the wrong one: `org.json` is part of the
 * Android framework, so it throws in local JVM tests. A line format keeps
 * this class testable on a plain JVM, which is where its logic lives.
 *
 * Storage is injected rather than reached for, for the same reason.
 */
class SiteStore(
    private val read: () -> String,
    private val write: (String) -> Unit,
) {

    constructor(prefs: PrefStore) : this(
        { prefs.rawSites() },
        { prefs.storeSites(it) },
    )

    fun sites(): List<SiteEntry> {
        val raw = read()
        if (raw.isBlank()) return defaultSites()

        val parsed = raw.split('\n').mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val separator = trimmed.indexOf('|')
            if (separator <= 0) return@mapNotNull null
            val name = decode(trimmed.substring(0, separator))
            val url = trimmed.substring(separator + 1).trim()
            if (name.isEmpty() || url.isEmpty()) null else SiteEntry(name, url)
        }

        return parsed.ifEmpty { defaultSites() }
    }

    fun setSites(entries: List<SiteEntry>) {
        write(
            entries.joinToString("\n") { entry ->
                "${encode(entry.name)}|${entry.url.trim()}"
            },
        )
    }

    fun add(name: String, url: String) {
        val current = sites().toMutableList()
        current += SiteEntry(name.trim(), url.trim())
        setSites(current)
    }

    fun removeAt(index: Int) {
        val current = sites().toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            setSites(current)
        }
    }

    fun move(from: Int, to: Int) {
        val current = sites().toMutableList()
        if (from !in current.indices || to !in current.indices) return
        val item = current.removeAt(from)
        current.add(to, item)
        setSites(current)
    }

    fun reset() {
        write("")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }

    companion object {
        /**
         * The first-run list. Deliberately small: it is a starting point, not
         * an opinion about what the user watches.
         */
        fun defaultSites(): List<SiteEntry> = listOf(
            SiteEntry("YouTube", "https://www.youtube.com/tv"),
            SiteEntry("Twitch", "https://www.twitch.tv"),
            SiteEntry("Pluto TV", "https://pluto.tv"),
            SiteEntry("Dailymotion", "https://www.dailymotion.com"),
            SiteEntry("Vimeo", "https://vimeo.com"),
            SiteEntry("Reddit", "https://www.reddit.com"),
            SiteEntry("Wikipedia", "https://www.wikipedia.org"),
            SiteEntry("Search", "https://duckduckgo.com"),
        )
    }
}
