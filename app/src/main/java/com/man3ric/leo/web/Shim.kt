package com.man3ric.leo.web

/**
 * The capability shim: a tiny script that tells a streaming site what kind of
 * device it is talking to.
 *
 * Why this exists: sites pick an adaptive-bitrate ladder from what the client
 * reports. A 4K panel makes them offer 4K renditions, which a 1080p-class
 * decoder cannot play — the symptom is buffering, dropped frames, and a hot
 * SoC. Reporting ourselves as a 1080p, 2-core, 2 GB device makes them serve
 * the rendition we can actually sustain.
 *
 * Honest limitation: EME services gate their maximum resolution on the
 * device's Widevine security level and certification, not on anything we can
 * report here. Those we cannot negotiate.
 */
object Shim {

    /**
     * @param deviceMemoryGb  value reported as `navigator.deviceMemory` (1, 2, 4 or 8)
     * @param hardwareConcurrency value reported as `navigator.hardwareConcurrency`
     * @param screenWidth reported screen width in CSS pixels
     * @param screenHeight reported screen height in CSS pixels
     */
    fun script(
        deviceMemoryGb: Int,
        hardwareConcurrency: Int,
        screenWidth: Int,
        screenHeight: Int,
        devicePixelRatio: Int = 1,
    ): String = """
(function () {
  function set(obj, prop, value) {
    try {
      Object.defineProperty(obj, prop, {
        get: function () { return value; },
        configurable: true
      });
    } catch (e) {}
  }
  try {
    var navProto = Object.getPrototypeOf(navigator);
    set(navProto, 'deviceMemory', $deviceMemoryGb);
    set(navProto, 'hardwareConcurrency', $hardwareConcurrency);
    set(navProto, 'maxTouchPoints', 0);
    var screenProto = Object.getPrototypeOf(screen);
    set(screenProto, 'width', $screenWidth);
    set(screenProto, 'height', $screenHeight);
    var winProto = Object.getPrototypeOf(window);
    set(winProto, 'devicePixelRatio', $devicePixelRatio);
    set(window, 'devicePixelRatio', $devicePixelRatio);
  } catch (e) {}
})();
""".trimIndent()
}
