# Leo — Master Plan

> **Mission:** the lightest Android TV browser that still streams video at Full HD
> with the least possible resource usage, on a 2 GB Android 11 TV.

- **Target:** Android TV, Android 11 (API 30) minimum, ~2 GB RAM, 4K 55" panel, low-end SoC
- **Not a general-purpose browser.** Single tab, no extensions, no sync, no account.
- **Status:** M0 and M1 done, M1.5 (the first TV test round) fixed and waiting on the TV.

---

## 0. Decisions locked

Confirmed with the project owner before M0 began:

| Question | Decision | Consequence |
|---|---|---|
| Google Play Services / Play Store on the TV? | **Yes** | A Chromium WebView provider exists and can be updated. Risks R1/R2 drop from "critical" to "watch". The WebView path in ADR 0001 stands. |
| Must DRM services (Netflix, Prime, Disney+) work? | **No — free/ad-supported streaming is the requirement** | We keep the Widevine *probe* (it costs one line and explains a lot), but we do **not** build the DRM playback path: no `DefaultDrmSessionManager`, no EME work beyond the permission grant, no DRM handoff. If that changes later, §6.3 is where it goes. |
| Ad/tracker blocking in scope? | **Yes** | The local blocklist ships in M1/M2 rather than M4 — on a weak SoC, ad scripts are one of the biggest causes of jank and memory pressure. |
| What next? | **Start M0** | Scaffold, CI, capability probe, diagnostics. |

One correction that research turned up after the plan was first written: **from
Android 14 the system no longer delivers `TRIM_MEMORY_COMPLETE`, `MODERATE` or the
`RUNNING_*` levels**, and `onLowMemory()` is never called. On our Android 11 target
every level still arrives, but the governor in §5.1 is written with threshold
comparisons and pairs the framework signals with a proactive check of our own
(`ActivityManager.MemoryInfo`), so it stays correct on newer devices.

---

## 1. The problem, in numbers

A 2 GB Android TV is not a 2 GB computer. Realistic RAM budget on a live Android 11 TV:

| Consumer | Typical |
|---|---|
| Kernel + system services + SurfaceFlinger | 250–400 MB |
| Leanback launcher + TV system apps (Google Play Services if present) | 150–350 MB |
| **Available for third-party apps** | **~400–700 MB** |
| A Chromium WebView renderer, idle | 60–120 MB |
| 1080p H.264/HEVC hardware decode (buffers + reference frames) | 30–80 MB |
| A second WebView, a JS-heavy page, or ads | 50–200 MB |

Three conclusions drive the entire design:

1. **RAM, not APK size, is the binding constraint.** A 5 MB app can OOM a device; a
   50 MB app can be fine. Every budget in this document is a *RAM* budget first.
2. **The engine is the largest single cost, and we do not need to ship it.** The system
   WebView means zero engine bytes in our APK and lets the OS update it.
3. **The device has one job while we run.** Leo must be able to *release* memory, not
   just use it. A browser that never gives memory back will be killed by the LMK
   during a two-hour film.

### What "maximum Full HD" actually means here

The panel is 4K, but the *decoder* is almost certainly 1080p-class. A cheap 2020–2022
TV SoC decodes H.264 1080p (often 4K H.265 in the mid-range, but rarely 4K60), and
its GPU may not even scale 4K well. **Leo's target is a stable, stutter-free 1080p
stream that plays for hours without thermal throttling** — not a 4K stream that
buffers, drops frames, and reboots the decoder. We therefore:

- probe the device's real decode capabilities at startup and cap accordingly;
- make the browser *report itself* as a 1080p-class device to streaming sites, so
  their adaptive-bitrate ladder picks efficient renditions (see §5.3);
- never let the site ask for a resolution the decoder cannot deliver.

---

## 2. Success metrics (acceptance gates)

These are hard numbers. A milestone is not done until the number is measured on the
target TV.

| Metric | Budget | How measured |
|---|---|---|
| APK size (release, universal) | **≤ 8 MB** *(current: under 3 MB)* | CI artifact size gate |
| Native libraries in APK | **0** | `unzip -l *.apk \| grep lib/` is empty |
| Cold start → interactive | **≤ 1.5 s** | `am start -W` / Macrobenchmark |
| Idle RSS (app + WebView, home screen) | **≤ 150 MB** | `dumpsys meminfo <pkg>` |
| RSS during 1080p playback | **≤ 400 MB** | `dumpsys meminfo` while playing |
| Renderer process RSS | **≤ 120 MB** | `dumpsys meminfo` (renderers section) |
| Steady CPU during playback | **≤ 20 % of one core** | `top -H -p <pid>` |
| Video decode | **hardware only** (never SW fallback) | `dumpsys media.codec` / `SurfaceFlinger --list` |
| Uptime during playback | **2 h, no crash, no freeze** | soak test |
| Thermal | no sustained throttle after 60 min | `/sys/class/thermal/thermal_zone*/temp` |
| Leak test | **no monotonic RSS growth** over 50 page loads | repeated `meminfo` sampling |

Only the first row can be measured without the device — and it is the row that
proves the architecture: **under 3 MB** for a browser, because the HTML engine is
the operating system's problem, not ours. The rest are waiting on the TV.

Lean's own internal rule: **if a feature cannot be justified against these numbers,
it does not ship.**

---

## 3. Architecture

### 3.1 Component map

```
┌──────────────────────────────────────────────────────────────────────┐
│ Leo process (single app process, no :remote, no ContentProviders)   │
│                                                                      │
│  ┌────────────┐   ┌──────────────┐   ┌───────────────────────────┐  │
│  │ PortalView │   │ BrowserHost  │   │ NativePlayer (Media3)     │  │
│  │ native UI  │──▶│ WebView host │   │  • HLS / DASH / progressive│  │
│  │ (home,     │   │  • 1 WebView │   │  • Widevine (DrmSessionMgr)│  │
│  │  settings) │   │  • 1 tab     │   │  • SurfaceView (overlay)  │  │
│  │             │   │  • EME grant │   └───────────────────────────┘  │
│  └────────────┘   └──────┬───────┘            ▲                        │
│                          │  manifest/m3u8     │ handoff              │
│  ┌───────────────────────┴────────────────────┴──────────────────┐  │
│  │ Core: CapabilityProbe · DeviceProfile · MemoryGovernor ·       │  │
│  │       PrefStore · Diagnostics · Logger                         │  │
│  └────────────────────────────────────────────────────────────────┘  │
└───────────────┬──────────────────────────────────────────────────────┘
                │ embedded provider (Chromium) — out of our APK
      ┌─────────▼──────────┐        ┌────────────────────────┐
      │ renderer process   │        │ GPU / compositor       │
      │  (sandboxed)       │        │ (SurfaceFlinger)       │
      └─────────┬──────────┘        └───────────▲────────────┘
                │ MediaCodec decode              │ hardware overlay plane
      ┌─────────▼─────────────────────────────────┴────────────┐
      │ 1080p H.264/HEVC decoder ──▶ SurfaceTexture ──▶ panel    │
      └───────────────────────────────────────────────────────────┘
```

### 3.2 Process and thread model

- **One app process.** No `:remote` WebView, no separate services, no `ContentProvider`.
  Every extra process costs a runtime and several MB of heap that never comes back.
- **Exactly one `WebView` instance for the app's lifetime.** Navigations reuse it; there
  is no tab strip, no background tabs, no prerender. A second WebView is the single
  easiest way to double the memory floor.
- **Chromium's renderer is a separate process** and is the largest RAM consumer we
  cannot avoid. Everything else in Leo is deliberately small enough to fit around it.
