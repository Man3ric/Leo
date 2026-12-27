package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteStoreTest {

    private var stored: String = ""
    private fun store() = SiteStore(read = { stored }, write = { stored = it })

    @Test
    fun `a fresh install starts with the default sites`() {
        val sites = store().sites()
        assertTrue(sites.isNotEmpty())
        assertEquals("Cinejoy", sites.first().name)
    }

    @Test
    fun `the home site is always first`() {
        val store = store()
        store.add("Something Else", "https://example.org")
        assertEquals("Cinejoy", store().sites().first().name)
    }

    @Test
    fun `the home site survives a stored list that predates it`() {
        // An install from before the home site existed has its own list
        // saved. The home site still has to lead it.
        stored = "Old Site|https://old.example\nAnother|https://another.example"
        val sites = store().sites()
        assertEquals("Cinejoy", sites.first().name)
        assertTrue(sites.any { it.name == "Old Site" })
    }

    @Test
    fun `the home site cannot be removed`() {
        val store = store()
        store.removeAt(0)
        assertEquals("Cinejoy", store().sites().first().name)
    }

    @Test
    fun `added sites are kept`() {
        val store = store()
        store.add("My Server", "https://192.168.1.10:8096")
        val names = store.sites().map { it.name }
        assertTrue(names.contains("My Server"))
    }

    @Test
    fun `sites survive a reload`() {
        val store = store()
        store.add("Channel", "https://example.org/live")
        val reloaded = store()
        assertTrue(reloaded.sites().any { it.name == "Channel" })
    }

    @Test
    fun `removing a site takes it out of the list`() {
        val store = store()
        val before = store.sites()
        val victim = before[1]
        store.removeAt(1)
        val after = store.sites()
        assertEquals(before.size - 1, after.size)
        assertTrue(!after.any { it.name == victim.name })
    }

    @Test
    fun `removing out of range does nothing`() {
        val store = store()
        val before = store.sites().size
        store.removeAt(999)
        assertEquals(before, store.sites().size)
    }

    @Test
    fun `reset goes back to the defaults`() {
        val store = store()
        store.add("Temporary", "https://example.com")
        store.reset()
        assertEquals(SiteStore.defaultSites().size, store.sites().size)
        assertTrue(!store.sites().any { it.name == "Temporary" })
    }

    @Test
    fun `corrupt storage falls back to the defaults`() {
        stored = "this is not a site line"
        assertEquals(SiteStore.defaultSites().size, store().sites().size)
    }

    @Test
    fun `names with odd characters survive the round trip`() {
        val store = store()
        store.add("Bob's | Channel", "https://example.com/watch?v=1")
        val entry = store.sites().first { it.url == "https://example.com/watch?v=1" }
        assertEquals("Bob's | Channel", entry.name)
    }
}
