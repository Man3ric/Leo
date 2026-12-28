package com.man3ric.leo.web

/**
 * D-pad spatial navigation for web pages.
 *
 * A WebView gives a remote almost nothing: arrow keys scroll the page, and
 * that is the end of it. Nested sideways rows (the movie carousels every
 * streaming site has) cannot be reached at all without a mouse cursor —
 * which on a TV remote is slow and miserable.
 *
 * This script is the fix, injected at document start: on an arrow key it
 * finds the best interactive element in that direction (a poster, link,
 * button), focuses it, outlines it, and scrolls it into view — which is
 * what drags a sideways row along. When nothing interactive lies that way,
 * it scrolls the nearest container that can scroll. ENTER/OK activates the
 * highlighted element. Text fields are left alone (the caret keys work
 * natively there), and so is a focused <video> element (sites use the
 * arrows to seek).
 *
 * Written in ES5 on purpose, like the rest of the shim: the engines that
 * need it most are the old ones. No template literals, no `$` (this string
 * is a Kotlin raw string, so `$` would interpolate).
 */
object DpadNav {

    /** Leo's accent, used when the caller passes something unusable. */
    const val FALLBACK_ACCENT = "#4ADE80"

    private val HEX_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

    /**
     * The script, with [accentHex] as the focus-ring colour. Anything that
     * is not a plain #RRGGBB colour is replaced with [FALLBACK_ACCENT], so a
     * bad resource can never break out of the CSS string.
     */
    fun script(accentHex: String): String {
        val trimmed = accentHex.trim()
        val safe = if (HEX_COLOR.matches(trimmed)) trimmed.uppercase() else FALLBACK_ACCENT
        return SCRIPT.replace("__LEO_ACCENT__", safe)
    }

