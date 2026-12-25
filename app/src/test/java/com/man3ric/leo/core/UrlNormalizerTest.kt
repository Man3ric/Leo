package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlNormalizerTest {

    @Test
    fun `a bare host becomes https`() {
        assertEquals("https://example.com", UrlNormalizer.normalize("example.com"))
    }

    @Test
    fun `a bare host with a path becomes https`() {
        assertEquals("https://example.com/watch?v=1", UrlNormalizer.normalize("example.com/watch?v=1"))
    }

    @Test
    fun `an explicit scheme is left alone`() {
        assertEquals("http://example.com/x", UrlNormalizer.normalize("http://example.com/x"))
        assertEquals("https://example.com/x", UrlNormalizer.normalize("https://example.com/x"))
    }

    @Test
    fun `whitespace is trimmed`() {
        assertEquals("https://example.com", UrlNormalizer.normalize("   example.com   "))
    }

    @Test
    fun `a search phrase becomes a search url`() {
        val result = UrlNormalizer.normalize("cat videos")
        assertEquals(true, result?.startsWith("https://duckduckgo.com/?q="))
        assertEquals(true, result?.contains("cat+videos"))
    }

    @Test
    fun `dangerous schemes are refused`() {
        assertNull(UrlNormalizer.normalize("javascript:alert(1)"))
        assertNull(UrlNormalizer.normalize("file:///etc/passwd"))
        assertNull(UrlNormalizer.normalize("data:text/html,<h1>hi</h1>"))
    }

    @Test
    fun `empty input is refused`() {
        assertNull(UrlNormalizer.normalize(""))
        assertNull(UrlNormalizer.normalize("   "))
    }

    @Test
    fun `hosts are extracted correctly`() {
        assertEquals("example.com", UrlNormalizer.hostOf("https://example.com/path?q=1"))
        assertEquals("example.com", UrlNormalizer.hostOf("http://user@example.com:8080/"))
        assertEquals("cdn.example.com", UrlNormalizer.hostOf("https://cdn.example.com"))
    }
}
