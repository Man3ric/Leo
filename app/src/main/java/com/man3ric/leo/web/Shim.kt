package com.man3ric.leo.web

/**
 * The capability shim: a tiny script that tells a streaming site what kind of
 * device it is talking to, and tops up the JavaScript builtins a modern site
 * expects but an old WebView provider (83, say) does not have yet.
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
  // Compatibility polyfills, installed only where the engine lacks them.
  // Written in plain ES5 on purpose: the whole point is that they must run
  // on the engines that need them (WebView 83 and older). The headline case
  // is String.prototype.replaceAll (Chrome 85): Svelte calls it while
  // rendering its first fragment, so on an 83 engine the whole app dies on
  // load and the user sees a blank page — which is how this shim came to
  // exist. Each polyfill is a fallback, not a full implementation; where a
  // native exists it is left untouched.
  function def(obj, name, fn) {
    try {
      Object.defineProperty(obj, name, {
        value: fn, writable: true, configurable: true, enumerable: false
      });
    } catch (e) {}
  }
  try {
    if (!String.prototype.replaceAll) {
      def(String.prototype, 'replaceAll', function (search, replacement) {
        var s = String(this);
        if (search instanceof RegExp) {
          if (!search.global) throw new TypeError('replaceAll must be called with a global RegExp');
          return s.replace(search, replacement);
        }
        return s.split(search).join(replacement);
      });
    }
    function atImpl(index) {
      var len = this.length >>> 0;
      var n = Number(index) || 0;
      if (n < 0) n = len + n;
      if (n < 0 || n >= len) return undefined;
      return this[n];
    }
    if (!Array.prototype.at) def(Array.prototype, 'at', atImpl);
    if (!String.prototype.at) def(String.prototype, 'at', atImpl);
    try {
      var taProto = Object.getPrototypeOf(Uint8Array.prototype);
      if (taProto && !taProto.at) def(taProto, 'at', atImpl);
    } catch (e) {}
    if (typeof Promise !== 'undefined' && !Promise.any) {
      def(Promise, 'any', function (iterable) {
        return new Promise(function (resolve, reject) {
          var items = [];
          try {
            for (var it of iterable) items.push(it);
          } catch (err) { reject(err); return; }
          if (!items.length) {
            var empty = new Error('All promises were rejected');
            empty.name = 'AggregateError'; empty.errors = [];
            reject(empty); return;
          }
          var remaining = items.length;
          var errors = new Array(items.length);
          items.forEach(function (item, idx) {
            Promise.resolve(item).then(resolve, function (reason) {
              errors[idx] = reason;
              if (--remaining === 0) {
                var agg = new Error('All promises were rejected');
                agg.name = 'AggregateError'; agg.errors = errors;
                reject(agg);
              }
            });
          });
        });
      });
    }
    if (typeof Promise !== 'undefined' && !Promise.allSettled) {
      def(Promise, 'allSettled', function (iterable) {
        return Promise.all(Array.from(iterable, function (p) {
          return Promise.resolve(p).then(
            function (value) { return { status: 'fulfilled', value: value }; },
            function (reason) { return { status: 'rejected', reason: reason }; }
          );
        }));
      });
    }
    if (typeof Object.hasOwn === 'undefined') {
      def(Object, 'hasOwn', function (obj, prop) {
        return Object.prototype.hasOwnProperty.call(obj, prop);
      });
    }
    if (typeof structuredClone === 'undefined') {
      def(window, 'structuredClone', function (value) {
        if (value === undefined) return undefined;
        try {
          return JSON.parse(JSON.stringify(value));
        } catch (e) {
          throw new Error('structuredClone: value cannot be cloned on this engine');
        }
      });
    }
    if (window.crypto && !window.crypto.randomUUID && window.crypto.getRandomValues) {
      def(window.crypto, 'randomUUID', function () {
        var b = new Uint8Array(16);
        window.crypto.getRandomValues(b);
        b[6] = (b[6] & 0x0f) | 0x40;
        b[8] = (b[8] & 0x3f) | 0x80;
        var hex = [];
        for (var i = 0; i < 16; i++) {
          hex.push(('0' + b[i].toString(16)).slice(-2));
        }
        return hex.slice(0, 4).join('-') + '-' + hex.slice(4, 6).join('-') + '-' +
          hex.slice(6, 8).join('-') + '-' + hex.slice(8, 10).join('-') + '-' +
          hex.slice(10, 16).join('-');
      });
    }
    if (typeof AbortSignal !== 'undefined' && !AbortSignal.abort) {
      def(AbortSignal, 'abort', function () {
        var c = new AbortController();
        c.abort();
        return c.signal;
      });
    }
    if (typeof AbortSignal !== 'undefined' && !AbortSignal.timeout) {
      def(AbortSignal, 'timeout', function (ms) {
        var c = new AbortController();
        setTimeout(function () { c.abort(); }, ms);
        return c.signal;
      });
    }
    if (typeof Blob !== 'undefined' && !Blob.prototype.text) {
      def(Blob.prototype, 'text', function () {
        var self = this;
        return new Promise(function (resolve, reject) {
          var r = new FileReader();
          r.onload = function () { resolve(r.result); };
          r.onerror = function () { reject(r.error); };
          r.readAsText(self);
        });
      });
    }
    if (typeof Blob !== 'undefined' && !Blob.prototype.arrayBuffer) {
      def(Blob.prototype, 'arrayBuffer', function () {
        var self = this;
        return new Promise(function (resolve, reject) {
          var r = new FileReader();
          r.onload = function () { resolve(r.result); };
          r.onerror = function () { reject(r.error); };
          r.readAsArrayBuffer(self);
        });
      });
    }
    if (!Array.prototype.findLast) {
      def(Array.prototype, 'findLast', function (pred) {
        if (typeof pred !== 'function') throw new TypeError('findLast: callback required');
        for (var i = this.length - 1; i >= 0; i--) {
          if (pred.call(this, this[i], i, this)) return this[i];
        }
        return undefined;
      });
    }
    if (!Array.prototype.findLastIndex) {
      def(Array.prototype, 'findLastIndex', function (pred) {
        if (typeof pred !== 'function') throw new TypeError('findLastIndex: callback required');
        for (var i = this.length - 1; i >= 0; i--) {
          if (pred.call(this, this[i], i, this)) return i;
        }
        return -1;
      });
    }
    if (typeof Element !== 'undefined' && !Element.prototype.replaceChildren) {
      def(Element.prototype, 'replaceChildren', function () {
        while (this.firstChild) this.removeChild(this.firstChild);
        for (var i = 0; i < arguments.length; i++) {
          var node = arguments[i];
          if (typeof node === 'string') this.insertAdjacentHTML('beforeend', node);
          else this.appendChild(node);
        }
      });
    }
    if (typeof URL !== 'undefined' && !URL.canParse) {
      def(URL, 'canParse', function (input, base) {
        try {
          if (base !== undefined) new URL(input, base); else new URL(input);
          return true;
        } catch (e) { return false; }
      });
    }
  } catch (e) {}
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

    /**
     * Drops every CSS animation and transition to (near) zero duration.
     *
     * This is the standard reduced-motion stylesheet, applied as a
     * document-start script. On a weak TV GPU the saving is real: sliding
     * carousels, parallax heroes and page-wide transitions are the first
     * thing to make scrolling stutter. Elements keep their end state, so
     * nothing disappears — it just stops moving.
     */
    fun reducedMotionScript(): String = """
(function () {
  if (window.__leoMotion) return;
  window.__leoMotion = true;
  try {
    var s = document.createElement('style');
    s.textContent = '*,*::before,*::after{animation-duration:0.01ms !important;animation-iteration-count:1 !important;transition-duration:0.01ms !important;scroll-behavior:auto !important;}';
    (document.head || document.documentElement).appendChild(s);
  } catch (e) {}
})();
""".trimIndent()
}
