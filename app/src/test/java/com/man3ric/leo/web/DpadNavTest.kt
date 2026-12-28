package com.man3ric.leo.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DpadNavTest {

    @Test
    fun `the script listens for the remote arrows in the capture phase`() {
        val script = DpadNav.script("#4ADE80")
        assertTrue(script.contains("__leoDpad"))
        assertTrue(script.contains("addEventListener('keydown'"))
        assertTrue(script.contains("'ArrowRight'"))
        assertTrue(script.contains("'ArrowLeft'"))
        assertTrue(script.contains("'ArrowUp'"))
        assertTrue(script.contains("'ArrowDown'"))
        // Capture phase: we must see the key before the page's own handlers.
        assertTrue(script.contains("}, true)"))
    }

    @Test
    fun `navigation moves a visible highlight and activates it with OK`() {
        val script = DpadNav.script("#4ADE80")
        assertTrue(script.contains("__leoFocus"))
        assertTrue(script.contains("outline:3px solid #4ADE80"))
        assertTrue(script.contains("scrollIntoView"))
        assertTrue(script.contains(".focus("))
        assertTrue(script.contains("current.click()"))
    }

    @Test
    fun `text fields and video elements keep their arrow keys`() {
        // Typing needs the caret keys; players need seek/volume. Both are
        // guarded, or browsing a form or a film would fight the remote.
        val script = DpadNav.script("#4ADE80")
        assertTrue(script.contains("isContentEditable"))
        assertTrue(script.contains("'TEXTAREA'"))
        assertTrue(script.contains("'VIDEO'"))
    }

    @Test
    fun `a row that cannot be reached by focus can still be scrolled`() {
        // The sideways movie rows: when no poster lies in the pressed
        // direction, the nearest scrollable ancestor takes the step.
        val script = DpadNav.script("#4ADE80")
        assertTrue(script.contains("scrollStep"))
        assertTrue(script.contains("scrollLeft"))
        assertTrue(script.contains("scrollTop"))
    }

    @Test
    fun `the accent colour is sanitised before it reaches the CSS`() {
        val good = DpadNav.script("#12abEF")
        assertTrue(good.contains("outline:3px solid #12ABEF"))

        val bad = DpadNav.script("red; } body{display:none")
        assertTrue(bad.contains("outline:3px solid ${DpadNav.FALLBACK_ACCENT}"))
        assertFalse(bad.contains("display:none"))
    }

    @Test
    fun `the search is tiered, anchored, and wakes player controls`() {
        // Tier 1 is the same band (overlap), tier 2 scrolls the container
        // and looks again, tier 3 is any-direction. The anchor is the real
        // focused element or a virtual viewport-edge point — never a guess
        // from screen centre, which is how LEFT used to land on the right.
        val script = DpadNav.script("#4ADE80")
        assertTrue(script.contains("overlapOf"))
        assertTrue(script.contains("findBest"))
        assertTrue(script.contains("scrollContainerStep"))
        assertTrue(script.contains("resolveAnchor"))
        assertTrue(script.contains("virtualAnchor"))
        assertTrue(script.contains("activeElement"))
        // Gentle reveals: nearest, never centre the page horizontally.
        assertTrue(script.contains("inline: 'nearest'"))
        // Remote presses synthesise the mousemove web players wait for.
        assertTrue(script.contains("wakeControls"))
        assertTrue(script.contains("mousemove"))
    }
}