- **Threads:** UI thread only for view work; one background thread for pref/IO; the
  Media3 player uses its own internal threads (playback, loading) — no custom
  threading framework, no coroutine fan-out on the hot path.
- **No `android:largeHeap`.** Requesting a bigger heap on a 2 GB device is exactly
  the wrong move: it lets us survive at the cost of the OS killing something else.

### 3.3 The three playback paths

| Path | When | Engine | Notes |
|---|---|---|---|
| **A — Web playback** | Default for any site | Chromium media stack → MediaCodec | Full site UI, ads, account flows. Works only if the provider handles the format. |
| **B — Native playback** | Direct media URLs (`.m3u8`, `.mpd`, `.mp4`), or when the WebView can't handle HLS, or user picks "Play natively" | Media3 + MediaCodec | Cleanest path: no page, no ads, minimal RAM, full hardware decode. DRM-capable. |
| **C — Degraded** | No WebView provider on the device | Media3 only | Browser features (browsing, logins) unavailable; direct media URLs still play. Clear message shown. |

**Why Path B is first-class.** HLS support in Chromium-on-Android has been
provider-version and OEM dependent (the platform `MediaPlayer` HLS path, plus newer
native HLS support), and MSE-based players need a JS player library the page must
load. We therefore *probe* `canPlayType('application/vnd.apple.mpegurl')` at runtime
and route HLS to the native player when the WebView is not up to the job. Doing this
also lets us strip ads and the page's own player chrome out of the playback path.

**Why we don't hand off DRM playback to the native player by default.** DRM services
tie the license request to the client identity (user-agent, device attestation,
Widevine security level). A native Media3 session is not the same client as the
browser session, so some services refuse. Path B DRM therefore stays opt-in per URL
until proven on the target device.

---

## 4. Rendering engine configuration

### 4.1 Baseline `WebSettings` (the "stripped" config)

Applied once at WebView creation, in code, with no XML inflation of defaults:

```kotlin
settings.apply {
    javaScriptEnabled = true                 // required by every streaming site
    domStorageEnabled = true
    databaseEnabled = true
    loadWithOverviewMode = true
    useWideViewPort = true
    setSupportZoom(false)                   // TV has no pinch
    builtInZoomControls = false
    displayZoomControls = false
    mediaPlaybackRequiresUserGesture = profile == DeviceProfile.CONSERVATIVE
    // A player opened in a pop-up carries no gesture of its own, so on a TV
    // the autoplay requirement has to go or the film never starts.
    javaScriptCanOpenWindowsAutomatically = false
    setSupportMultipleWindows(false)
    allowFileAccess = false                  // no local file reach
    allowContentAccess = false
    geolocationEnabled = false
    saveFormData = false
    cacheMode = WebSettings.LOAD_DEFAULT
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    userAgentString = profile.userAgent
}
```

`WebChromeClient` is deliberately minimal — no JavaScript alert/confirm boxes (they
break D-pad UX; we render our own in-app dialogs), and **only**
`RESOURCE_PROTECTED_MEDIA_ID` is granted in `onPermissionRequest` so EME/Widevine
works. Camera, mic, geolocation and sensors are always denied.

### 4.2 Optional WebView features (gated by `WebViewFeature`)

| Feature | Use | Gate |
|---|---|---|
| `OFFSCREEN_PRE_RASTER` | Portal ↔ web transitions with no blank frame | `WebViewFeature.isFeatureSupported` |
| `ALGORITHMIC_DARKENING` | Free dark mode without page JS | same |
| `REQUESTED_WITH_HEADER_ORIGIN_ALLOW_LIST` | Some players check `X-Requested-With` | same |
| `SAFE_BROWSING` | Phishing/malware protection (provider-side) | keep on by default |

Every one of these is **optional at runtime**. A device with a 3-year-old WebView
provider must get a working browser, just a slightly less polished one.

### 4.3 User-Agent / site profile

Streaming sites branch on the UA to pick a player and a rendition ladder. We ship
three profiles, chosen by the Device Profile (§5.2):

| Profile | UA | When |
|---|---|---|
| **TV-tuned** (default) | Android TV / mobile Chrome UA, `Leanback`-ish | Keeps mobile/TV layouts: lighter DOM, less JS, smaller images |
| **Desktop** | Desktop Chrome UA | Sites that only ship a desktop player (some DRM services) — heavier page, better compatibility |
| **Custom** | user-supplied | Escape hatch |

We deliberately do **not** spoof desktop by default: desktop layouts are the heaviest
thing we can be asked to render, and the TV-tuned profile is what keeps RAM and CPU low.

### 4.4 Safe Browsing and other provider-side costs

Chromium's Safe Browsing list and the provider's own caches live in the provider
process, not ours — they cost us RAM indirectly. It stays **on by default**: a browser
that streams from arbitrary sites without phishing protection is not shippable. We
note the cost, measure it in M3, and only offer a "reduce RAM" opt-out that disables
it *with a visible warning*.

---

## 5. The three systems that make Leo light

### 5.1 Memory governor

A `ComponentCallbacks2` implementation, plus lifecycle hooks. Levels are compared as
thresholds (`>=`), never as exact values, and every level that Android 14 retired is
backed by a proactive check of our own.

| Signal | Action |
|---|---|
| `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` | Clear WebView HTTP cache (`clearCache(true)` — cheap, async), drop prefetched tiles, cancel pending loads, release the diagnostics buffers |
| `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)` | Also `webView.stopLoading()`, `pauseTimers()`, `CookieManager.flush()`, clear `WebStorage` for non-essential origins |
| `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` | `webView.onPause()`, stop the player unless it is the foreground activity, release the `SurfaceView` |
| `onTrimMemory(TRIM_MEMORY_BACKGROUND)` | Trim caches; the page stays loaded so returning to it is instant |
| `onTrimMemory(TRIM_MEMORY_COMPLETE)` | **Cold reset:** `destroy()` the WebView, drop the player, clear all caches. Rebuild lazily on next use |
| `Activity.onStop()` (no player active) | Release the decoder and the `SurfaceView` so the OS reclaims ~40 MB immediately |
| **Proactive check** (every 30 s during playback, and before starting a stream) | If `MemoryInfo.availMem` falls below `totalMem / 6` or `lowMemory` is set, trim caches ourselves — this is what covers Android 14+, where the aggressive trim levels no longer arrive |
| `onLowMemory()` | Same as `TRIM_MEMORY_COMPLETE` (never called from Android 14) |

The **cold reset** is the trick that keeps Leo alive on a starved device: it is
cheaper and more reliable than trying to shrink a Chromium renderer, and a fresh
WebView costs ~600 ms to come back. It is only reachable when the OS is genuinely
out of memory, so the user rarely notices it (we restore the page from history).

### 5.2 Device profile (auto-selected)

`CapabilityProbe` runs once at startup and picks a profile. The user can override it.

| Setting | Conservative | Balanced *(default on 2 GB)* | Turbo |
|---|---|---|---|
| WebGL / WebGL2 | off | off | on (if the GPU can) |
| WebGPU | off | off | off |
| Third-party cookies | off | off | off |
| Safe Browsing | on | on | on |
| Web cache | cleared aggressively | normal | normal |
| Site data (localStorage/IndexedDB) | per-session only | persist | persist |
| Preload of likely-next site | no | no | yes |
| Ad/tracker block list | on | optional | optional |
| Background network | off | off | off |

Nothing in the app runs a background thread, a scheduled job, or a service. That is
both a RAM decision and a privacy decision.

### 5.3 The capability shim ("tell sites we are a 1080p TV")

The single most effective lever for *"maximum Full HD with least resource usage"*.
Streaming services choose an adaptive ladder based on what the client reports. On a
4K panel, sites happily hand us 4K renditions that the decoder cannot sustain.

