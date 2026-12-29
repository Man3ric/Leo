package com.man3ric.leo.core

/**
 * Tiny language matching between URLs and media track metadata.
 *
 * When a stream offers several audio languages the site's player picks
 * one (and fetches that rendition's playlist over the network, where
 * Leo's sniffer can see the URL); Leo's player must pick the same one,
 * or the film changes language when Leo takes over. The rendition URL
 * usually betrays the language (`.../hindi/index.m3u8`,
 * `.../audio/en.m3u8`), so the hint is: the language token in the most
 * recently fetched playlist URL that has one. Track formats are then
 * matched by their language tag or human label.
 *
 * Pure string logic (unit-testable), no Android dependencies.
 */
object LanguageHint {

    /** Spoken names (lowercase, as URLs/labels spell them) to ISO codes. */
    private val NAME_TO_CODE: Map<String, String> = mapOf(
        "english" to "en", "hindi" to "hi", "tamil" to "ta", "telugu" to "te",
        "bengali" to "bn", "malayalam" to "ml", "kannada" to "kn",
        "punjabi" to "pa", "marathi" to "mr", "gujarati" to "gu",
        "urdu" to "ur", "arabic" to "ar", "spanish" to "es", "espanol" to "es",
        "french" to "fr", "german" to "de", "japanese" to "ja", "korean" to "ko",
        "chinese" to "zh", "russian" to "ru", "italian" to "it",
        "portuguese" to "pt", "turkish" to "tr", "indonesian" to "id",
        "vietnamese" to "vi", "thai" to "th", "persian" to "fa", "farsi" to "fa",
        "hebrew" to "he", "polish" to "pl", "dutch" to "nl",
    )

    private val CODES: Set<String> = setOf(
        "en", "hi", "ta", "te", "bn", "ml", "kn", "pa", "mr", "gu", "ur",
        "ar", "es", "fr", "de", "ja", "ko", "zh", "ru", "it", "pt", "tr",
        "id", "vi", "th", "fa", "he", "pl", "nl",
    )

    /** The spoken name for a code ("Hindi"), or null when unknown. */
    fun nameFor(code: String): String? {
        val name = NAME_TO_CODE.entries.firstOrNull { it.value == code }?.key ?: return null
        return name.replaceFirstChar { it.uppercase() }
    }

    /**
     * The language a URL path betrays, as an ISO code, or null. Full
     * names anywhere in the path win over two-letter codes (codes are
     * easier to hit by accident: "ta" the syllable vs Tamil). The host
     * is ignored — hosts are infrastructure, not content choices.
     */
    fun tokenOf(url: String): String? {
        val noQuery = url.substringBefore('?').substringBefore('#')
        val afterScheme = noQuery.substringAfter("://", noQuery)
        val path = afterScheme.substringAfter('/', "")
        return tokenIn(path)
    }

    /**
     * The audio language baked into a PAGE address, as an ISO code, or
     * "" when the page names none. Cinejoy encodes the language variant
     * in its `dp` slug (`?dp=inception-hindi-scvPmbJTca1` is the Hindi
     * entry; the plain slug is the original), which matches the SITE's
     * chosen audio more reliably than any rendition URL. Only dedicated
     * language-ish params are read, so ordinary title slugs that merely
     * contain a language name elsewhere in a URL are not misread.
     */
    fun pageAudioHint(url: String): String {
        val query = url.substringAfter('?', "").substringBefore('#')
        for (pair in query.split('&')) {
            val key = pair.substringBefore('=').lowercase()
            if (key != "dp" && key != "lang" && key != "language" && key != "audio") continue
            val value = pair.substringAfter('=', "")
            tokenIn(value)?.let { return it }
        }
        return ""
    }

    /** Language token in free text: full names win over 2-letter codes. */
    private fun tokenIn(text: String): String? {
        val parts = text.lowercase()
            .split(Regex("[^a-z]+"))
            .filter { it.length >= 2 }
        for (part in parts) {
            NAME_TO_CODE[part]?.let { return it }
        }
        for (part in parts) {
            if (part in CODES) return part
        }
        return null
    }

    /**
     * The site's chosen audio language: the token of the MOST RECENTLY
     * fetched playlist that has one (the rendition the site settled
     * on), ignoring [masterUrl] itself. Empty when nothing betrays one.
     */
    fun audioHintFrom(urls: List<String>, masterUrl: String): String =
        hintFrom(urls, masterUrl, requireSubtitle = false) ?: ""

    /** The subtitle language hinted by fetched playlists, if any. */
    fun subtitleHintFrom(urls: List<String>): String? =
        hintFrom(urls, masterUrl = null, requireSubtitle = true)

    private fun hintFrom(
        urls: List<String>,
        masterUrl: String?,
        requireSubtitle: Boolean,
    ): String? {
        for (url in urls.asReversed()) {
            if (url == masterUrl) continue
            if (requireSubtitle && !url.lowercase().contains("sub")) continue
            tokenOf(url)?.let { return it }
        }
        return null
    }

    /** True when a track's language tag or label matches [hintCode]. */
    fun matches(language: String?, label: String?, hintCode: String): Boolean {
        if (hintCode.isBlank()) return false
        val lang = language?.lowercase()?.substringBefore('-')
        if (lang == hintCode) return true
        val named = label?.lowercase() ?: return false
        if (named == hintCode) return true
        val name = NAME_TO_CODE.entries.firstOrNull { it.value == hintCode }?.key
        return name != null && named.contains(name)
    }
}
