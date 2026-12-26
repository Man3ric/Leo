package com.man3ric.leo.web

import android.app.Activity
import android.webkit.WebView
import org.json.JSONObject

/**
 * Asks the WebView engine which media formats it can play.
 *
 * This matters more than it looks: HLS support in Chromium on Android has
 * varied by provider version and OEM, and when it is missing the page's own
 * player silently fails. Knowing the answer lets Leo route the URL to the
 * native Media3 player instead of showing a broken player.
 *
 * Uses a throwaway WebView, so it is only ever called from a diagnostics
 * screen — never at startup, and never while a page is playing.
 */
object MediaTypeProbe {

    private const val SCRIPT = """
        (function () {
          try {
            var v = document.createElement('video');
            var types = {
              'hls': 'application/vnd.apple.mpegurl',
              'mp4': 'video/mp4',
              'webm': 'video/webm',
              'ogg': 'video/ogg',
              'aac': 'audio/mp4; codecs="mp4a.40.2"',
              'opus': 'audio/ogg; codecs="opus"'
            };
            var out = {};
            for (var k in types) {
              try { out[k] = v.canPlayType(types[k]) || 'no'; }
              catch (e) { out[k] = 'error'; }
            }
            return out;
          } catch (e) {
            return { error: 'probe failed' };
          }
        })();
    """

    /**
     * @param callback receives a map of media type -> support level
     * ("probably", "maybe", "no"), on the main thread.
     */
    fun probe(activity: Activity, callback: (Map<String, String>) -> Unit) {
        // A device with no WebView provider at all is a real possibility on
        // an AOSP TV. Report that, do not crash the diagnostics screen.
        val web = try {
            WebView(activity)
        } catch (t: Throwable) {
            callback(mapOf("error" to "no WebView provider on this device"))
            return
        }
        web.settings.javaScriptEnabled = true
        web.evaluateJavascript(SCRIPT) { value ->
            val result = mutableMapOf<String, String>()
            try {
                val json = JSONObject(value ?: "{}")
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    result[key] = json.optString(key, "no")
                }
            } catch (t: Throwable) {
                result["error"] = "unreadable probe result"
            }
            try {
                web.destroy()
            } catch (t: Throwable) {
                // The throwaway WebView is best effort.
            }
            callback(result)
        }
    }
}
