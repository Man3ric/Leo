# Device probe — what we need to know about your TV

Leo is designed around a device profile. Right now that profile is a set of
assumptions; this document turns them into measurements.

**Everything here is read-only and harmless.** Nothing is flashed, rooted, or modified.

---

## 0. Getting `adb` onto the TV

Most Android TV boxes have no USB port exposed. Android 11 supports **Wireless
debugging**, which is the easiest path:

1. On the TV: **Settings → Device Preferences → About → Build** → press *Build number*
   7 times to unlock Developer options.
2. **Settings → Device Preferences → Developer options → Wireless debugging → On**.
3. **Pair device with pairing code** → note the IP, port and 6-digit code.
4. On your computer (same network):

```bash
adb pair <TV_IP>:<PAIR_PORT>     # paste the 6-digit code when prompted
adb connect <TV_IP>:<DEBUG_PORT> # the port shown on the "Wireless debugging" screen
adb devices                      # expect your TV listed as "device"
```

> If the TV is on a guest/isolated Wi-Fi network, wireless debugging will not be
> reachable. In that case, fall back to §5 (in-app Diagnostics + a photo of the screen).

---

## 1. Run the collector

Paste this whole block into a terminal with `adb` on the PATH. It writes one text
file, `tv-report.txt`, and prints it at the end.

```bash
#!/usr/bin/env bash
# tv-report.sh — collect a Leo device report. Read-only.
OUT="tv-report.txt"
: > "$OUT"

run() { echo "### $1" >> "$OUT"; shift; echo "\$ $*" >> "$OUT"; "$@" >> "$OUT" 2>&1; echo >> "$OUT"; }

{
  echo "===== LEO TV DEVICE REPORT ====="
  echo "collected: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo
} >> "$OUT"

# --- Identity, OS, build -------------------------------------------------
run "Device / build"  sh -c 'getprop | grep -E "^(\[ro\.product\.(model|manufacturer|brand|device|name|board)\]|ro\.build\.(version\.(release|sdk|incremental)|fingerprint|display\.id)|ro\.board\.platform|ro\.hardware|ro\.hardware\.egl|ro\.boot\.hardware)\]?"'
run "Build security patch" getprop ro.build.version.security_patch
run "Google Play Services?" sh -c 'pm list packages | grep -iE "com\.google\.android\.gms|com\.android\.vending" || echo "NONE FOUND"'

# --- Memory ---------------------------------------------------------------
run "Total RAM"        sh -c 'grep MemTotal /proc/meminfo; grep MemAvailable /proc/meminfo'
run "Free memory"      free -m
run "Low-RAM flag"     getprop ro.config.low_ram
run "Memory class"     sh -c 'dumpsys activity | grep -E "mTotalMem|mAvailMem|mLowRam" | head -5'
run "LMK config"       sh -c 'getprop | grep -iE "lmk|minfree" '

# --- SoC / CPU ------------------------------------------------------------
run "CPU cores"        sh -c 'grep -c ^processor /proc/cpuinfo; grep -m1 -E "Hardware|model name" /proc/cpuinfo; grep -m1 -E "Hardware|model name" /proc/cpuinfo'
run "BogoMIPS"         sh -c 'grep -m1 BogoMIPS /proc/cpuinfo'
run "GPU"              sh -c 'dumpsys SurfaceFlinger | grep -iE "GLES:|EGL|vendor" | head -5'

# --- Display --------------------------------------------------------------
run "Panel resolution" sh -c 'wm size; wm density'
run "Refresh rate"     sh -c 'dumpsys display | grep -iE "fps|refresh" | head -8'
run "HDMI/HDCP"        sh -c 'dumpsys display | grep -iE "hdcp|hdmi" | head -8'

# --- WebView provider (CRITICAL) -----------------------------------------
run "WebView packages" sh -c 'pm list packages | grep -iE "webview|chrome|chromium" || echo "NO WEBVIEW PACKAGE"'
run "Current WebView"  sh -c 'dumpsys webviewupdate || dumpsys webviewprovider || echo "no webviewupdate service"'
run "WebView version"  sh -c 'for p in $(pm list packages | grep -iE "webview" | cut -d: -f2); do echo "-- $p"; dumpsys package $p | grep -E "versionName|versionCode" | head -2; done'

# --- DRM ------------------------------------------------------------------
run "Widevine plugins" sh -c 'ls -l /vendor/etc/widevine* /system/etc/widevine* 2>/dev/null; getprop | grep -i widevine'
run "DRM service"      sh -c 'dumpsys media.drm 2>/dev/null | head -40 || echo "no media.drm dump"'

# --- Storage --------------------------------------------------------------
run "Storage"          sh -c 'df -h /data | tail -2'

# --- Thermal --------------------------------------------------------------
run "Thermal zones"    sh -c 'for z in /sys/class/thermal/thermal_zone*; do [ -e "$z/temp" ] && echo "$z $(cat $z/temp) $(cat $z/type 2>/dev/null)"; done' 

cat "$OUT"
echo "Wrote $OUT"
```

