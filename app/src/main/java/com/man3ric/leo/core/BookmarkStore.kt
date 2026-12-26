package com.man3ric.leo.core

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The user's bookmarks.
 *
 * Same shape as [SiteStore], and for the same reasons: one line per entry
 * (`title|url`) in shared preferences, no database, and the storage is
 * injected so the logic can be tested on a plain JVM. `org.json` is an
 * Android framework class and throws in local unit tests, which cost us a
 * build once already.
 *
 * A bookmark is a URL and the title it had when it was saved. The title is
 * only a label: if it goes stale the link still works.
 */
class BookmarkStore(
    private val read: () -> String,
    private val write: (String) -> Unit,
) {

    constructor(prefs: PrefStore) : this(
        { prefs.rawBookmarks() },
        { prefs.storeBookmarks(it) },
    )

    /** The saved bookmarks, oldest first. */
    fun bookmarks(): List<SiteEntry> {
        val raw = read()
        if (raw.isBlank()) return emptyList()

        val parsed = raw.split('\n').mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val separator = trimmed.indexOf('|')
            if (separator <= 0) return@mapNotNull null
            val title = decode(trimmed.substring(0, separator)).trim()
            val url = trimmed.substring(separator + 1).trim()
            if (url.isEmpty()) {
                null
            } else {
                SiteEntry(title.ifEmpty { url }, url)
            }
        }
        return parsed
    }

    fun setBookmarks(entries: List<SiteEntry>) {
        write(
            entries.joinToString("\n") { entry ->
                "${encode(entry.name)}|${entry.url.trim()}"
            },
        )
    }

    /** Adds the bookmark, or removes it when it is already there. */
    fun toggle(url: String, title: String): Boolean {
        val clean = url.trim()
        if (clean.isEmpty()) return false
        val current = bookmarks().toMutableList()
        val existing = current.indexOfFirst { it.url == clean }
        if (existing >= 0) {
            current.removeAt(existing)
            write(current.toStorage())
            return false
        }
        current.add(0, SiteEntry(title.trim().ifEmpty { clean }, clean))
        write(current.toStorage())
        return true
    }

    fun removeAt(index: Int) {
        val current = bookmarks().toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            write(current.toStorage())
        }
    }

    fun isBookmarked(url: String): Boolean {
        val clean = url.trim()
        if (clean.isEmpty()) return false
        return bookmarks().any { it.url == clean }
    }

    fun clear() {
        write("")
    }

    private fun List<SiteEntry>.toStorage(): String =
        joinToString("\n") { entry -> "${encode(entry.name)}|${entry.url.trim()}" }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (t: Throwable) {
        value
    }
}
