package com.man3ric.leo.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubmitGuardTest {

    @Test
    fun `a first submission goes ahead`() {
        val guard = SubmitGuard()
        assertTrue(guard.shouldSubmit("https://example.com", 0L))
    }

    @Test
    fun `the same target twice in a row is refused`() {
        // A TV keyboard can deliver ENTER as a key event and as an editor
        // action. The second one must not reload the page under the user.
        val guard = SubmitGuard()
        assertTrue(guard.shouldSubmit("https://example.com", 0L))
        assertFalse(guard.shouldSubmit("https://example.com", 120L))
    }

    @Test
    fun `the same target later is allowed again`() {
        val guard = SubmitGuard()
        assertTrue(guard.shouldSubmit("https://example.com", 0L))
        assertTrue(guard.shouldSubmit("https://example.com", 5_000L))
    }

    @Test
    fun `a different target is always allowed`() {
        val guard = SubmitGuard()
        assertTrue(guard.shouldSubmit("https://example.com", 0L))
        assertTrue(guard.shouldSubmit("https://other.example", 10L))
    }

    @Test
    fun `an empty target is refused`() {
        val guard = SubmitGuard()
        assertFalse(guard.shouldSubmit("", 0L))
        assertFalse(guard.shouldSubmit("   ", 0L))
    }

    @Test
    fun `resetting allows the same target again`() {
        val guard = SubmitGuard()
        assertTrue(guard.shouldSubmit("https://example.com", 0L))
        guard.reset()
        assertTrue(guard.shouldSubmit("https://example.com", 10L))
    }
}
