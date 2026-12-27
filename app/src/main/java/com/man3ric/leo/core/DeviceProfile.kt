package com.man3ric.leo.core

/**
 * Leo's performance profiles.
 *
 * The browser picks one automatically from the device's capabilities, and the
 * user can override it. Every switch that costs RAM or CPU lives here.
 */
enum class DeviceProfile(val id: String, val label: String) {
    /** Least RAM, least CPU. WebGL and WebGPU off, session-only site data. */
    CONSERVATIVE("conservative", "Conservative"),

    /** The default on a 2 GB TV. */
    BALANCED("balanced", "Balanced"),

    /** Only for devices with RAM and a GPU to spare. */
    TURBO("turbo", "Turbo"),
    ;

    val allowsWebGl: Boolean get() = this == TURBO

    val allowsWebGpu: Boolean get() = false

    val persistsSiteData: Boolean get() = this != CONSERVATIVE

    /**
     * Third-party cookies.
     *
     * On for **every** profile, including Conservative. This used to be off
     * on Conservative, on the theory that everything costs something — but a
     * cookie costs a few dozen bytes, and off is what broke sites: anti-bot
     * guards (DDoS-Guard and friends) set their clearance cookie and serve a
     * blank challenge page until it comes back, and players that live in
     * another domain's frame keep their session the same way. On the
     * developer's TV (1.4 GB, so Conservative) that was a black page. The
     * memory a profile saves must come from switches that actually use
     * memory; cookies are not one of them.
     */
    val allowsThirdPartyCookies: Boolean get() = true

    val preloadsNextSite: Boolean get() = this == TURBO

    val blocksThirdPartyFrames: Boolean get() = this != TURBO

    companion object {
        fun fromId(id: String?): DeviceProfile? = entries.firstOrNull { it.id == id }
    }
}

/** The inputs the profile decision is made from. */
data class ProfileInputs(
    val totalRamBytes: Long,
    val memoryClassMb: Int,
    val lowRam: Boolean,
    val maxVideoWidth: Int,
    val maxVideoHeight: Int,
    val maxVideoFrameRate: Int,
    val hasHardwareAvc: Boolean,
)

object ProfileSelector {

    private const val GIB = 1024L * 1024L * 1024L

    /**
     * Picks a profile from hard facts about the device.
     *
     * The order matters: the device's own "low RAM" signal wins, because
     * Android sets it precisely when the OEM knows the hardware is marginal.
     */
    fun select(inputs: ProfileInputs): DeviceProfile {
        // 1. The OS itself says this device is short on memory.
        if (inputs.lowRam) return DeviceProfile.CONSERVATIVE

        // 2. Not enough heap for a Chromium renderer plus our own process.
        if (inputs.memoryClassMb < 96) return DeviceProfile.CONSERVATIVE

        // 3. Not enough RAM in the machine to be comfortable.
        if (inputs.totalRamBytes < 3L * GIB / 2L) return DeviceProfile.CONSERVATIVE

        // 4. No hardware H.264 means no acceptable video, whatever the RAM.
        if (!inputs.hasHardwareAvc) return DeviceProfile.CONSERVATIVE

        // 5. The decoder tops out below HD; a leaner browser will not fix that.
        if (inputs.maxVideoWidth < 1280 || inputs.maxVideoHeight < 720) {
            return DeviceProfile.CONSERVATIVE
        }

        // 6. A small-RAM device gets the balanced profile.
        if (inputs.totalRamBytes < 4L * GIB) return DeviceProfile.BALANCED

        return DeviceProfile.TURBO
    }

    /**
     * The value we report to sites as `navigator.deviceMemory`.
     *
     * Mirrors the browser spec: rounded down to a power of two, capped at 8.
     * Reporting the truth is what stops a site from offering us a 4K rendition
     * our decoder cannot play.
     */
    fun deviceMemoryGb(totalRamBytes: Long): Int {
        val gib = totalRamBytes / GIB
        return when {
            gib <= 1L -> 1
            gib <= 2L -> 2
            gib <= 4L -> 4
            else -> 8
        }
    }
}
