package com.man3ric.leo.core

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leo's application object.
 *
 * Two jobs:
 *
 * 1. Probe the device once, off the main thread, and remember what we found.
 * 2. Own the memory governor. This is the part that keeps a 2 GB TV from
 *    killing the app mid-film.
 */
class LeoApplication : Application() {

    lateinit var prefs: PrefStore
        private set

    @Volatile
    var capabilityReport: CapabilityReport? = null
        private set

    @Volatile
    var profile: DeviceProfile = DeviceProfile.BALANCED
        private set

    /** The live browser host, so the governor can trim it. Weak: no leaks. */
    @Volatile
    private var activeHost: WeakReference<com.man3ric.leo.web.BrowserHost>? = null

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "leo-probe").apply { isDaemon = true }
    }

    private val probing = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        prefs = PrefStore(this)
        probeAsync()
    }

    /** Probes the device in the background and picks a performance profile. */
    fun probeAsync() {
        if (!probing.compareAndSet(false, true)) return
        executor.execute {
            try {
                val report = CapabilityProbe.probe(this)
                capabilityReport = report
                profile = prefs.profileOverride ?: ProfileSelector.select(
                    ProfileInputs(
                        totalRamBytes = report.totalRamBytes,
                        memoryClassMb = report.memoryClassMb,
                        lowRam = report.lowRam,
                        maxVideoWidth = report.bestHardwareVideo()?.maxWidth ?: 0,
                        maxVideoHeight = report.bestHardwareVideo()?.maxHeight ?: 0,
                        maxVideoFrameRate = report.bestHardwareVideo()?.maxFrameRate ?: 0,
                        hasHardwareAvc = report.videoCodecs.any {
                            it.mimeType == "video/avc" && it.hardwareOnly
                        },
                    ),
                )
            } catch (t: Throwable) {
                // A failed probe must never stop the app from starting.
            } finally {
                probing.set(false)
            }
        }
    }

    fun registerHost(host: com.man3ric.leo.web.BrowserHost) {
        activeHost = WeakReference(host)
    }

    fun unregisterHost(host: com.man3ric.leo.web.BrowserHost) {
        if (activeHost?.get() === host) activeHost = null
    }

    /**
     * The memory governor.
     *
     * Note on Android 14+: only TRIM_MEMORY_UI_HIDDEN and TRIM_MEMORY_BACKGROUND
     * are delivered any more — the RUNNING_* and COMPLETE levels were retired.
     * Leo's target is Android 11, where every level still arrives, but the
     * ladder below is written with threshold comparisons so it stays correct
     * on newer devices, and [isMemoryPressure] provides the proactive check
     * that the retired levels used to provide.
     */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                // Last chance: give everything back and rebuild on demand.
                activeHost?.get()?.release()
                trimCaches(aggressive = true)
            }

            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                activeHost?.get()?.trimCaches(aggressive = true)
            }

            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                activeHost?.get()?.trimCaches(aggressive = false)
            }

            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                activeHost?.get()?.trimCaches(aggressive = false)
            }

            else -> Unit
        }
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        activeHost?.get()?.trimCaches(aggressive = true)
    }

    /**
     * True when the device is short on memory right now.
     *
     * This is the proactive half of the governor: on Android 14+ the system
     * stopped sending the aggressive trim levels, so we look ourselves.
     */
    fun isMemoryPressure(): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        if (info.lowMemory) return true
        val threshold = (info.totalMem / 6).coerceAtLeast(64L * 1024 * 1024)
        return info.availMem < threshold
    }

    /** Free memory right now, for the diagnostics screen. */
    fun availableRamBytes(): Long {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.availMem
    }

    private fun trimCaches(aggressive: Boolean) {
        activeHost?.get()?.trimCaches(aggressive)
    }
}

/** The Leo application, from any context. */
val Context.leoApp: LeoApplication
    get() = applicationContext as LeoApplication