At page start we inject a tiny script (≈30 lines, no framework) that overrides:

| Property | Reported value | Why |
|---|---|---|
| `navigator.deviceMemory` | `2` | Matches reality; avoids "8 GB desktop" ladders |
| `navigator.hardwareConcurrency` | `2` | Avoids high-concurrency tiers |
| `screen.width` / `screen.height` | `1920` / `1080` | Makes the site serve 1080p renditions |
| `devicePixelRatio` | `1` | Avoids 2×/3× image assets |
| `navigator.maxTouchPoints` | `0` | Desktop/TV path, no touch UI |

The injected script is **feature-detected and defensive**: every override is wrapped
so that a site that breaks cannot break the page, and the shim is injected via
`document.start` hooks so it lands before the page's own player script runs.

**Honest limitation:** EME-based services (Netflix, Prime Video, Disney+) gate their
maximum resolution on the *Widevine security level and device certification*, not on
the UA or the shim. Those we cannot negotiate — we can only report the device's real
level (L1 = full HD, L3 = usually capped at 720p) and set expectations in the UI.
This is why the Widevine probe is a first-class feature (§6.3).

---

## 6. Playback design

### 6.1 Web path (Path A)

- The WebView renders the page; `<video>` is decoded by Chromium's media stack.
- **Fullscreen**: `WebChromeClient.onShowCustomView` hands us the video's
  `CustomView`; we reparent it into a dedicated fullscreen container, keep the
  activity's `FLAG_KEEP_SCREEN_ON`, and restore on `onHideCustomView`.
  *Known quirk:* some WebView builds fail to present video surfaces unless a
  `SurfaceView` exists in the hierarchy — we always keep one `SurfaceView` in the
  layout (also used by Path B) so the video layer is always composited correctly.
- **Hardware overlay**: Chromium writes video frames into a `SurfaceTexture` that
  SurfaceFlinger promotes to a hardware overlay plane. We never copy frames into a
  `TextureView` in our own code.
- **Wake lock**: `FLAG_KEEP_SCREEN_ON` while a video element reports it is playing
  (polled cheaply via the shim, not via a busy timer).
- **Media keys**: `KEYCODE_MEDIA_PLAY_PAUSE`, `STOP`, `NEXT`, `PREVIOUS` are
  forwarded to the page's `<video>` element through the shim; when Path B is active
  they drive the Media3 player instead.

### 6.2 Native path (Path B)

- **Media3 1.11.x**: `media3-exoplayer` + `media3-exoplayer-hls` + `media3-exoplayer-dash`.
- **No `media3-ui`**: it drags in AppCompat/Material and a `PlayerView` we would
  replace anyway. We use a bare `SurfaceView` and `player.setVideoSurfaceView(...)`,
  and build TV-style controls ourselves (large focusable buttons, D-pad friendly).
- **`SurfaceView`, not `TextureView`**: the video goes straight to a hardware
  overlay plane; a `TextureView` would cost an extra full-screen buffer copy
  (~8 MB at 1080p) plus CPU per frame.
- **Decoder**: default `MediaCodecVideoRenderer` with fallback enabled, but with
  **software fallback disabled in Turbo/Conservative profiles** — a software decode
  of 1080p on a weak SoC will melt the device, and a clean failure is better than a
  2 fps slideshow.
- **Audio**: `AudioAttributes` with `USAGE_MEDIA`, `CONTENT_TYPE_MOVIE`; audio focus
  is handled so the TV's own volume keys keep working (we never take volume over).
- **Playback service**: a `MediaSessionService` only if we want the TV's media
  transport UI. Optional (M4) — it costs a service process, which conflicts with
  our "one process" rule, so it is behind a flag.

### 6.3 DRM probe (informational only)

Per §0, DRM playback is **out of scope**: the product requirement is free and
ad-supported streaming. We still probe Widevine, because it costs one property read
and it explains surprises:

```kotlin
val drm = MediaDrm(MediaDrm.UUID_WIDEVINE)
val level = drm.getPropertyString("securityLevel") ?: "?"   // "L1", "L3", ...
val hdcp  = drm.getPropertyString("hdcpLevel")       ?: "?"
```

Interpretation we show the user:

| Widevine level | What it means for streaming |
|---|---|
| **L1** | Hardware-protected decryption → full HD (1080p) for certified services |
| **L3** | Software decryption → most services cap at 480p–720p |
| **none** | No Widevine → DRM sites will not play at all; clear-mode HLS/DASH still works |

If DRM ever comes back into scope, the work is: a `DefaultDrmSessionManager` on the
native player (§6.2), the `RESOURCE_PROTECTED_MEDIA_ID` grant (already implemented),
and a DRM handoff experiment — see M6.

### 6.4 Capability probe

`CapabilityProbe` collects, in one pass at startup (all cheap, no network):

- WebView provider package + version (`WebView.getCurrentWebViewPackage()`)
- Widevine level + HDCP level
- Hardware video decoders and their max resolution/frame-rate
  (`MediaCodecList` → `VideoCapabilities.getSupportedWidths/Heights/FrameRates`)
- Hardware audio decoders (AAC, AC3/EAC3, Opus, Dolby Digital Plus)
- RAM class (`ActivityManager.getMemoryClass`), low-RAM flag
- `WebSettings.getDefaultUserAgent`, `isWebViewAvailable`
- `canPlayType` results for HLS / DASH / MP4 via a throwaway WebView

Output: a one-screen **Diagnostics** report the user can export to a text file or
share (via `ACTION_SEND`). Field debugging on an unknown OEM TV is otherwise
guesswork, so this ships in M0.

---

## 7. TV UX (the "10-foot" layer)

TVs have no mouse, no keyboard, and no text caret. The UX is designed around the
remote, not adapted from a phone.

- **Launcher presence:** `LEANBACK_LAUNCHER` (TV home row) *and* `LAUNCHER` (phones),
  with a 320×180 xhdpi banner and a dedicated 55"-legible icon.
- **Focus model:** explicit focus order, a visible 3 dp accent ring on every focusable
  element, and never a focus trap. A remote that can't see where it is is unusable.
- **D-pad semantics:** `DPAD_UP/DOWN` scroll the page when no element has focus;
  `DPAD_LEFT/RIGHT` move focus; `DPAD_CENTER` activates; `BACK` walks history and
  exits at the root (with a "press BACK again to exit" guard).
- **On-screen keyboard:** the TV already ships one, and it works with the remote, so
  **we do not build a keyboard**. Leo's URL field focuses the system IME and gets out
  of the way. This was originally planned as a custom D-pad-navigable `View`; the
  target device answered the question and the work was dropped — a second input
  method would have cost APK bytes and screen space for nothing.
- **Media keys:** play/pause/stop/next/previous are forwarded to the active video
  (page `<video>` or the native player), because that's what people press on a couch.
- **Volume keys:** never intercepted. The TV's own volume control is sacred.
- **No text selection, no zoom, no context menu, no long-press menus.** All UI
  affordances are visible buttons.
- **Layout:** landscape-only, `resizeableActivity=false`, no action bar, no system
  bars, TV-safe margins, minimum 24 dp touch/DPAD targets.
- **Text entry in pages:** the WebView's own text fields focus the system IME, which
  the target TV provides. If a device has no IME at all, the URL bar still accepts
  text typed on a physical keyboard or a connected handset.
- **Portal (home screen): native views, not HTML.** Zero page load, instant start,
  ~0 MB. Tiles for the user's pinned streaming sites + a "type a URL" entry point.
  An optional custom homepage URL is supported for people who insist.

---

## 8. Security and privacy

