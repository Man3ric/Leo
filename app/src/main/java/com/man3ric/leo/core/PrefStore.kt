package com.man3ric.leo.core

import android.content.Context

/**
 * All of Leo's persisted state.
 *
 * Deliberately tiny and local: no sync, no backup, no accounts. The user's
 * history never leaves the device.
 */
class PrefStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("leo", Context.MODE_PRIVATE)

    /** The profile the user picked, or null when the device decides. */
    var profileOverride: DeviceProfile?
        get() = DeviceProfile.fromId(prefs.getString(KEY_PROFILE, null))
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_PROFILE) else putString(KEY_PROFILE, value.id)
            }.apply()
        }

    /** Block ads and trackers. On by default: it is a measurable RAM saving. */
    var blockAds: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_ADS, true)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_ADS, value).apply()

    /** Play direct media links with the native player instead of the page. */
    var preferNativePlayer: Boolean
        get() = prefs.getBoolean(KEY_NATIVE_PLAYER, true)
        set(value) = prefs.edit().putBoolean(KEY_NATIVE_PLAYER, value).apply()

    /** Keep cookies and local storage between sessions. */
    var persistSiteData: Boolean
        get() = prefs.getBoolean(KEY_PERSIST_SITE_DATA, true)
        set(value) = prefs.edit().putBoolean(KEY_PERSIST_SITE_DATA, value).apply()

    /** Recently visited pages, newest first. */
    fun history(): List<String> {
        val raw = prefs.getString(KEY_HISTORY, "").orEmpty()
        if (raw.isEmpty()) return emptyList()
        return raw.split('\n').filter { it.isNotBlank() }
    }
    fun recordVisit(url: String) {
        if (url.isBlank()) return
        val updated = (listOf(url) + history().filterNot { it == url }).take(MAX_HISTORY)
        prefs.edit().putString(KEY_HISTORY, updated.joinToString("\n")).apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    /** The user's site list, as stored. Empty means "use the defaults". */
    fun rawSites(): String = prefs.getString(KEY_SITES, "").orEmpty()

    fun storeSites(json: String) {
        prefs.edit().putString(KEY_SITES, json).apply()
    }

    /** The user's bookmarks, as stored. */
    fun rawBookmarks(): String = prefs.getString(KEY_BOOKMARKS, "").orEmpty()

    fun storeBookmarks(text: String) {
        prefs.edit().putString(KEY_BOOKMARKS, text).apply()
    }

    /**
     * The last failure Leo hit, if any.
     *
     * A browser on an unknown TV needs a memory: the Diagnostics screen shows
     * this so a crash can be reported instead of guessed at.
     */
    fun recordFailure(text: String) {
        prefs.edit().putString(KEY_LAST_FAILURE, text.take(8000)).apply()
    }

    fun lastFailure(): String? = prefs.getString(KEY_LAST_FAILURE, null)?.takeIf { it.isNotBlank() }

    fun clearFailure() {
        prefs.edit().remove(KEY_LAST_FAILURE).apply()
    }

    private companion object {
        const val KEY_PROFILE = "profile"
        const val KEY_BLOCK_ADS = "block_ads"
        const val KEY_NATIVE_PLAYER = "native_player"
        const val KEY_PERSIST_SITE_DATA = "persist_site_data"
        const val KEY_HISTORY = "history"
        const val KEY_SITES = "sites"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_LAST_FAILURE = "last_failure"
        const val MAX_HISTORY = 50
    }
}