Then paste the contents of `tv-report.txt` back, or attach the file.

---

## 2. What we are looking for, and why

| Report line | What it decides |
|---|---|
| **Google Play Services? / Play Store?** | If GMS is present, a Chromium WebView provider exists and can be updated — the whole plan works. If absent, we must confirm the WebView package is a *pre-installed* AOSP build (risk R1/R2) and plan the degraded mode. |
| **WebView packages / version** | Which provider, how old. An old provider may lack MSE, EME or HLS support. |
| **MemTotal / MemAvailable** | Confirms the 2 GB assumption and how much is actually free when idle — the real budget for the browser. |
| **ro.config.low_ram**, `mLowRam` | Android's own "low RAM" flag. If the device is flagged low-RAM, Leo should default to the **Conservative** profile. |
| **CPU cores / Hardware / BogoMIPS** | SoC identity. Decides 1080p30 vs 1080p60, and whether software fallback must be disabled. |
| **GLES / GPU string** | Whether WebGL is even possible (we disable it by default anyway) and whether the GPU can scale 4K. |
| **Panel resolution / density** | Confirms the 4K panel claim and the effective CSS pixel size (density affects `devicePixelRatio` and our shim). |
| **Refresh rate** | If the panel is 60 Hz we target 1080p60; if 50 Hz, we target 50p to avoid judder. |
| **Widevine plugins / DRM service** | DRM viability. Confirms whether a Widevine CDM is present at all. |
| **Thermal zones** | Baseline temperatures and the throttle thresholds. Sets expectations for 2-hour playback. |

---

## 3. The part `adb` cannot see: decode capability

The decisive question — *can this SoC decode 1080p H.264 and HEVC in hardware, and at
what frame rate?* — is best answered by the app itself, because it needs
`MediaCodecList` and `MediaCodecInfo.CodecCapabilities`.

That is why **M0 ships a Diagnostics screen** with exactly this output:

```
DECODERS (hardware only)
  video/avc    1920x1080 @ 60fps   max-bitrate 12.0Mbps   [OMX.qcom.video.decoder.avc]
  video/hevc   1920x1080 @ 60fps   max-bitrate 12.0Mbps   [OMX.qcom.video.decoder.hevc]
  video/x-vnd.on2.vp9   1920x1080 @ 60fps
  video/av01   unsupported
AUDIO
  aac, ac3, eac3, opus, ac4        (Dolby Digital Plus: YES/NO)

WIDEVINE
  security level : L1   (hardware-protected → full HD possible)
  hdcp level     : 2.2  (HDCP 2.2 required for 4K)

DISPLAY
  panel      : 3840x2160 @ 60.0Hz
  density    : 320dpi  (devicePixelRatio 2.0)
  renderer   : OpenGL ES 3.2 (Adreno 306)

MEMORY
  total      : 1954 MB
  available  :  820 MB
  lowRam flag: false

WEBVIEW
  provider   : com.google.android.webview  122.0.6261.119
  MSE        : supported
  EME        : supported (Widevine)
  HLS        : canPlayType("application/vnd.apple.mpegurl") = "probably"
```

We do not need all of this before writing code — but we need it before **M2**
(playback) and **M3** (lightness) can be tuned, and before we can promise "Full HD".

---

## 4. Playback check by hand (no code needed)

On the TV, using the stock browser or any app that plays video, play a known 1080p
stream and check, with the TV's own tools or by feel:

- Does it stutter or drop to a lower quality after a few minutes? → thermal/redecode risk
- Does the picture fill the panel correctly (no letterboxing/aspect issues)?
- Does audio play in sync?
- Do DRM sites refuse, or play only at 480p/720p? → L3 device, or a service-side cap

---

## 5. If there is no `adb` at all

1. We ship the **Diagnostics screen** in M0 — it prints everything in §3 on the TV.
2. Take a photo of that screen (or screenshot it with the remote's screenshot
   function, many Android TVs have one).
3. Send us the photo.

That is enough to proceed. `adb` is only a convenience.

---

## 6. What we need from you (not from the device)

1. **Does the TV have the Play Store?** (look for it in the app row)
2. **Do you need Netflix / Prime Video / Disney+ to work**, or is free/ad-supported
   streaming (YouTube, Twitch, Pluto, etc.) the real requirement?
3. **Is the TV yours to modify?** (installing apps, enabling developer options)
4. **Is 4K output actually wanted?** We plan to cap at the decoder's real ceiling —
   confirm you are happy with a rock-solid 1080p over a stuttering 4K attempt.
