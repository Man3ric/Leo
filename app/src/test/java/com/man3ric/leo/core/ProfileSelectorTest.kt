package com.man3ric.leo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSelectorTest {

    private fun inputs(
        totalRamGb: Long = 2,
        memoryClassMb: Int = 192,
        lowRam: Boolean = false,
        width: Int = 1920,
        height: Int = 1080,
        hasAvc: Boolean = true,
    ) = ProfileInputs(
        totalRamBytes = totalRamGb * 1024L * 1024L * 1024L,
        memoryClassMb = memoryClassMb,
        lowRam = lowRam,
        maxVideoWidth = width,
        maxVideoHeight = height,
        maxVideoFrameRate = 60,
        hasHardwareAvc = hasAvc,
    )

    @Test
    fun `a two gigabyte tv gets the balanced profile`() {
        assertEquals(DeviceProfile.BALANCED, ProfileSelector.select(inputs(totalRamGb = 2)))
    }

    @Test
    fun `the low ram flag wins over everything`() {
        assertEquals(
            DeviceProfile.CONSERVATIVE,
            ProfileSelector.select(inputs(totalRamGb = 8, lowRam = true)),
        )
    }

    @Test
    fun `a small heap forces the conservative profile`() {
        assertEquals(
            DeviceProfile.CONSERVATIVE,
            ProfileSelector.select(inputs(totalRamGb = 2, memoryClassMb = 64)),
        )
    }

    @Test
    fun `a device with no hardware avc is conservative`() {
        assertEquals(
            DeviceProfile.CONSERVATIVE,
            ProfileSelector.select(inputs(totalRamGb = 2, hasAvc = false)),
        )
    }

    @Test
    fun `a decoder below hd is conservative`() {
        assertEquals(
            DeviceProfile.CONSERVATIVE,
            ProfileSelector.select(inputs(totalRamGb = 2, width = 720, height = 480)),
        )
    }

    @Test
    fun `a roomy device gets turbo`() {
        assertEquals(DeviceProfile.TURBO, ProfileSelector.select(inputs(totalRamGb = 8)))
    }

    @Test
    fun `device memory follows the browser spec`() {
        assertEquals(1, ProfileSelector.deviceMemoryGb(900L * 1024 * 1024))
        assertEquals(2, ProfileSelector.deviceMemoryGb(2L * 1024 * 1024 * 1024))
        assertEquals(4, ProfileSelector.deviceMemoryGb(3L * 1024 * 1024 * 1024))
        assertEquals(8, ProfileSelector.deviceMemoryGb(16L * 1024 * 1024 * 1024))
    }

    @Test
    fun `profiles round trip through their id`() {
        DeviceProfile.entries.forEach { profile ->
            assertEquals(profile, DeviceProfile.fromId(profile.id))
        }
        assertEquals(null, DeviceProfile.fromId("nonsense"))
    }

    @Test
    fun `only turbo allows webgl`() {
        assertTrue(DeviceProfile.TURBO.allowsWebGl)
        assertTrue(!DeviceProfile.BALANCED.allowsWebGl)
        assertTrue(!DeviceProfile.CONSERVATIVE.allowsWebGl)
    }
}
