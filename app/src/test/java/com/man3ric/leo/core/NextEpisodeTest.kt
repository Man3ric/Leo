package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NextEpisodeTest {

    @Test
    fun `cinejoy se and ep query params increment`() {
        val url = "https://cinejoy.art/play/8378894317280187160" +
            "?dp=emily-in-paris-mJBrEblqXY9&t=Emily+in+Paris+S1-S6&se=1&ep=1"
        val candidates = NextEpisode.candidatesFor(url)
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("se=1&ep=2"))
        assertTrue(candidates[0].contains("dp=emily-in-paris-mJBrEblqXY9"))
        assertTrue(candidates[1].contains("se=2&ep=1"))
    }

    @Test
    fun `watch-tmdb urls keep type tv`() {
        val candidates = NextEpisode.candidatesFor(
            "https://cinejoy.art/watch-tmdb/82596?type=tv&se=1&ep=10",
        )
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("type=tv"))
        assertTrue(candidates[0].contains("ep=11"))
        assertTrue(candidates[1].contains("se=2&ep=1"))
    }

    @Test
    fun `season and episode keys with zero padding`() {
        val candidates = NextEpisode.candidatesFor("https://x/watch?season=02&episode=09")
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("episode=10"))
        assertTrue(candidates[1].contains("season=03"))
        assertTrue(candidates[1].contains("episode=01"))
    }

    @Test
    fun `s and e keys`() {
        val candidates = NextEpisode.candidatesFor("https://x/watch?s=3&e=7")
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("e=8"))
        assertTrue(candidates[1].contains("s=4&e=1"))
    }

    @Test
    fun `episode-only query has no season candidate`() {
        val candidates = NextEpisode.candidatesFor("https://x/play?ep=5")
        assertEquals(1, candidates.size)
        assertTrue(candidates[0].contains("ep=6"))
    }

    @Test
    fun `sxxexx path`() {
        val candidates = NextEpisode.candidatesFor("https://x/watch/s01e02")
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].endsWith("s01e03"))
        assertTrue(candidates[1].endsWith("s02e01"))
    }

    @Test
    fun `season episode path segments`() {
        val candidates = NextEpisode.candidatesFor("https://x/show/season/2/episode/5")
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].endsWith("episode/6"))
        assertTrue(candidates[1].endsWith("season/3/episode/1"))
    }

    @Test
    fun `movies and title pages never autoplay`() {
        assertTrue(NextEpisode.candidatesFor("https://cinejoy.art/play/123?dp=inception-x").isEmpty())
        assertTrue(
            NextEpisode.candidatesFor(
                "https://cinejoy.art/title/123-inception-2010?dp=inception-x",
            ).isEmpty(),
        )
        assertTrue(NextEpisode.candidatesFor("").isEmpty())
        assertTrue(NextEpisode.candidatesFor("https://x/watch?ep=final").isEmpty())
    }

    @Test
    fun `fragment and other params survive`() {
        val candidates = NextEpisode.candidatesFor("https://x/w?se=1&ep=1&dp=abc#player")
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("dp=abc#player"))
    }
}
