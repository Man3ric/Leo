package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkStoreTest {

    private var stored: String = ""
    private fun store() = BookmarkStore(read = { stored }, write = { stored = it })

    @Test
    fun `a fresh install has no bookmarks`() {
        assertTrue(store().bookmarks().isEmpty())
    }

    @Test
    fun `a saved page comes back`() {
        val store = store()
        store.toggle("https://example.com/watch?v=1", "A Video")
        val bookmarks = store().bookmarks()
        assertEquals(1, bookmarks.size)
        assertEquals("https://example.com/watch?v=1", bookmarks.first().url)
        assertEquals("A Video", bookmarks.first().name)
    }

    @Test
    fun `saving the same page twice removes it`() {
        val store = store()
        store.toggle("https://example.com", "Example")
        assertTrue(store().isBookmarked("https://example.com"))
        store.toggle("https://example.com", "Example")
        assertFalse(store().isBookmarked("https://example.com"))
        assertTrue(store().bookmarks().isEmpty())
    }

    @Test
    fun `the newest bookmark is first`() {
        val store = store()
        store.toggle("https://one.example", "One")
        store.toggle("https://two.example", "Two")
        assertEquals("https://two.example", store().bookmarks().first().url)
    }

    @Test
    fun `a title with odd characters survives the round trip`() {
        val store = store()
        store.toggle("https://example.com/a?b=1", "Bob's | Video & More")
        val entry = store().bookmarks().first()
        assertEquals("Bob's | Video & More", entry.name)
        assertEquals("https://example.com/a?b=1", entry.url)
    }

    @Test
    fun `a bookmark with no title falls back to its url`() {
        val store = store()
        store.toggle("https://example.com", "")
        assertEquals("https://example.com", store().bookmarks().first().name)
    }

    @Test
    fun `removing a bookmark takes it out of the list`() {
        val store = store()
        store.toggle("https://example.com", "Example")
        store.removeAt(0)
        assertTrue(store().bookmarks().isEmpty())
    }

    @Test
    fun `removing out of range does nothing`() {
        val store = store()
        store.toggle("https://example.com", "Example")
        store.removeAt(99)
        assertEquals(1, store().bookmarks().size)
    }

    @Test
    fun `clearing removes everything`() {
        val store = store()
        store.toggle("https://one.example", "One")
        store.toggle("https://two.example", "Two")
        store.clear()
        assertTrue(store().bookmarks().isEmpty())
    }

    @Test
    fun `corrupt storage is ignored rather than fatal`() {
        stored = "this is not a bookmark line"
        assertTrue(store().bookmarks().isEmpty())
    }

    @Test
    fun `an empty url is never bookmarked`() {
        val store = store()
        assertFalse(store().toggle("", "Nothing"))
        assertTrue(store().bookmarks().isEmpty())
    }
}
