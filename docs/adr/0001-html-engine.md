# ADR 0001 — HTML engine: system WebView, and nothing else

- **Status:** Accepted (draft, pending on-device validation)
- **Date:** 2026-12-25
- **Deciders:** Leo core
- **Supersedes:** —

## Context

Leo needs an HTML engine to (a) render streaming sites, (b) run the JavaScript that
those sites use to negotiate playback, and (c) complete logins. Everything else in the
app — the UI, the portal, the native player — we write ourselves and can keep small.

The target device is an Android 11 TV with ~2 GB RAM and a weak SoC. On such a device
the HTML engine is **the** dominant memory consumer. The engine decision therefore
determines whether Leo is viable at all, and it is largely a trade between APK weight
and runtime RAM.

Three candidates were evaluated.

### A. System WebView (Chromium) — *chosen*

The HTML engine ships with Android (or is updated via Play). Zero engine bytes in our
APK. Hardware-accelerated media pipeline with MediaCodec, so 1080p decode costs
almost no CPU. Widevine EME support in the provider, so DRM services can work.

Costs: the provider is out of our control (version, behaviour, bugs); a WebView
renderer process still costs ~60–120 MB RSS on a weak AArch64 CPU; on AOSP TVs with no
Play Store the provider can be **absent entirely** (`MissingWebViewPackageException`),
which is the single largest risk to this plan.

### B. GeckoView (Mozilla)

A full engine we ship and control (~+35–45 MB APK, 3 processes: content, GPU, socket).
Rejected for three reasons:

1. **No Widevine.** GeckoView does not implement the Widevine CDM. DRM services
   (Netflix, Prime Video, Disney+) either refuse or degrade. For a *streaming* browser
   this is disqualifying.
2. **Heavier per-process overhead.** GeckoView's content process + GPU process have a
   larger floor than a single Chromium renderer.
3. **Media pipeline maturity.** HLS/DASH/EME support in GeckoView on Android has
   historically lagged Chromium.

Kept as a possible **separate "compat" APK variant** later, only if we ever need to
target a device with no Chromium WebView *and* no Play Store.

### C. Our own engine (Servo / Chromium-lite / a custom HTML parser)

Rejected outright. A usable HTML+CSS+JS engine is person-years of work and hundreds of
MB of RAM to run. It would defeat the entire premise.

### D. No engine — native-only streaming launcher

Also rejected as the primary path (sites need logins and JS), but **adopted as a
degraded mode**: if no WebView provider exists, Leo still works as a URL/manifest
player using Media3, and says so clearly instead of crashing.

## Decision

**Use the system WebView as the only HTML engine. No engine bytes in the APK.**

Consequences we accept:

- Leo must detect a missing/legacy provider at startup and degrade gracefully
  (`CapabilityProbe`), never crash with `MissingWebViewPackageException`.
- Leo must never assume the provider is current. Every WebView feature we want is
  gated behind `WebViewFeature` (`androidx.webkit`) and silently skipped if absent.
- Leo must work without the provider. The native Media3 player is therefore a
  **first-class path**, not a fallback bolt-on — it is what plays HLS/DASH/MP4 URLs
  when the WebView's media stack cannot.
- Where the WebView cannot be tuned enough (e.g. HLS support varies by provider
  version and OEM), we route the media URL to the native player instead of fighting it.

## Consequences summary

**Positive**

- Smallest possible APK that still has a real browser inside (target ≤ 8 MB).
- Hardware video decode via the same MediaCodec path as the OS.
- DRM possible where the device provides Widevine (L1 = full HD; L3 = capped).
- Engine updates arrive without an app update.

**Negative**

- RAM floor is set by Chromium's renderer, not by us.
- Behaviour varies across OEM provider builds; we must probe rather than assume.
- No control over engine internals; all tuning is via `WebSettings`/`WebViewCompat`.

**Neutral**

- The app is not a general-purpose browser: single tab, no extensions, no sync.

## Validation plan

This ADR is **provisional until measured on the target TV** (see
[`DEVICE-PROBE.md`](DEVICE-PROBE.md)):

1. Confirm a WebView provider exists and report its version.
2. Confirm the provider renders a heavy streaming page and decodes 1080p in hardware.
3. Measure renderer RSS while idle and during playback.
4. Confirm `canPlayType('application/vnd.apple.mpegurl')` behaviour for HLS.
5. If the provider is missing or unusable → escalate to the GeckoView compat variant
   (ADR 0002) and re-plan the DRM story.
