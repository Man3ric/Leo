package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageHintTest {

    @Test
    fun `full language names in paths are codes`() {
        assertEquals("hi", LanguageHint.tokenOf("https://cdn/x/hindi/index.m3u8"))
        assertEquals("ta", LanguageHint.tokenOf("https://cdn/audio/tamil/main.m3u8"))
    }

    @Test
    fun `two letter codes are found`() {
        assertEquals("en", LanguageHint.tokenOf("https://cdn/en/audio.m3u8?tok=zzz"))
    }

    @Test
    fun `neutral urls have no token`() {
        assertNull(LanguageHint.tokenOf("https://cdn.example.com/hls2/720p/index.m3u8"))
        assertNull(LanguageHint.tokenOf("https://cdn.example.com/master.m3u8"))
        assertNull(LanguageHint.tokenOf("https://ta.cdn.example.com/x/index.m3u8"))
    }

    @Test
    fun `most recent rendition wins`() {
        val urls = listOf(
            "https://c/master.m3u8",
            "https://c/hindi/a.m3u8",
            "https://c/en/a.m3u8",
        )
        assertEquals("en", LanguageHint.audioHintFrom(urls, "https://c/master.m3u8"))
        assertEquals(
            "",
            LanguageHint.audioHintFrom(listOf("https://c/master.m3u8"), "https://c/master.m3u8"),
        )
    }

    @Test
    fun `subtitle hint needs a subtitle url`() {
        assertEquals("hi", LanguageHint.subtitleHintFrom(listOf("https://c/subs/hindi.m3u8")))
        assertNull(LanguageHint.subtitleHintFrom(listOf("https://c/hindi/a.m3u8")))
    }

    @Test
    fun `matches by tag or label`() {
        assertTrue(LanguageHint.matches("hi", null, "hi"))
        assertTrue(LanguageHint.matches("hi-IN", null, "hi"))
        assertTrue(LanguageHint.matches(null, "Hindi", "hi"))
        assertFalse(LanguageHint.matches("en", "English", "hi"))
        assertFalse(LanguageHint.matches("hi", "Hindi", ""))
    }

    @Test
    fun `page dp slug betrays the language variant`() {
        assertEquals(
            "hi",
            LanguageHint.pageAudioHint("https://cinejoy.art/play/1?dp=inception-hindi-scvPmbJTca1"),
        )
        assertEquals(
            "hi",
            LanguageHint.pageAudioHint("https://cinejoy.art/play/1?dp=spider-man-brand-new-day-hindi-full-movie-iHD2LTRdEz1"),
        )
        assertEquals(
            "ta",
            LanguageHint.pageAudioHint("https://x/watch?lang=tamil"),
        )
    }

    @Test
    fun `plain page slugs have no language`() {
        assertEquals(
            "",
            LanguageHint.pageAudioHint("https://cinejoy.art/play/1?dp=avengers-doomsday-SNBeotfivz1"),
        )
        assertEquals("", LanguageHint.pageAudioHint("https://x/watch?se=1&ep=2"))
        assertEquals("", LanguageHint.pageAudioHint("https://x/title/1-the-man-2020"))
    }

    @Test
    fun `names round trip`() {
        assertEquals("Hindi", LanguageHint.nameFor("hi"))
        assertNull(LanguageHint.nameFor("xx"))
    }
}
