package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerTimeTest {

    @Test
    fun `formats positions the way a player overlay shows them`() {
        assertEquals("0:00", PlayerTime.format(0))
        assertEquals("0:00", PlayerTime.format(-5))
        assertEquals("0:07", PlayerTime.format(7_000))
        assertEquals("0:59", PlayerTime.format(59_999))
        assertEquals("1:00", PlayerTime.format(60_000))
        assertEquals("12:34", PlayerTime.format(754_000))
        assertEquals("59:59", PlayerTime.format(3_599_000))
        assertEquals("1:00:00", PlayerTime.format(3_600_000))
        assertEquals("1:02:03", PlayerTime.format(3_723_000))
        assertEquals("2:00:00", PlayerTime.format(7_200_000))
    }

    @Test
    fun `hold seek steps escalate the longer the key is held`() {
        assertEquals(10_000L, PlayerTime.holdStepMillis(0))
        assertEquals(10_000L, PlayerTime.holdStepMillis(-5))
        assertEquals(10_000L, PlayerTime.holdStepMillis(1_499))
        assertEquals(20_000L, PlayerTime.holdStepMillis(1_500))
        assertEquals(20_000L, PlayerTime.holdStepMillis(2_999))
        assertEquals(40_000L, PlayerTime.holdStepMillis(3_000))
        assertEquals(40_000L, PlayerTime.holdStepMillis(4_999))
        assertEquals(60_000L, PlayerTime.holdStepMillis(5_000))
        assertEquals(60_000L, PlayerTime.holdStepMillis(60_000))
    }
}
