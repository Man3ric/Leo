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
| **APK budget** | ≤ 8 MB universal, no native libs, no ABI splits |
| **Status** | Planning — see [`docs/PLAN.md`](docs/PLAN.md) |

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
| [`docs/PLAN.md`](docs/PLAN.md) | The master plan: architecture, budgets, milestones, risks |
| [`docs/adr/0001-html-engine.md`](docs/adr/0001-html-engine.md) | Why WebView, and why not GeckoView or a custom engine |
| [`docs/DEVICE-PROBE.md`](docs/DEVICE-PROBE.md) | How to collect the facts we still need from your TV |

## License

Apache License 2.0 — see [LICENSE](LICENSE).
