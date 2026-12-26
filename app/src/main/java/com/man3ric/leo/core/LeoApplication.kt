package com.man3ric.leo.core

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.man3ric.leo.ui.CrashActivity
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leo's application object.
 *
 * Three jobs:
 *
 * 1. Probe the device once, off the main thread, and remember what we found.
 * 2. Own the memory governor. This is the part that keeps a 2 GB TV from
 *    killing the app mid-film.
 * 3. Make sure a crash is *visible*. An app that dies silently on an unknown
 *    TV is an app nobody can debug, so an uncaught exception becomes a screen
 *    with the stack trace on it.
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
        // First thing, before anything else can fail: from here on, a crash
        // leaves a readable trace instead of a dead app.
        installCrashHandler()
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
                // A failed probe must never stop the app from starting, but we
                // do want the reason on the Diagnostics screen.
                recordFailure("device probe failed", t)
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

    // ---------------------------------------------------------------------
    // Crash handling
    // ---------------------------------------------------------------------

    /**
     * Turns a crash into something the user can show us.
     *
     * The stack trace is written where the Diagnostics screen can find it, and
     * a screen shows it instead of the app vanishing. Background-thread
     * failures are recorded but do not kill the process: one bad background
     * task must never take the browser down with it.
     */
    private fun installCrashHandler() {
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                recordFailure("uncaught exception on ${thread.name}", error)
            } catch (t: Throwable) {
                // Never let the handler itself throw.
            }

            if (thread === Looper.getMainLooper().thread) {
                showCrash(error)
                // Give the crash screen a moment to be read, then leave cleanly.
                Handler(Looper.getMainLooper()).postDelayed({
                    Process.killProcess(Process.myPid())
                }, 8000)
            }
            // A background thread failing is not fatal: swallow it.
        }
    }

    private fun showCrash(error: Throwable) {
        try {
            val intent = Intent(this, CrashActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CrashActivity.EXTRA_ERROR, describe(error))
            startActivity(intent)
        } catch (t: Throwable) {
            // Nothing more we can do.
        }
    }

    private fun recordFailure(what: String, error: Throwable) {
        val text = "$what: ${describe(error)}"
        // Keep the standard Android crash log as well: some bugs are only
        // visible in the system's own report.
        try {
            Log.e(TAG, text, error)
        } catch (t: Throwable) {
            // Ignore.
        }
        try {
            if (::prefs.isInitialized) {
                prefs.recordFailure(text)
            }
        } catch (t: Throwable) {
            // Ignore.
        }
    }

    /** A compact, readable stack trace. */
    fun describe(error: Throwable): String {
        val builder = StringBuilder()
        builder.append(error.javaClass.name)
        error.message?.let { builder.append(": ").append(it) }
        builder.append('\n')
        error.stackTrace.take(40).forEach { frame ->
            builder.append("    at ").append(frame).append('\n')
        }
        var cause = error.cause
        var depth = 0
        while (cause != null && depth < 4) {
            builder.append("Caused by: ").append(cause.javaClass.name)
            cause.message?.let { builder.append(": ").append(it) }
            builder.append('\n')
            cause.stackTrace.take(12).forEach { frame ->
                builder.append("    at ").append(frame).append('\n')
            }
            cause = cause.cause
            depth++
        }
        return builder.toString()
    }

    private companion object {
        const val TAG = "Leo"
    }
}

/** The Leo application, from any context. Null when the app is not ours. */
val Context.leoApp: LeoApplication?
    get() = applicationContext as? LeoApplication