    private val SCRIPT = """
(function () {
  if (window.__leoDpad) return;
  window.__leoDpad = true;
  var FOCUS_CLASS = '__leoFocus';
  try {
    var style = document.createElement('style');
    style.textContent = '.__leoFocus{outline:3px solid __LEO_ACCENT__ !important;outline-offset:2px !important;}';
    (document.head || document.documentElement).appendChild(style);
  } catch (e) {}
  var current = null;

  function isEditable(el) {
    if (!el || !el.tagName) return false;
    if (el.isContentEditable) return true;
    var t = el.tagName;
    return t === 'INPUT' || t === 'TEXTAREA' || t === 'SELECT';
  }

  function mark(el) {
    if (current && current !== el) {
      try { current.classList.remove(FOCUS_CLASS); } catch (e) {}
    }
    current = el;
    if (el) {
      try { el.classList.add(FOCUS_CLASS); } catch (e) {}
    }
  }

  function usableRect(el) {
    var r = el.getBoundingClientRect();
    if (!r || (r.width === 0 && r.height === 0)) return null;
    var s = null;
    try { s = window.getComputedStyle(el); } catch (e) { return null; }
    if (!s || s.display === 'none' || s.visibility === 'hidden' || s.opacity === '0') return null;
    return r;
  }

  function candidates() {
    var sel = 'a[href],button,input,select,textarea,[tabindex],[role="button"],[role="link"],[contenteditable="true"],[onclick]';
    var list = document.querySelectorAll(sel);
    var out = [];
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el.disabled) continue;
      var tag = el.tagName;
      if (tag === 'INPUT' && (el.type || '').toLowerCase() === 'hidden') continue;
      if (el.getAttribute && el.getAttribute('tabindex') === '-1' && !el.__leoMarked) {
        var interactive = tag === 'A' || tag === 'BUTTON' ||
          (el.getAttribute('role') === 'button') || el.getAttribute('onclick') !== null;
        if (!interactive) continue;
      }
      if (!usableRect(el)) continue;
      out.push(el);
    }
    return out;
  }

  function centerOf(r) {
    return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }

  function findInDirection(dx, dy) {
    var anchorEl = (current && document.contains(current)) ? current : null;
    var anchorRect;
    if (anchorEl) {
      anchorRect = anchorEl.getBoundingClientRect();
    } else {
      anchorRect = {
        left: 0, top: 0, width: window.innerWidth, height: window.innerHeight
      };
    }
    var a = centerOf(anchorRect);
    var best = null;
    var bestScore = Infinity;
    var list = candidates();
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el === anchorEl) continue;
      var c = centerOf(el.getBoundingClientRect());
      var primary = 0;
      var perp = 0;
      if (dx !== 0) {
        primary = (c.x - a.x) * dx;
        perp = Math.abs(c.y - a.y);
      } else {
        primary = (c.y - a.y) * dy;
        perp = Math.abs(c.x - a.x);
      }
      if (primary <= 2) continue;
      var score = primary * 8 + perp * 3;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }
    return best;
  }

  function focusElement(el, dx) {
    if (el.getAttribute && el.getAttribute('tabindex') === null) {
      el.setAttribute('tabindex', '-1');
      el.__leoMarked = true;
    }
    mark(el);
    try { el.focus({ preventScroll: true }); } catch (e) {
      try { el.focus(); } catch (e2) {}
    }
    try {
      el.scrollIntoView({
        block: 'nearest',
        inline: dx !== 0 ? 'center' : 'nearest',
        behavior: 'auto'
      });
    } catch (e) {
      try { el.scrollIntoView(false); } catch (e2) {}
    }
  }

  function tryScroll(node, dx, dy) {
    try {
      var maxL = (node.scrollWidth || 0) - (node.clientWidth || 0);
      var maxT = (node.scrollHeight || 0) - (node.clientHeight || 0);
      if (dx !== 0) {
        if (maxL < 1) return false;
        var sl = node.scrollLeft || 0;
        var stepX = dx * Math.max(160, (node.clientWidth || window.innerWidth) * 0.8);
        var nx = Math.max(0, Math.min(maxL, sl + stepX));
        if (nx === sl) return false;
        node.scrollLeft = nx;
        return true;
      }
      if (maxT < 1) return false;
      var st = node.scrollTop || 0;
      var stepY = dy * Math.max(160, (node.clientHeight || window.innerHeight) * 0.8);
      var ny = Math.max(0, Math.min(maxT, st + stepY));
      if (ny === st) return false;
      node.scrollTop = ny;
      return true;
    } catch (e) {
      return false;
    }
  }

  function scrollStep(from, dx, dy) {
    var node = from;
    while (node && node.nodeType === 1) {
      if (tryScroll(node, dx, dy)) return true;
      node = node.parentElement;
    }
    var root = document.scrollingElement || document.documentElement;
    return !!(root && tryScroll(root, dx, dy));
  }

  function directionOf(e) {
    if (e.key === 'ArrowRight' || e.keyCode === 39) return { x: 1, y: 0 };
    if (e.key === 'ArrowLeft' || e.keyCode === 37) return { x: -1, y: 0 };
    if (e.key === 'ArrowDown' || e.keyCode === 40) return { x: 0, y: 1 };
    if (e.key === 'ArrowUp' || e.keyCode === 38) return { x: 0, y: -1 };
    return null;
  }

  function nativeActivation(el) {
    if (!el || !el.tagName) return false;
    var t = el.tagName;
    if (t === 'A' || t === 'BUTTON' || t === 'SUMMARY') return true;
    if (t === 'INPUT') {
      var ty = (el.type || '').toLowerCase();
      return ty === 'button' || ty === 'submit' || ty === 'reset' ||
        ty === 'checkbox' || ty === 'radio' || ty === 'image';
    }
    return false;
  }

  document.addEventListener('keydown', function (e) {
    var target = e.target;
    if (isEditable(target)) return;
    if (target && target.tagName === 'VIDEO') return;
    var dir = directionOf(e);
    if (dir) {
      var el = findInDirection(dir.x, dir.y);
      if (el) {
        focusElement(el, dir.x);
        e.preventDefault();
        e.stopPropagation();
        return;
      }
      var from = (current && document.contains(current)) ? current : document.body;
      if (from && scrollStep(from, dir.x, dir.y)) {
        e.preventDefault();
        e.stopPropagation();
      }
      return;
    }
    if (e.key === 'Enter' || e.keyCode === 13) {
      if (current && document.contains(current) &&
          !nativeActivation(current) && !isEditable(current)) {
        try { current.click(); } catch (err) {}
        e.preventDefault();
        e.stopPropagation();
      }
    }
  }, true);

  document.addEventListener('focusin', function (e) {
    if (e.target && e.target !== document.body) mark(e.target);
  }, true);

  function clearMark() { mark(null); }
  document.addEventListener('mousedown', clearMark, true);
  document.addEventListener('touchstart', clearMark, true);
})();
""".trimIndent()
}
