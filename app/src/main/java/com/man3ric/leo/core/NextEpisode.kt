package com.man3ric.leo.core

/**
 * Guesses the NEXT episode's page address from the current episode URL.
 *
 * Cinejoy's player only reveals its "Next Episode" button at ~98%
 * playback — inside its own player, whose clock Leo stops when it takes
 * over, so the button never appears in the page Leo watches. But the
 * episode's own address betrays the neighbours: Cinejoy play pages carry
 * `se=<season>&ep=<episode>` query params (movies have neither), and
 * plenty of sites use season/episode keys or /s01e02-style paths.
 *
 * [candidatesFor] returns, in order: the same season's next episode,
 * then the next season's first episode. Movies (no episode token at all)
 * yield nothing, so they can never autoplay. Whether a candidate truly
 * exists is decided by the caller (it loads the candidate and watches
 * for playback; a dud season-finale boundary is detected and the chain
 * falls through to the next candidate or stops).
 *
 * Pure string logic (unit-testable), no Android dependencies. Original
 * zero-padding is preserved (`ep=09` → `ep=10`, next season `ep=01`).
 */
object NextEpisode {

    private val SEASON_KEYS = listOf("se", "season", "s")
    private val EPISODE_KEYS = listOf("ep", "episode", "e")

    private val PATH_SEASON_EPISODE = Regex(
        "/season[-_/]?(\\d+)[^/]*?/episode[-_/]?(\\d+)",
        RegexOption.IGNORE_CASE,
    )
    private val PATH_SXE = Regex("/s(\\d{1,2})e(\\d{1,3})(?!\\d)", RegexOption.IGNORE_CASE)
    private val PATH_EPISODE_ONLY = Regex("/episode[-_/]?(\\d+)", RegexOption.IGNORE_CASE)

    /** Ordered next-episode candidates for [url]; empty for films/unknowns. */
    fun candidatesFor(url: String): List<String> {
        if (url.isBlank()) return emptyList()
        val fragment = url.substringAfter('#', "")
        val base = url.substringBefore('#')
        val query = base.substringAfter('?', "")
        if (query.isNotBlank()) {
            queryCandidates(base.substringBefore('?'), query, fragment)?.let { return it }
        }
        return pathCandidates(url) ?: emptyList()
    }

    private fun queryCandidates(head: String, query: String, fragment: String): List<String>? {
        val pairs = query.split('&')
        fun find(keys: List<String>): Pair<Int, String>? {
            for ((index, pair) in pairs.withIndex()) {
                val key = pair.substringBefore('=').lowercase()
                if (key !in keys) continue
                val value = pair.substringAfter('=', "")
                if (value.isNotEmpty() && value.all { it.isDigit() }) return index to value
            }
            return null
        }
        val ep = find(EPISODE_KEYS) ?: return null
        val season = find(SEASON_KEYS)
        val epValue = ep.second.toIntOrNull() ?: return null
        if (epValue < 0 || epValue > 10_000) return emptyList()

        fun build(seasonToken: String?, epToken: String): String {
            val next = pairs.mapIndexed { index, pair ->
                var value = pair
                if (index == ep.first) {
                    value = pair.substringBefore('=') + "=" + epToken
                }
                if (season != null && seasonToken != null && index == season.first) {
                    value = pair.substringBefore('=') + "=" + seasonToken
                }
                value
            }
            val rebuilt = next.joinToString("&")
            return if (fragment.isNotEmpty()) "$head?$rebuilt#$fragment" else "$head?$rebuilt"
        }

        val out = mutableListOf(build(null, format(epValue + 1, ep.second)))
        if (season != null) {
            val seasonValue = season.second.toIntOrNull() ?: return out
            out += build(format(seasonValue + 1, season.second), format(1, ep.second))
        }
        return out
    }

    private fun pathCandidates(url: String): List<String>? {
        val schemeEnd = url.indexOf("://").let { if (it < 0) 0 else it + 3 }
        val pathStart = url.indexOf('/', schemeEnd)
        if (pathStart < 0) return null
        val prefix = url.substring(0, pathStart)
        val path = url.substring(pathStart)

        // Applies span replacements (path-relative ranges) to the path.
        fun rebuilt(vararg edits: Pair<IntRange, String>): String {
            val sb = StringBuilder(path)
            for ((range, token) in edits.sortedByDescending { it.first.first }) {
                sb.replace(range.first, range.last + 1, token)
            }
            return prefix + sb.toString()
        }

        fun seasonEpisodeCandidates(match: MatchResult): List<String>? {
            val seasonRange = match.groups[1]?.range ?: return null
            val epRange = match.groups[2]?.range ?: return null
            val seasonToken = match.groupValues[1]
            val epToken = match.groupValues[2]
            val seasonValue = seasonToken.toIntOrNull() ?: return null
            val epValue = epToken.toIntOrNull() ?: return null
            if (epValue < 0 || epValue > 10_000) return emptyList()
            return listOf(
                rebuilt(epRange to format(epValue + 1, epToken)),
                rebuilt(
                    seasonRange to format(seasonValue + 1, seasonToken),
                    epRange to format(1, epToken),
                ),
            )
        }

        PATH_SEASON_EPISODE.find(path)?.let { seasonEpisodeCandidates(it)?.let { c -> return c } }
        PATH_SXE.find(path)?.let { seasonEpisodeCandidates(it)?.let { c -> return c } }

        val episodeOnly = PATH_EPISODE_ONLY.find(path)
        if (episodeOnly != null) {
            val epRange = episodeOnly.groups[1]?.range ?: return null
            val epValue = episodeOnly.groupValues[1].toIntOrNull() ?: return null
            if (epValue < 0 || epValue > 10_000) return emptyList()
            return listOf(rebuilt(epRange to format(epValue + 1, episodeOnly.groupValues[1])))
        }
        return null
    }

    /** [value] formatted like [token] (zero-padding preserved). */
    private fun format(value: Int, token: String): String {
        val plain = value.toString()
        return if (token.length > 1 && token.startsWith("0")) {
            plain.padStart(token.length, '0')
        } else {
            plain
        }
    }
}