| Concern | Policy |
|---|---|
| Cleartext HTTP | **Allowed** (changed 2026-12-26 — see below) |
| File/content access | Disabled in WebView; no `MANAGE_EXTERNAL_STORAGE` |
| Permissions | `INTERNET` + `ACCESS_NETWORK_STATE` only. No location, camera, mic, storage |
| Web permissions | Only `RESOURCE_PROTECTED_MEDIA_ID` granted; everything else denied |
| Third-party cookies | On except on the Conservative profile (a player in another domain's frame needs them) |
| Safe Browsing | On by default; a Settings toggle turns it off for a domain that gets flagged and would otherwise show a wall |
| Pop-ups | Allowed, and folded back into the one WebView (a site that opens its player with `window.open()` shows nothing otherwise) |
| Mixed content | Allowed in Chrome's compatibility mode (an http video inside an https page is common) |
| Telemetry | **None.** Leo makes no network requests of its own. No analytics, no crash server, no fonts, no CDN |
| History/bookmarks | Stored locally only, in a private app dir; a "clear on exit" option exists |
| DNS | System resolver; optional DNS-over-HTTPS is *not* shipped (adds a dependency and a failure mode for little gain on a TV) |

**Why cleartext is now allowed.** The first rule of this plan was that Leo
blocks http. On a real TV that rule produced a blank page with no explanation:
free streaming sites routinely serve the page over https and the video over
http, and some serve everything over http. A browser that cannot reach the
host the user asked for is not a browser, it is a wall. The trade is explicit
and the scope is small — the device is on a home network, and every https
connection still uses the system trust store.

The zero-telemetry stance is a product feature, not an oversight: on a TV, a browser
that phones home is a browser that burns RAM and bandwidth on a device that has
neither to spare.

---

## 9. Build, packaging, and delivery

### 9.1 Project shape

```
Leo/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml        # version catalog, single source of truth
├── gradle.properties
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/.../leo/
│       │   ├── core/        # CapabilityProbe, DeviceProfile, MemoryGovernor,
│       │   │               # PrefStore, Diagnostics, Logger
│       │   ├── web/         # BrowserHost, WebViewFactory, SettingsPolicy, Shim
│       │   ├── player/      # NativePlayer, DrmProbe, MediaKeyRouter
│       │   ├── ui/          # PortalActivity, BrowserActivity, PlayerActivity,
│       │   │               # SettingsActivity, OnScreenKeyboard, Dialogs
│       │   └── platform/    # RemoteKeys, WakeLock, Immersive
│       └── res/             # lean theme, no Material, no AppCompat widgets
├── docs/
│   ├── PLAN.md
│   ├── DEVICE-PROBE.md
│   └── adr/0001-html-engine.md
└── .github/workflows/build.yml
```

- **Single Gradle module.** Multi-module is nice for hygiene but adds build time and
  ceremony; with one module and a strict package layout we get the same discipline.
- **Kotlin**, `minSdk 30`, `compileSdk`/`targetSdk` = latest stable at implementation.
- **Dependencies (deliberately short):** `androidx.core:core-ktx`,
  `androidx.activity:activity-ktx`, `androidx.webkit:webkit`,
  `androidx.profileinstaller`, `androidx.media3:media3-exoplayer` (+hls, +dash),
  `androidx.preference:preference-ktx` (or hand-rolled prefs — decide in M0).
  **No AppCompat, no Material, no Compose, no DI framework, no networking library.**
- **R8 full mode** with `shrinkResources`, plus `proguard-rules.pro` keeps for
  Media3/Chromium reflection.
- **Zero native code** → one universal APK, no ABI splits, no NDK, no Play App Bundle
  complexity. (Media3's `extension-cronet` is excluded precisely because it ships
  `.so` files.)
- **Baseline profile** (`androidx.profileinstaller` + `baseline-prof.txt`) → ART
  precompiles our hot paths → faster cold start on Android 11+.

### 9.2 CI (GitHub Actions)

- `build.yml`: on push/PR — assemble debug + release, run unit tests, run lint, and
  **fail the build if the release APK exceeds the size budget**.
- `release.yml`: on tag — assemble release, sign with a keystore from repository
  secrets, publish the APK as a workflow artifact, and emit a SHA-256 checksum.
- Unit tests must be JVM-only (no Robolectric in the critical path) so the loop stays
  seconds-long: the settings policy, URL normalisation, profile selection, memory
  ladder and shim generation are all pure Kotlin and fully testable.

### 9.3 Signing

Release keystore is **never** in the repo. It is generated locally, backed up by the
maintainer, and injected into CI as a base64 secret. The app ships as a plain APK
(sideload-friendly — the target TV likely has no Play Store) with a documented
`adb install` path and a SHA-256 checksum for verification.

---

## 10. Testing and validation

| Level | What | Notes |
|---|---|---|
| **Unit (JVM)** | Profile selection, URL normalisation, settings policy, shim generation, memory-ladder decisions | Pure Kotlin, no Android framework → fast, runs in CI |
| **Instrumentation** | WebView creation on a device, `onPermissionRequest` EME grant, fullscreen video host, D-pad navigation | Runs on a TV emulator image (`android-tv`, 2 GB RAM config) and on the real TV |
| **On-device diagnostics** | The Diagnostics screen (probe output + live RSS/CPU/thermal) | Shipped in the app — the only way to debug an unknown OEM TV remotely |
| **Soak test** | 2 h continuous 1080p playback; 50-page navigation loop | Manual, scripted checklist; watch RSS growth and thermal state |
| **Site matrix** | A fixed list of 12–15 streaming sites × 3 networks | Per-site notes: play quality, resolution reached, DRM yes/no, ad behaviour |

The **site matrix** is the acceptance test for "a streaming browser" — a browser that
plays YouTube but not the site the user actually watches has failed.

---

## 11. Roadmap

Each milestone ends with a measurable gate, not a demo.

### M0 — Foundation ✅ (gate: a signed debug APK that installs and reports its own capabilities)
- Gradle scaffold, version catalog, R8 config, baseline profile stub
- Lean theme, launcher icon + banner, `LEANBACK_LAUNCHER` entry
- `CapabilityProbe` + Diagnostics screen (WebView provider, codecs, Widevine, RAM)
- CI pipeline with the APK size gate
- *Deliverable:* installable APK that prints a full capability report

**Outcome (2026-12-25):** the project builds green in CI, the release APK is inside
the 8 MB budget with room to spare (under 3 MB), and the JVM unit tests pass (63). Every
push publishes a **signed preview build** at
<https://github.com/Man3ric/Leo/releases/tag/dev-latest>, so the app can be installed
on the TV and updated in place without any release key handling. The M0 gate is
*half* met: the APK exists and the probe is implemented, but "installs and reports its
own capabilities" can only be confirmed on the actual TV — that is the next step.

**The crash that taught us the most (2026-12-26).** The preview build installed and
opened on the TV and on the phone, and then *every* option in the portal died
instantly. The cause was a single missing manifest attribute: `<application>` never
named Leo's own `LeoApplication`, so Android supplied the default `Application` and
four screens that read app state through `application as LeoApplication` threw
`ClassCastException` on every entry. A second, independent omission — `SettingsActivity`
was never declared — would have thrown `ActivityNotFoundException` from the Settings
button.

Three lessons are now encoded in the build rather than in a comment:

1. **No screen depends on the Application subclass.** Screens read preferences
   through `leoPrefs()` and the application through `leoApplication()` (a safe cast),
   so a screen cannot crash because of how the app object was set up.
2. **A crash must be visible.** An uncaught exception now opens a crash screen in its
   own process showing the stack trace, and the last failure is printed at the top of
   Diagnostics. On an unknown TV, a silent death is undiagnosable.
3. **The manifest is tested.** `ManifestTest` asserts that the application class is
   declared, that every activity in the `ui` package is registered, that no screen
   casts the application unsafely, and that the API floor and size budgets have not
   drifted. The two bugs above are exactly the class of bug it exists to catch.

**What the build taught us** (worth keeping, these are the facts the plan assumed):

| Assumption | Reality |
|---|---|
| `WebSettings.setOffscreenPreRaster` is a cheap win | It is public, but the docs say offscreen pre-rasterised WebViews **use more memory**. We only ever have one visible WebView, so we dropped it — the opposite of "lightest". |
| The androidx.webkit feature constants are public API | Most are; `REQUESTED_WITH_HEADER_ALLOW_LIST` is `@RestrictTo(LIBRARY_GROUP)` and has to be spelled out as a string. |
| `MediaDrm.UUID_WIDEVINE` exists | It does not. The Widevine UUID (`edef8ba9-79d6-4ace-a3c8-27dcd51d21ed`) is now spelled out in `CapabilityProbe`. |
| `VideoCapabilities.getSupportedWidths()` returns an array | It returns a `Range<Integer>`, and the frame-rate range is scaled by 1000 on most devices. |
| `WebViewClient.onReceivedError(...)` returns an error code | It returns `Unit`; the error code moved to `WebResourceError`. |
| The system sends `TRIM_MEMORY_*` aggressively | Only `UI_HIDDEN` and `BACKGROUND` survive on Android 14+, so the governor also polls memory itself. |

### M1 — Core browser (gate: the site matrix loads 12/15 sites with D-pad navigation)
- `BrowserHost` + one reusable WebView, stripped `WebSettings`
- Navigation (back/forward/reload/stop), URL bar, history, bookmarks
- Remote key routing, error/loading states, bookmarks, downloads, explicit home and
  search controls (the TV's own on-screen keyboard is used for text entry)
- Native portal home screen with pinned site tiles

**Status (2026-12-26):** implemented. The portal is native, the site list is
editable on the device, and the browser has back/forward/reload/home, a URL field
that searches as well as navigates, bookmarks with a save toggle, a history screen,
and downloads handed to the system download manager. Still open: a distinct
**Search** control (the URL field covers it today), a download list inside Leo, and
the site matrix itself, which needs the real TV.

### M1.5 — The first TV test (2026-12-27)

The preview build went onto the real TV and four things were broken. They are
fixed, and each fix is now a test rather than a hope.

| What the user saw | Cause | Fix |
|---|---|---|
| Diagnostics never finished | `Context.getDisplay()` throws on an Application context (API 30+), so the probe died on its first line | The probe goes through `DisplayManager`, and every capability query has its own fallback — one unsupported OEM API can no longer take the whole report down |
| The report was unreadable | The plain-English summary was buried under a stack trace, and a `ScrollView` whose only child is a `TextView` does not scroll with a D-pad | Summary and last failure first, detail after, and the scroll driven by hand from a key listener on the report |
| Cinejoy was a blank page | Pop-ups were refused (the player opens in one), third-party cookies were off on every profile (the player lives in another domain's frame), and cleartext HTTP was blocked (the video is served over http) | Pop-ups are folded back into the one WebView, third-party cookies are on outside the Conservative profile, cleartext is allowed with the system trust store still in charge of https |
| ENTER did nothing in the URL field | Some TV keyboards send ENTER as a key event rather than as an editor action | Both are handled, and a guard refuses the second delivery so the page does not reload under the user |
| Cinejoy was not first and not the default | The home site was an ordinary tile | It is pinned: it leads the list, cannot be removed or moved, is the big tile on the portal, and is where the browser opens |

Two escape hatches were added because a browser that cannot reach the site the
user asked for is not a browser: **Settings → Site layout** (desktop or TV/mobile)
and **Settings → Safety checks** (off, for a domain that Safe Browsing has
flagged as a whole). Both default to the safe choice.

**Outcome (2026-12-27):** CI is green — 80 JVM tests, lint clean, release APK
2,971,164 bytes against an 8 MB budget — and the signed preview build is
published at <https://github.com/Man3ric/Leo/releases/tag/dev-latest>. The
physical-TV check is still outstanding and is the only thing that can close this
milestone.

**TV round two (2026-12-27, evening).** Diagnostics now completes on the real
TV, and it changed the diagnosis. The set is a MediaTek `m7332` board with
1,385 MB of RAM visible (582 MB free), a 1080p hardware H.264/HEVC/VP9/AV1
decoder and Widevine L1 — but its WebView provider is **Chrome 83**, thirteen
majors below the Chrome 96 floor Svelte asks for. Cinejoy (a SvelteKit app)
still showed a black page. Two code-level causes were fixed at once:
third-party cookies and autoplay are no longer switched off by the
Conservative profile (that profile is what a 1.4 GB TV gets, and a cookie
costs bytes, not RAM), and the capability shim now doubles as a
compatibility shim, supplying the builtins modern apps call on their first
render (`String#replaceAll`, `Promise.any`, `Array#at`, `structuredClone`,
`crypto.randomUUID`, and friends) to engines that lack them. The browser
also got honest about failure: JavaScript errors, HTTP refusals and renderer
deaths are recorded where Diagnostics shows them, a dead renderer rebuilds
the WebView and reloads the page instead of leaving a black screen, and the
summary warns in plain English when the engine is too old for modern sites.
What Leo cannot do is update another package: if the TV has a Play Store,
updating Android System WebView / Chrome there remains the single most
effective step, and the test guide now says so first.

**TV round three (2026-12-27, late).** With the WebView updated by hand,
Cinejoy loads — so Leo was "app-ified" around the site rather than rebuilt
as a native app: the browser boots full-screen with the toolbar hidden
(MENU/INFO floats it over the page as an overlay, and it tucks itself away
when idle, so showing it no longer resizes the WebView), and a
document-start script gives pages proper D-pad spatial navigation — a
visible focus ring that steps poster to poster and drags sideways rows
along — so no mouse cursor is needed. Lag work for weak boards alongside:
algorithmic darkening is Turbo-only (it costs full-page repaints), the
renderer asks for IMPORTANT priority so the LMK leaves it alone, and a
Reduce-animations setting (on by default) flattens CSS motion a small SoC
struggles to composite.

**TV round four (2026-12-27, late).** The round-three navigation was
*correct in spirit, chaotic in practice*: centre-distance scoring let
diagonal elements in other rows (and the fixed header) steal the
highlight, LEFT could land rightwards, and the anchor desynced from the
real focus. The search is now tiered — same-band first (which is what
keeps RIGHT inside a movie row), then scroll-and-retry for virtualised
carousels, then any-direction — anchored on the actual `activeElement`
with a virtual edge anchor for the first press, and every press
synthesises the mousemove web players wait for before showing controls.
Fullscreen got an exit that does not depend on the site (MENU/BACK leave
it), the first frame is poked into drawing (the black-until-any-key
symptom), the launcher entry moved from the portal to the browser (Leo
boots straight onto Cinejoy; the portal is the toolbar's Menu button),
and the portal lost its tagline — the menu says "Leo" and nothing else.
The site's player problem is answered properly rather than worked
around: when a page video is actually playing, BrowserHost hands the
stream (direct URL, or the sniffed MSE playlist with its headers) to a
native Media3 Leo player — fullscreen by construction, remote-first
controls, no fullscreen button to hunt.

**TV round five (2026-12-25).** User verdict on 0.3.0: navigation *much*
better. Four defects remained. (1) **Settings unreachable below the fold** —
`activity_settings.xml` was a plain LinearLayout with no ScrollView, so
D-pad focus moved to invisible buttons (UP from the bottom appeared to
scroll, DOWN appeared dead). It is now a ScrollView with the Close button
pinned below it, plus an `OnGlobalFocusChangeListener` that calls
`requestRectangleOnScreen` on the newly focused view so DOWN past the fold
really scrolls. (2) **Leo player: sound, no picture** — the `SurfaceView`
hole-punch never composited on the MediaTek TV, and `prepare()` ran before
any surface existed. The player now uses a `TextureView` (ordinary view
compositing), prepares only once a surface is bound, surfaces
`onPlayerError` on screen instead of silent black, and restores play state
across pause/resume. (3) **Black first paint persisted** —
`View.invalidate()` cannot force a frame from a hardware-accelerated
WebView, whose compositor paints only when the page paints (a keypress
worked because our JS focus/scroll forced a paint). `pokeRendering()` now
also dispatches a JS resize + 1px scroll wiggle, repeats at
+450ms/+900ms, and the initial load is deferred until the WebView is
attached (`webContainer.post`). (4) **Site player controls faded
mid-navigation** — `wakeControls()` dispatched `mousemove` on `document`,
which propagates document→window and never reaches the player element
actually listening. Events are now targeted via `elementFromPoint` at
screen centre and at the bottom control-bar strip (`mousemove` +
`pointermove` + `mouseover`), with a 700ms keep-awake interval that stays
alive for 20s after the last real keypress — long enough to walk to the
servers icon. Version 0.3.1 (code 8).

**TV round six (2026-12-25).** 0.3.1 regression: the Leo player showed the
picture but played no sound — the mirror image of 0.3.0 (sound, black
picture). The only playback-path change in 0.3.1 was hand-rolling the
surface lifecycle: a manual `Surface` from the `TextureView`, with
`prepare()` deferred until after `setVideoSurface`. On this TV that left
the audio renderer silent while video decoded (no `onPlayerError`;
playback reached READY, so the pipeline was misconfigured by timing, not
failing on the stream). The player now uses the canonical Media3 flow —
`setVideoTextureView(...)` with ExoPlayer managing the surface and an
immediate `prepare()` — which is also the prepare-early timing whose audio
worked in 0.3.0. A STATE_READY audit records "no audio track selected" in
Diagnostics if that ever recurs, so the next report carries the track list
instead of a guess. Version 0.3.2 (code 9).


**TV round seven (2026-12-25).** Sound fixed in 0.3.2 (picture and audio
together). Two seek defects: (1) seeking landed on a frozen frame with no
playback — `seekBy` clamped forward seeks to exactly `duration`, parking
the player on its last frame in the ENDED state, and nothing re-asserted
playback after a seek. `seekStep` now clamps 1s short of the end and calls
`play()` after every seek, so a seek always continues playing. (2) No
hold-to-seek: LEFT/RIGHT now accelerates while held — a 10s tap, then a
300ms tick whose step grows with hold time (10s → 20s → 40s → 60s,
`PlayerTime.holdStepMillis`, unit-tested), started on keydown and stopped
on keyup/pause rather than riding raw key repeats (far too twitchy for HLS
segment fetches). Repeated seeks aim from a virtual position so they don't
chase the lagging reported position while buffering. Version 0.3.3 (code 10).

**TV round eight (2026-12-25).** Two player defects. (1) **Still no audio**
(0.3.0 had sound; 0.3.1–0.3.3 picture-only). With the stream, source
building, and listener unchanged since 0.3.0, the remaining variables were
our surface plumbing and ExoPlayer's silent track-selection failure mode:
the default selector can leave audio unselected without any error when it
cannot prove decoder support. The player now uses the canonical Media3
setup end to end — `PlayerView` (texture surface type) managing the
surface, explicit `AudioAttributes` (USAGE_MEDIA) with focus handling, and
a READY-state check that force-selects the first audio track when none is
selected but one exists, recording the outcome in Diagnostics either way
(including the no-audio-track-in-stream case, which would indict the
handoff URL instead). (2) **Stretched picture**: a raw `TextureView`
stretches its texture to the view rect; the site letterboxes because it
preserves the video aspect. `PlayerView`'s FIT resize mode reproduces the
site's bars exactly; a new Settings toggle ("Stretch video to fill
screen", default off) switches to FILL for edge-to-edge. media3-ui added
(1.5.1). Version 0.3.4 (code 11).

**TV round nine (2026-12-25).** 0.3.4 still silent (PlayerView, audio
attributes, forced track selection all in place). Re-examining the five
builds, the one variable that perfectly tracks the symptom is the video
surface family: 0.3.0 (the only build with sound) prepared with NO surface
bound and used a SurfaceView; every silent build since bound a
TextureView-family surface (manually, via setVideoTextureView, or via
PlayerView texture_view). On this MediaTek firmware, configuring the video
codec against a SurfaceTexture surface appears to take the audio path down
(no error; READY reached). Audio offload ruled out (disabled by default in
Media3). This build replicates 0.3.0's recipe with PlayerView's managed
binding: surface_type=surface_view, prepare() strictly before
playerView.player attach. It also records a one-line track summary
(selected codec per type) in Diagnostics on every READY — ground truth
whichever way it breaks — and fails soft: a handed-off stream with no
audio track returns the user to the site player with an on-screen message
instead of silent video. If this build is sound-but-black or still
silent, the built-in player is dropped per the user's call; the site
player (MENU/BACK escape + keep-awake controls) is the fallback.
Version 0.3.5 (code 12).

**TV round ten (2026-12-25).** The 0.3.5 bail fired on the TV: "No sound in
this stream" — i.e. the READY-state check found NO audio track group in
the handed-off source at all. That datum overturns the firmware theory of
rounds five–nine: the stream itself was video-only. Root cause: the
playlist sniffer kept the LAST .m3u8/.mpd of the load, and HLS players
fetch the master playlist first, then video-only rendition playlists — so
ExoPlayer was dutifully playing a soundtrack-free variant, in READY state,
with no audio track to select. (0.3.0's "sound" was the site's audio
leaking from the paused page; the surface theories were chasing that
shadow.) Fixes: (1) the sniffer keeps the FIRST playlist per page load
(usually the master, which carries the audio renditions), resetting on
page start and on page-URL change so SPA navigations repopulate it.
(2) Failure fallback as requested: onPlayerError and the no-audio case
now exit via `exitWithFailure()` — setResult(RESULT_FAILED), brief
on-screen message, finish — and the browser latches the failed stream
(query-free URL) and page in BrowserHost, never re-grabbing that film; a
different film is unaffected. This ends the 60s-suppress-expiry loop that
kept switching the user back into the broken player. (3) The READY
diagnostics line now includes the stream URL tail. Version 0.3.6 (code 13).

**TV round eleven (2026-12-25) — hotfix.** 0.3.6 crashed on load ("nothing
plays"): the new page-change detection in `notePlaylistRequest` read
`webView.url`, but `shouldInterceptRequest` runs on Chromium's background
thread (`ThreadPoolForeg`), where any WebView method is a fatal
`checkThread` RuntimeException (user's crash photo confirmed). Fix: the
sniffer never touches the WebView — it reads a `@Volatile currentPageUrl`
cache refreshed only on the main thread (page start/finish, every poll;
the poll also self-heals a stale sniff slate after SPA navigation). Sniff
fields are @Volatile (bg write, main read), the probe only accepts a
sniffed playlist belonging to the current page, and the sniffer body is
wrapped in try/catch so it can never kill a load again. Version 0.3.7
(code 14).

**TV round twelve (2026-12-25) — recovery instead of quitting.** 0.3.7
played with picture and sound at last, but two failure paths still quit
mid-film: `ensureAudioTrack()` bailed with "No sound in this stream" on
every READY (so audio vanishing at a rebuffer — about 2 minutes in —
quit the film), and `onPlayerError` exited on the first error. Same
root cause as the site player's own 6–10-minute audio cut-outs:
Cinejoy's separate audio rendition rides a short-lived signed URL;
when it dies, the site player recovers by re-fetching fresh playlist
URLs while Leo just quit — and the site player then restarted the film
from 0 ("the whole site reloaded"), because nothing resumed it at
Leo's position. Fixes: (1) the no-audio bail is one-time-only at the
first READY (2.5s recheck); audio vanishing later, and any player
error, reload the source at the current position — the site player's
own cure — up to 3 attempts with backoff, resetting after 20s of clean
playback; only then hand back with "Couldn't play this stream".
(2) The player returns its position on every exit; the browser seeks
the site player there and plays (immediately, or via a 5-minute
pending resume the poll applies if the page had to reload).
(3) Site-player audio-stall workaround: the probe also reports
`webkitAudioDecodedByteCount`/`webkitVideoDecodedByteCount`; if audio
bytes flatline ~15s while video flows (audio having flowed before), the
site player is nudged +10s to force fresh fragments (120s cooldown).
Version 0.3.8 (code 15).

**TV round thirteen (2026-12-25) — recovery ladder v2.** 0.3.8's
reload-first recovery froze on the last frame ("Recovering the
stream…" stuck, once black): re-loading the source at the exact
failing position hung in BUFFERING — no error fired, so no further
attempt ever ran. The user's manual fix worked every time: seek
forward ~10s, pause a couple of seconds, play. Recovery is now a
ladder mirroring that: (1) audio-vanish → seek +10s (end-clamped),
brief pause, auto-play, on the existing source; (2) a 12s watchdog
(only while play-when-ready, and requiring actual audio tracks)
escalates to a full source reload — fresh HTTP factory and cookie,
prepare then seek +2s; (3) a second watchdog failure hands the film
back (resume-at-position unchanged). Player errors enter at rung 2.
Clean playback (READY + 20s) resets the ladder; user pause/seek/OK
cancel the rung-1 auto-play. Version 0.3.9 (code 16).

**TV round fourteen (2026-12-25) — re-arm button + skip-server.**
The user found the real culprit behind the minutes-in audio deaths:
Cinejoy's default server (Light) has broken streams in every browser;
Solara plays cleanly. Two toolbar additions (browser only; no page JS
touched, so navigation is unaffected): (1) "Leo player: retry" clears
the failure latch/suppress/stall state in `BrowserHost` on demand —
previously only an app restart re-armed the takeover. (2) "Skip
server" blocks the last stream's host (tracked by the sniffer and at
handoff) in a new persisted `blockedStreamHosts` pref;
`shouldInterceptRequest` refuses that host's media requests so the
site falls through to its next server (Nebula, then Solara) —
sidestepping the drag-to-reorder server list a remote cannot operate.
Settings gains a "Skipped servers" row to clear the blocks. Version
0.3.10 (code 17).
**TV round fifteen (2026-12-25) — remote drag + retry/startup fixes.**
User testing of 0.3.9+0.3.10: (a) "Leo player: retry" mid-film entered
the Leo player to a black/last frame — the handoff still sought
before prepare and nothing watched a stuck startup. Fixed:
prepare-then-seek at handoff plus a 12s startup watchdog feeding
the recovery ladder (reload, then site fallback at position).
(b) "Skip server" did not fall through: Cinejoy only falls through
when a server has no stream at selection time, and only media was
blocked; the whole host is now blocked (main frame excepted).
(c) The durable fix for server order is the site's own persisted
drag list, so: **remote drag** — opt-in Settings toggle (default
off); when on, a document-start helper (injected before DpadNav,
capture phase) registers OK=pick up/drop and arrows=move only for
strict draggable-looking rows (draggable attribute / grab cursor /
drag handle, resolved to sibling rows), synthesizes pointer+mouse
(or HTML5 drag) drags one slot per press, and sets
`__leoDragActive`, which DpadNav honours — navigation untouched
otherwise. Recovery seek-nudge reduced 10s → 5s per user feedback.
Version 0.3.11 (code 18).

**TV round sixteen (2026-12-25) — drag-handle recognition.** The user:
Cinejoy's server rows are dragged by a small handle BUTTON at the left
(the only focusable part of the row); the server-name text is not
focusable, and 0.3.11's helper never recognised the handle. Widened
recognition: strong signals (draggable attr, aria-grabbed, aria-label/
title mentioning drag/reorder, any data attribute mentioning drag,
class/id tokens drag/handle/grip/sortable/move/reorder/draggable —
Tailwind `cursor-move` and Lucide `grip-vertical` both land here) beat
weak ones (computed cursor grab/grabbing/move), and strong descendants
beat a weak row-level cursor, so the pointer starts on the actual
handle button with the row resolved as its sibling row. The synthetic
drag is now more faithful: native event order (pointer, touch, mouse),
touch events included, moves retargeted at elementFromPoint like a
real pointer, slower traversal. Version 0.3.12 (code 19).

**TV round seventeen (2026-12-25) — structural drag handles, audio
language mirroring, subtitles, auto-next-episode.** (1) Drag still
unrecognised on Cinejoy: the focusable part is a small handle BUTTON
at the row's left carrying none of the signals. Added a strict
structural fallback: an icon-only (≤2 chars) BUTTON at a row edge,
≤35% of its sibling row's width, as that row's ONLY focusable
element — posters (row itself focused, centred/worded/multiple
controls) stay excluded; moveBy reuses the grabbed handle node.
(2) Multi-audio streams played different languages site vs Leo: the
sniffer now records every playlist URL; `core/LanguageHint`
extracts the language token from the site's fetched rendition URLs
(most recent wins) and the Leo player force-selects the matching
audio track at READY. Diagnostics logs track languages.
(3) Subtitles: .vtt/.srt requests are sniffed; the likeliest subtitle
(device language, then audio hint) rides along as an external text
track, in-band subtitle renditions are mirrored via the same hint,
and INFO cycles subtitle tracks/off in the Leo player.
(4) Auto next episode (Leo player only): the probe captures a
"Next Episode" link; when present at handoff the player
auto-advances 3s after ENDED via RESULT_NEXT_EPISODE and the browser
navigates there (re-handoff plays it); movies have no such link and
simply end, and a series' last episode ends the chain.
Version 0.3.13 (code 20).

**TV round eighteen (2026-12-25) — drag v3, subtitle catalog, URL-derived
auto-next.** User TV verdict on 0.3.13: drag still unrecognised (grip-icon
handle highlights, OK does nothing); no subtitles in the Leo player (the site
offers per-language lists of ~8 community-rated tracks, loaded on demand —
nothing had been fetched by takeover time); no up-next (the site's button
appears at ~98% of ITS player, which Leo pauses at handoff, so the probe
never saw it). Fixes: (1) Drag structural tier rebuilt — visible-text width
(sr-only labels no longer poison the check), tabindex=-1 clutter ignored,
wide-short row shape (≥1.8× aspect) instead of sole-focusable strictness,
descendant search when focus lands on the row; an OK-miss now shows a
diagnostic pill naming the element. (2) The probe harvests the player's
declared subtitle tracks (<track> elements + textTracks: src/language/label/
mode) every poll; the sniffer also widens to common subtitle extensions and
subtitle/caption paths. ALL candidates ride to the Leo player as subtitle
configurations; the pick prefers the site's SHOWING track, then device
language, then audio hint; in-band-only streams still mirror by hint/device
language at READY (and on tracks-changed). Diagnostics logs the TEXT group
and candidate count. (3) Auto-next derived from the page URL instead:
Cinejoy episode pages carry `se`/`ep` params (movies have neither, so films
can never autoplay); `core/NextEpisode` computes same-season-next then
next-season-first candidates (plus generic season/episode, s/e and
sxxexx path forms). The Leo player shows "Up next" at ~97% (credits ticker)
and advances at ENDED; the browser loads the first candidate and VERIFIES it
by watching the poll for real playback (20s trial), falling through to the
next candidate — season opener after a finale — and stopping with a toast
when none play. Audio-language hint additionally falls back to the page's
`dp` slug (`?dp=inception-hindi-…`), which encodes Cinejoy's language
variant. Version 0.3.14 (code 21).

**TV round nineteen (2026-12-25) — freshest-server streams, hold-until-retry,
drag exits.** User TV verdict on 0.3.14: drag works (Solara to top ✓) but
could not be exited (had to kill the app) and false-matched settings toggles;
after a mid-page server switch Leo handed over the OLD server's stale stream;
leaving Leo's player auto-re-grabbed after the suppress window. Fixes:
(1) Sniffer keeps the first (master) playlist PER HOST; handoff uses the most
recently active host's master, so a server switch hands over the new server.
Blocked hosts never enter the map. (2) Voluntary BACK-out of Leo's player now
holds takeover indefinitely (handoffHeldByUser) until toolbar retry re-arms
and instantly poll-takes-over; failure-latch semantics unchanged.
(3) Drag: BACK never reaches page JS — the activity now asks the page
(window.__leoDropDrag) before every BACK; drop() refocuses the row; a
watchdog auto-drops vanished/idle (45s) drags; structural tier excludes
form controls, switch/checkbox/radio roles and aria-checked/pressed
candidates, and rows containing form controls. Version 0.3.15 (code 22).
 (0.3.9 itself was not yet TV-tested; the user tests
0.3.9+0.3.10 together.)

### M2 — Playback (gate: 1080p fullscreen playback for 30 min, hardware decode confirmed)
- Fullscreen video host + `onShowCustomView` handling, keep-awake
- EME permission grant, DRM probe surfaced in the UI
- Native Media3 player: HLS / DASH / progressive, `SurfaceView`, custom TV controls
- URL → native player handoff; media-key routing
- **Local ad/tracker blocklist active by default** (mechanism ships in M0, list and
  tuning land here) — measurable saving on every streaming site

### M3 — Lightness (gate: RSS ≤ 400 MB during playback, cold start ≤ 1.5 s, no leak over 50 pages)
- Memory governor + cold reset
- Device profiles (Conservative / Balanced / Turbo), auto-selection
- Capability shim (deviceMemory / screen size / DPR)
- Cache and site-data management, session-only mode
- Baseline profile generation from a Macrobenchmark run

### M4 — TV polish (gate: a non-technical user can find and play a stream with the remote only)
- Settings screen (lean, self-explanatory), search, "continue watching"
- Subtitle handling, resume position, playback speed
- Media session / system transport integration (behind a flag)

### M5 — Release (gate: reproducible signed artifact + checksum + install instructions)
- Signing pipeline, versioning, release notes
- Privacy statement, user documentation, TV install guide
- Site matrix re-run on the final build

### M6 — Stretch (only if the budgets hold)
- Handoff between web and native playback for DRM titles
- Picture-in-picture (Android TV has no PiP UI — likely dropped)
- Sync of bookmarks/history via a user-supplied endpoint (opt-in, zero default traffic)
- A "compat" GeckoView variant for devices with no Chromium WebView (ADR 0002)

---

## 12. Risks

| # | Risk | Impact | Likelihood | Mitigation |
|---|---|---|---|---|
| R1 | **No WebView provider on the TV** (AOSP images without Play Store) | Critical — no browsing at all | **Low** (Play Store confirmed present) | Probe at startup anyway; degrade to Path C with a clear message; GeckoView compat variant only if the probe says otherwise |
| R2 | **Old/limited WebView provider** (no MSE, no EME, no HLS) | High — many sites unplayable | Low–Medium | Gate every feature on `WebViewFeature`; route media to the native player (Path B) |
| R3 | **Widevine L3 or absent** | Medium — DRM sites capped, but DRM is out of scope | Medium | Probe and display the level up front; no software workaround exists and none is needed |
| R4 | **Thermal throttling** during long 1080p decode | High — quality collapse after ~30 min | Medium | Hardware decode only; 1080p (not 4K) ceiling; keep the SoC idle otherwise; soak-test with thermal logging |
| R5 | **LMK kills the app** during playback | High — user-visible crash | Medium | Memory governor, cold reset, proactive pressure check, no background work, strict RSS budget |
| R6 | Sites detect the browser and serve the desktop experience | Medium — RAM blowup | Medium | TV-tuned UA by default, device-memory shim, per-site "use mobile version" one-tap override |
| R7 | Ads/scripts dominate CPU on a weak SoC | Medium — stutter | High | Local block list (now in scope); native playback path bypasses page ads entirely |
| R8 | Decoders can't do 1080p60 (only 1080p30) | Medium — judder on action content | Medium | Probe real capabilities; if 60 fps is unsupported, prefer 1080p30 over 720p60 |
| R9 | No TV IME for text entry | Low | **Low** — the target TV has an on-screen keyboard | Use the system IME. A custom keyboard was planned and then dropped: the device answered the question, so we spend the bytes elsewhere. |
| R10 | The site matrix is dominated by one big player (e.g. a single JS app) | Medium — a single site breaks the app | Medium | Isolate failures: a page crash must not take the browser down; always offer the native player for the same URL |

---

## 13. Explicitly out of scope

To keep the "lightest" promise honest, these are **not** in Leo (v1):

Ad blocking beyond a small local list · ad/tracker *tracking* protection · password
manager · bookmarks sync · extensions · tab switching / multi-window · a full
download manager (parallel queue, pause/resume, categories, scheduling — Leo ships
the simple case: a download that starts from the page and lands in one folder) ·
printing · desktop-mode CSS hacks · casting/Chromecast · picture-in-picture
· cloud account · any form of telemetry · any third-party SDK · Compose UI ·
AppCompat/Material widgets · a bundled HTML engine.

---

## 14. Questions still open

Answered in §0; these remain, and all of them are measurable on the device rather than
debatable:

1. **What exactly is the SoC?** Decides the real decode ceiling (1080p30 vs 1080p60)
   and whether 4K HEVC is even on the table. → the diagnostics screen answers this.
2. **Is 4K output wanted at all?** A 4K stream through a 1080p decoder is strictly worse
   than a 1080p stream. We cap at the decoder's ceiling by default; the user can
   override if their device can really do it.
3. **How long is the blocklist?** It needs a maintenance owner. Start with the
   conservative list in M0 and grow it with measured evidence from the site matrix.
4. **Which sites are in the acceptance matrix?** The user's actual watch list is worth
   more than our guesses — it should drive the M1 gate.

---

## 15. Next action

1. **Reinstall the fixed preview build** on the TV (and the phone) over the previous
   one — the same development key is used, so it installs in place. See
   [`../docs/TESTING.md`](../docs/TESTING.md); no command line and no `adb`.
2. **Work through every portal option** and confirm none of them crashes: Browse, My
   sites, History, Settings, Diagnostics.
3. **Open Diagnostics and photograph it.** That converts the remaining assumptions into
   facts, and it now carries the last failure if anything went wrong.
4. Then M1: the rest of the real browser loop — explicit home and search controls, a
   bookmarks screen, downloads, and the native Media3 playback path.
