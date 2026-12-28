package com.man3ric.leo.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the exact bugs that shipped:
 *
 * - the manifest forgot to name Leo's own application class, so Android handed
 *   the activities a plain `Application` and every `application as
 *   LeoApplication` threw a `ClassCastException` the moment the user pressed
 *   a button;
 * - `SettingsActivity` was never registered, so the portal's Settings button
 *   threw `ActivityNotFoundException`.
 *
 * These are cheap tests that read the project files directly. They are worth
 * more than they look: a missing manifest attribute is invisible to the
 * compiler and only shows up as a crash on a device nobody in the project
 * owns.
 */
class ManifestTest {

    /** The `app` module directory, wherever the test happens to run from. */
    private val moduleDir: File by lazy {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app")
            if (candidate.isDirectory) return@lazy candidate
            dir = dir.parentFile
        }
        // Already inside the module.
        File("").absoluteFile
    }

    private fun moduleFile(path: String): File = File(moduleDir, path)

    private val manifest: String
        get() = moduleFile("src/main/AndroidManifest.xml").readText()

    private val gradle: String
        get() = moduleFile("build.gradle.kts").readText()

    @Test
    fun `the application class is declared`() {
        assertTrue(
            "Leo must register .core.LeoApplication in the manifest, " +
                "or every screen that reads app state will crash.",
            manifest.contains("android:name=\".core.LeoApplication\""),
        )
    }

    @Test
    fun `the application name is on the application element, not another one`() {
        // A cheap way to catch "the name ended up on the wrong element".
        val applicationTag = manifest.substringAfter("<application").substringBefore(">")
        assertTrue(
            "android:name must be an attribute of <application>",
            applicationTag.contains("android:name=\".core.LeoApplication\""),
        )
    }

    @Test
    fun `every activity in the ui package is registered`() {
        // The omission of SettingsActivity shipped once already: the portal
        // had a button for it and Android had never heard of it, so pressing
        // the button crashed with ActivityNotFoundException.
        val uiDir = moduleFile("src/main/java/com/man3ric/leo/ui")
        val classes = uiDir.listFiles { file -> file.extension == "kt" }
            .orEmpty()
            .map { it.name.removeSuffix(".kt") }
            .sorted()
        assertTrue("expected to find the ui package", classes.isNotEmpty())
        classes.forEach { name ->
            assertTrue(
                "$name exists but is not registered in the manifest",
                manifest.contains("android:name=\".ui.$name\""),
            )
        }
    }

    @Test
    fun `no screen casts the application without checking`() {
        // The pattern that caused the crash. Screens must use `as?`.
        val offenders = ArrayList<String>()
        moduleFile("src/main/java").walkTopDown()
            .filter { it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                if (text.contains("application as LeoApplication")) {
                    offenders.add(file.name)
                }
            }
        assertTrue(
            "These files cast the application without a safe cast: $offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `the crash screen runs in its own process`() {
        // It has to survive a main process that is in a bad way.
        val crashTag = manifest.substringAfter("android:name=\".ui.CrashActivity\"")
            .substringBefore("/>")
        assertTrue(
            "CrashActivity must run in its own process",
            crashTag.contains("android:process=\":crash\""),
        )
    }

    @Test
    fun `the launcher entry is the browser, straight onto the home site`() {
        // Leo boots directly into the browser full-screen; the portal is
        // reached from the browser toolbar's Menu button. A launcher
        // filter on any other activity would put a menu screen back in
        // the way.
        val browser = manifest.substringAfter("android:name=\".ui.BrowserActivity\"")
            .substringBefore("/activity>")
        assertTrue(
            "BrowserActivity must have the MAIN launcher intent filter",
            browser.contains("android.intent.action.MAIN"),
        )
        assertTrue(
            "BrowserActivity must be a Leanback launcher target",
            browser.contains("android.intent.category.LEANBACK_LAUNCHER"),
        )
        val portal = manifest.substringAfter("android:name=\".ui.PortalActivity\"")
            .substringBefore("/activity>")
        assertTrue(
            "PortalActivity must not be a launcher entry any more",
            !portal.contains("android.intent.action.MAIN"),
        )
    }

    @Test
    fun `the api level floor is thirty`() {
        assertTrue(
            "minSdk must be 30 (Android 11)",
            gradle.contains("minSdk = 30"),
        )
    }

    @Test
    fun `the release build still shrinks`() {
        assertTrue(
            "The release build must keep minifying code",
            gradle.contains("isMinifyEnabled = true"),
        )
    }

    @Test
    fun `the media3 path is still wired in`() {
        assertTrue(
            "Media3 is the native playback path; it must stay a dependency",
            gradle.contains("androidx.media3.exoplayer"),
        )
    }

    @Test
    fun `the version is still readable`() {
        assertTrue(
            "A version name keeps install problems diagnosable",
            gradle.contains("versionName"),
        )
        val code = Regex("versionCode = (\\d+)").find(gradle)?.groupValues?.get(1)?.toIntOrNull()
        assertTrue("versionCode must be a positive number, was $code", (code ?: 0) > 0)
    }

    @Test
    fun `the application id matches the namespace`() {
        assertTrue(
            "The namespace and the application id must agree",
            gradle.contains("namespace = \"com.man3ric.leo\"") &&
                gradle.contains("applicationId = \"com.man3ric.leo\""),
        )
    }

    @Test
    fun `cleartext http is allowed so an http-only host still loads`() {
        // The first build blocked cleartext, and the symptom was a blank
        // page with nothing to read: plenty of streaming sites serve the
        // player over http, and refusing it in silence looks like a broken
        // site rather than a broken browser.
        assertTrue(
            "usesCleartextTraffic must be true",
            manifest.contains("android:usesCleartextTraffic=\"true\""),
        )
        val config = moduleFile("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(
            "The network security config must permit cleartext",
            config.contains("cleartextTrafficPermitted=\"true\""),
        )
        // ...but the system trust store still has to be the one that decides.
        assertTrue(
            "https certificates must still be checked against the system store",
            config.contains("src=\"system\""),
        )
    }
}
