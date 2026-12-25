package com.man3ric.leo.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlocklistTest {

    @Test
    fun `known ad hosts are blocked`() {
        assertTrue(Blocklist.matches("doubleclick.net"))
        assertTrue(Blocklist.matches("adnxs.com"))
        assertTrue(Blocklist.matches("googleadservices.com"))
    }

    @Test
    fun `sub domains are blocked too`() {
        assertTrue(Blocklist.matches("stats.g.doubleclick.net"))
        assertTrue(Blocklist.matches("secure.adnxs.com"))
    }

    @Test
    fun `content hosts are never blocked`() {
        assertFalse(Blocklist.matches("example.com"))
        assertFalse(Blocklist.matches("googlevideo.com"))
        assertFalse(Blocklist.matches("youtube.com"))
        assertFalse(Blocklist.matches("cdn.example.net"))
    }

    @Test
    fun `a host that merely contains a blocked name is not blocked`() {
        assertFalse(Blocklist.matches("notdoubleclick.net"))
        assertFalse(Blocklist.matches("doubleclick.net.evil.com"))
    }

    @Test
    fun `urls are matched through their host`() {
        assertTrue(Blocklist.isBlocked("https://ad.doubleclick.net/x.js"))
        assertFalse(Blocklist.isBlocked("https://www.youtube.com/watch"))
    }
}
