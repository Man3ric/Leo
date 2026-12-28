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

    /**
     * Stretch the Leo player's picture to fill the screen instead of
     * matching the video's own aspect ratio (the default, which shows
     * the same black bars the site's player shows).
     */
    var stretchVideo: Boolean
        get() = prefs.getBoolean(KEY_STRETCH_VIDEO, false)
        set(value) = prefs.edit().putBoolean(KEY_STRETCH_VIDEO, value).apply()

    /**
     * Stream hosts the user skipped ("Skip server" in the toolbar):
     * Leo refuses their playlists and segments so the site falls
     * through to its next server. Persisted — a bad server should
     * stay skipped between sessions. Cleared in Settings.
     */
    var blockedStreamHosts: Set<String>
        get() = prefs.getStringSet(KEY_BLOCKED_STREAM_HOSTS, emptySet())
            ?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_BLOCKED_STREAM_HOSTS, HashSet(value)).apply()
        }

    /** Blocks [host] as a stream server. True if it was newly added. */
    fun blockStreamHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return false
        val current = blockedStreamHosts
        if (clean in current) return false
        blockedStreamHosts = current + clean
        return true
    }

    /**
     * Remote drag for web lists (OK pick up/drop, arrows move a row).
     * Off by default: it only ever touches rows that look draggable,
     * but a site whose rows merely look the part should not have its
     * ENTER hijacked. Turn on for sites (like Cinejoy's server list)
     * whose settings are drag-to-rearrange.
     */
    var remoteDrag: Boolean
        get() = prefs.getBoolean(KEY_REMOTE_DRAG, false)
        set(value) = prefs.edit().putBoolean(KEY_REMOTE_DRAG, value).apply()

    /** Keep cookies and local storage between sessions. */
    var persistSiteData: Boolean
        get() = prefs.getBoolean(KEY_PERSIST_SITE_DATA, true)
        set(value) = prefs.edit().putBoolean(KEY_PERSIST_SITE_DATA, value).apply()

    /**
     * Ask sites for the desktop layout instead of the TV/mobile one.
     *
     * Off by default: the mobile layout is lighter and plays on weaker
     * hardware. But some services only ship a desktop player, and for those
     * this is the difference between a film and a blank page.
     */
    var desktopLayout: Boolean
        get() = prefs.getBoolean(KEY_DESKTOP_LAYOUT, false)
        set(value) = prefs.edit().putBoolean(KEY_DESKTOP_LAYOUT, value).apply()

    /**
     * Google's Safe Browsing warning screen.
     *
     * On by default — it is the one thing standing between the user and a
     * hostile page. But Safe Browsing judges a whole *domain*, and a free
     * streaming service with a poor reputation gets its whole site blocked,
     * which looks to the user exactly like a broken browser. This is the
     * escape hatch for that case.
     */
    var safeBrowsing: Boolean
        get() = prefs.getBoolean(KEY_SAFE_BROWSING, true)
        set(value) = prefs.edit().putBoolean(KEY_SAFE_BROWSING, value).apply()

    /**
     * D-pad spatial navigation inside pages (Leo's own focus ring moving
     * poster to poster). On by default — it is what makes a website usable
     * with a remote and no mouse cursor. Off for the rare site whose player
     * grabs the arrow keys for itself.
     */
    var dpadNavigation: Boolean
        get() = prefs.getBoolean(KEY_DPAD_NAVIGATION, true)
        set(value) = prefs.edit().putBoolean(KEY_DPAD_NAVIGATION, value).apply()

    /**
     * Flatten CSS animations and transitions.
     *
     * On by default on a TV: carousels and parallax effects are composited
     * by a small GPU that would rather be decoding video, and the saving is
     * felt on every scroll. A site whose loading spinner is pure CSS shows
     * a static spinner instead — visible, just not spinning.
     */
    var reduceMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCE_MOTION, true)
        set(value) = prefs.edit().putBoolean(KEY_REDUCE_MOTION, value).apply()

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
        const val KEY_STRETCH_VIDEO = "stretch_video"
        const val KEY_BLOCKED_STREAM_HOSTS = "blocked_stream_hosts"
        const val KEY_REMOTE_DRAG = "remote_drag"
        const val KEY_PERSIST_SITE_DATA = "persist_site_data"
        const val KEY_DESKTOP_LAYOUT = "desktop_layout"
        const val KEY_SAFE_BROWSING = "safe_browsing"
        const val KEY_DPAD_NAVIGATION = "dpad_navigation"
        const val KEY_REDUCE_MOTION = "reduce_motion"
        const val KEY_HISTORY = "history"
        const val KEY_SITES = "sites"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_LAST_FAILURE = "last_failure"
        const val MAX_HISTORY = 50
    }
}
