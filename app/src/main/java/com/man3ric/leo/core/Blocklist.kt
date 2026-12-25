package com.man3ric.leo.core

/**
 * A small, local ad and tracker blocklist.
 *
 * Why it is here and not a network filter: on a 2 GB TV, ad scripts are one of
 * the biggest single causes of jank and memory pressure, and a list shipped
 * inside the APK costs a few kilobytes and zero network traffic.
 *
 * Only well-known ad and tracking hosts are listed. Nothing that could be
 * mistaken for a content or CDN host appears here — breaking a stream to save
 * 30 MB is a bad trade.
 */
object Blocklist {

    private val HOSTS: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagservices.com",
        "adservice.google.com",
        "amazon-adsystem.com",
        "adnxs.com",
        "adsrvr.org",
        "adform.net",
        "adroll.com",
        "adsafeprotected.com",
        "admatica.com",
        "amazon-adsystem.com",
        "bidswitch.net",
        "casalemedia.com",
        "comscore.com",
        "connect.facebook.net",
        "criteo.com",
        "criteo.net",
        "doubleclick.de",
        "hotjar.com",
        "mathtag.com",
        "mgid.com",
        "mixpanel.com",
        "newrelic.com",
        "openx.net",
        "outbrain.com",
        "outbrainimg.com",
        "quantserve.com",
        "revcontent.com",
        "scorecardresearch.com",
        "segment.io",
        "smartadserver.com",
        "ssp.yahoo.com",
        "taboola.com",
        "taboolasyndication.com",
        "teads.tv",
        "yieldmo.com",
        "zedo.com",
        "33across.com",
    )

    /** True when the URL points at a host we refuse to load. */
    fun isBlocked(url: String): Boolean {
        val host = UrlNormalizer.hostOf(url) ?: return false
        return matches(host)
    }

    /** True when [host] is blocked, including sub-domains of a blocked host. */
    fun matches(host: String): Boolean {
        val h = host.lowercase()
        if (h.isEmpty()) return false
        return HOSTS.any { h == it || h.endsWith(".$it") }
    }

    /** Number of hosts in the list, for the diagnostics report. */
    val size: Int get() = HOSTS.size
}
