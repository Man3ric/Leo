package com.man3ric.leo.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's list of sites.
 *
 * Stored as a small JSON array in shared preferences — no database, no
 * dependency, a few hundred bytes for a hundred sites.
 *
 * Storage is injected rather than reached for, so the logic stays testable
 * on a plain JVM.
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
        if (raw.isNullOrBlank()) return defaultSites()
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<SiteEntry>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val name = item.optString("name").trim()
                val url = item.optString("url").trim()
                if (name.isNotEmpty() && url.isNotEmpty()) result += SiteEntry(name, url)
            }
            if (result.isEmpty()) defaultSites() else result
        } catch (t: Throwable) {
            defaultSites()
        }
    }

    fun setSites(entries: List<SiteEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("name", entry.name)
                    .put("url", entry.url),
            )
        }
        write(array.toString())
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
