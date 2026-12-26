# Leo — the lightest Android TV streaming browser

Leo is a browser built for one job: **playing video on a low-spec Android TV without
squeezing the device to death.** It is not a general-purpose browser with a TV skin —
it is a streaming-first browser with a minimal HTML engine, a native hardware-decoded
player, and a memory governor that treats every megabyte as scarce.

| | |
|---|---|
| **Target OS** | Android 11 (API 30) and up |
| **Target device** | Android TV, ~2 GB RAM, 4K 55" panel, weak SoC |
| **Stack** | Kotlin, single Activity stack, system WebView (Chromium) + Media3 |
| **APK budget** | ≤ 8 MB universal, no native libs, no ABI splits *(current release: under 3 MB)* |
| **Status** | M0 (foundation) built and green in CI — see [`docs/PLAN.md`](docs/PLAN.md) |

## Why it exists

A 2 GB Android TV has roughly **600–900 MB** of RAM already claimed by the OS, the
launcher, and background services. That leaves a working envelope of ~400–600 MB for
whatever the user is watching. A stock browser (Chrome, Firefox, or a WebView wrapper)
routinely exceeds that while decoding video, because the HTML engine, the compositor,
and the decoder each want their own budget.

Leo's answer is threefold:

1. **No engine of our own.** We reuse the platform WebView (Chromium) so the APK stays
   tiny and the engine stays updated by the OS. We strip it down: no WebGL, no WebGPU,
   no file access, no geolocation, one tab, capped caches.
2. **Decode in hardware, in the panel's native path.** Video plays through MediaCodec
   into a hardware overlay plane — never through a CPU texture pipeline.
3. **Spend RAM only while someone is watching.** A trim-memory ladder frees caches as
   the OS asks, and a "cold reset" can tear the WebView down and rebuild it when the
   device is genuinely starved.

## Documents

| Doc | What it covers |
|---|---|
| [`docs/TESTING.md`](docs/TESTING.md) | **Start here** — install the APK on your TV and test it |
| [`docs/PLAN.md`](docs/PLAN.md) | The master plan: architecture, budgets, milestones, risks |
| [`docs/adr/0001-html-engine.md`](docs/adr/0001-html-engine.md) | Why WebView, and why not GeckoView or a custom engine |
| [`docs/DEVICE-PROBE.md`](docs/DEVICE-PROBE.md) | Optional: collect device facts over `adb` if you ever want to |

## Building

> **Want to try it?** Download the APK: <https://github.com/Man3ric/Leo/releases/tag/dev-latest>
> then follow [`docs/TESTING.md`](docs/TESTING.md). No command line needed.

Requires **JDK 17** and the **Android SDK (platform 35, build-tools 35.0.0)**.

```bash
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest      # JVM unit tests (no device needed)
./gradlew :app:assembleRelease        # minified release build
```

CI (`.github/workflows/build.yml`) does the same on every push and **fails the build if
the release APK exceeds the 8 MB budget**. Release signing uses a `keystore.properties`
file that is never committed; the tag workflow picks it up from repository secrets.

Installing on a TV without a Play Store:

```bash
adb connect <TV_IP>:<PORT>            # wireless debugging
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Layout

```
app/src/main/java/com/man3ric/leo/
├── core/     CapabilityProbe · DeviceProfile · LeoApplication (governor + crash handler)
│             PrefStore · Diagnostics · SiteStore
├── web/      BrowserHost (the one WebView) · SettingsPolicy · Shim · Blocklist
└── ui/       PortalActivity · BrowserActivity · SitesActivity · HistoryActivity
              SettingsActivity · DiagnosticsActivity · CrashActivity
```

Three rules the codebase enforces:

1. **One WebView.** There is never a second one; `BrowserHost.release()` is the only
   way out, and it exists for the cold reset.
2. **No telemetry, ever.** Leo makes no network request of its own. The only thing
   that talks to the internet is the page the user asked for.
3. **No silent failures.** A crash opens a screen with the stack trace, and the last
   failure is printed at the top of Diagnostics. Screens never cast the Application
   without checking, and `ManifestTest` keeps the manifest honest.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
