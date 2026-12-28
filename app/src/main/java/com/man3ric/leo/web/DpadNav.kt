package com.man3ric.leo.web

/**
 * D-pad spatial navigation for web pages.
 *
 * A WebView gives a remote almost nothing: arrow keys scroll the page, and
 * that is the end of it. Nested sideways rows (the movie carousels every
 * streaming site has) cannot be reached at all without a mouse cursor —
 * which on a TV remote is slow and miserable.
 *
 * This script is the fix, injected at document start. On an arrow key it
 * looks for the next interactive element in that direction and moves Leo's
 * focus ring onto it, scrolling it into view — which is what drags a
 * sideways row along. ENTER/OK activates the highlighted element. Text
 * fields are left alone (the caret keys work natively there), and so is a
 * focused <video> element (sites use the arrows to seek).
 *
 * The search is deliberately **tiered**, because the naive version (nearest
 * centre in the pressed direction) is chaos on a real homepage: pressing
 * RIGHT on the last visible poster jumps diagonally to whatever sits
 * below-right, pressing LEFT can land on the site logo, and the fixed
 * header steals highlights from the movies under it. The tiers are:
 *
 * 1. **Same band** — for LEFT/RIGHT, elements whose vertical span overlaps
 *    the current element's (i.e. the same movie row). The next poster wins
 *    even if it is scrolled off-screen, because the ring then pulls it in.
 * 2. **Scroll, then look again** — if nothing in the band lies that way,
 *    scroll the nearest container that can scroll that way (a virtualised
 *    carousel renders its next posters on scroll) and search the band once
 *    more.
 * 3. **Any direction** — the nearest remaining element that way (the next
 *    row, the header). Only now may focus leave the row.
 * 4. **Scroll** — if nothing is focusable that way at all, scroll the
 *    page/container the plain way.
 *
 * Distances are edge-to-edge along the pressed axis with a strict
 * centre-line test, so LEFT can never land on something to the right.
 * When nothing is highlighted yet, the anchor is a virtual point at the
 * viewport edge the user is pressing *from* (e.g. top-centre for DOWN),
 * which makes the first press land on the first logical element instead
 * of whatever happens to sit at screen centre.
 *
 * Every arrow/OK press also synthesises a mousemove at screen centre:
 * web players wake their controls on mousemove, and a remote produces
 * none — without this, fullscreen playback shows controls never.
 *
 * Written in ES5 on purpose, like the rest of the shim: the engines that
 * need it most are the old ones. No template literals, and no dollar
 * signs anywhere in the script (Kotlin raw strings interpolate them).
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
  var CANDIDATE_SEL = 'a[href],button,input,select,textarea,[tabindex],[role="button"],[role="link"],[contenteditable="true"],[onclick]';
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

  function styleOk(el) {
    var s = null;
    try { s = window.getComputedStyle(el); } catch (e) { return false; }
    return !!s && s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
  }

  function usableRect(el) {
    var r = el.getBoundingClientRect();
    if (!r || (r.width === 0 && r.height === 0)) return null;
    return styleOk(el) ? r : null;
  }

  function candidates() {
    var list = document.querySelectorAll(CANDIDATE_SEL);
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
      var r = el.getBoundingClientRect();
      if (!r || (r.width === 0 && r.height === 0)) continue;
      out.push(el);
    }
    return out;
  }

  function centerOf(r) {
    return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }

  function overlapOf(a1, a2, b1, b2) {
    return Math.min(a2, b2) - Math.max(a1, b1);
  }

  function resolveAnchor() {
    var ae = document.activeElement;
    if (ae && ae !== document.body && ae !== document.documentElement && ae.tagName) {
      var ours = false;
      try { ours = !!(ae.classList && ae.classList.contains(FOCUS_CLASS)); } catch (e) {}
      if (ours || ae.__leoMarked) return ae;
      try {
        if (ae.matches && ae.matches(CANDIDATE_SEL) && usableRect(ae)) return ae;
      } catch (e) {}
    }
    if (current && document.contains(current) && usableRect(current)) return current;
    return null;
  }

  function virtualAnchor(dx, dy) {
    var w = window.innerWidth, h = window.innerHeight;
    if (dx > 0) return { left: 0, top: h / 2 - 1, right: 1, bottom: h / 2 + 1, width: 1, height: 2 };
    if (dx < 0) return { left: w - 1, top: h / 2 - 1, right: w, bottom: h / 2 + 1, width: 1, height: 2 };
    if (dy > 0) return { left: w / 2 - 1, top: 0, right: w / 2 + 1, bottom: 1, width: 2, height: 1 };
    return { left: w / 2 - 1, top: h - 1, right: w / 2 + 1, bottom: h, width: 2, height: 1 };
  }

  function findBest(anchorRect, dx, dy, bandRequired) {
    var a = centerOf(anchorRect);
    var best = null;
    var bestScore = Infinity;
    var list = candidates();
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      var r = el.getBoundingClientRect();
      var c = centerOf(r);
      var primaryCenter = dx !== 0 ? (c.x - a.x) * dx : (c.y - a.y) * dy;
      if (primaryCenter <= 2) continue;
      var ov = dx !== 0
        ? overlapOf(anchorRect.top, anchorRect.bottom, r.top, r.bottom)
        : overlapOf(anchorRect.left, anchorRect.right, r.left, r.right);
      if (bandRequired && ov <= 0) continue;
      if (!styleOk(el)) continue;
      var gap;
      if (dx > 0) gap = r.left - anchorRect.right;
      else if (dx < 0) gap = anchorRect.left - r.right;
      else if (dy > 0) gap = r.top - anchorRect.bottom;
      else gap = anchorRect.top - r.bottom;
      if (gap < 0) gap = 0;
      var perp = dx !== 0 ? Math.abs(c.y - a.y) : Math.abs(c.x - a.x);
      var score = gap * 10 + perp * 3;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }
    return best;
  }

  function findInDirection(dx, dy) {
    var anchorEl = resolveAnchor();
    var anchorRect = anchorEl ? anchorEl.getBoundingClientRect() : virtualAnchor(dx, dy);
    var hit = findBest(anchorRect, dx, dy, true);
    if (hit) return hit;
    var from = anchorEl || document.body;
    if (from && scrollContainerStep(from, dx, dy)) {
      if (anchorEl && document.contains(anchorEl)) {
        anchorRect = anchorEl.getBoundingClientRect();
      }
      hit = findBest(anchorRect, dx, dy, true);
      if (hit) return hit;
    }
    return findBest(anchorRect, dx, dy, false);
  }

  function focusElement(el) {
    if (el.getAttribute && el.getAttribute('tabindex') === null) {
      el.setAttribute('tabindex', '-1');
      el.__leoMarked = true;
    }
    mark(el);
    try { el.focus({ preventScroll: true }); } catch (e) {
      try { el.focus(); } catch (e2) {}
    }
    try {
      el.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'auto' });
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

  function scrollContainerStep(from, dx, dy) {
    var node = from ? from.parentElement : null;
    while (node && node !== document.body && node !== document.documentElement) {
      if (tryScroll(node, dx, dy)) return true;
      node = node.parentElement;
    }
    return false;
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

  // Web players hide their controls after a short idle; a real mouse
  // moving resets that timer, so every D-pad press pretends to move one.
  // The events must be targeted at the element under the point: an event
  // dispatched on document propagates to window, never down into the
  // player element that is actually listening. Centre covers players
  // listening on the video/wrapper; the bottom strip covers players
  // listening on the control bar itself (where the servers icon lives).
  // A keep-awake interval re-emits while the user is active, because
  // walking a row of server buttons takes longer than the hide timer.
  var wakeTimer = null;
  var lastWakeAt = 0;
  var wakeFlip = 1;

  function emitWakeAt(x, y) {
    var targets = [];
    var el = null;
    try { el = document.elementFromPoint(x, y); } catch (e) {}
    if (el) targets.push(el);
    if (document.body) targets.push(document.body);
    for (var i = 0; i < targets.length; i++) {
      var tgt = targets[i];
      try {
        tgt.dispatchEvent(new MouseEvent('mousemove', {
          bubbles: true, cancelable: true, clientX: x, clientY: y
        }));
      } catch (e) {}
      try {
        tgt.dispatchEvent(new PointerEvent('pointermove', {
          bubbles: true, cancelable: true, clientX: x, clientY: y
        }));
      } catch (e) {}
      try {
        tgt.dispatchEvent(new MouseEvent('mouseover', {
          bubbles: true, cancelable: true, clientX: x, clientY: y
        }));
      } catch (e) {}
    }
  }

  function emitWake() {
    wakeFlip = -wakeFlip;
    var w = window.innerWidth, h = window.innerHeight;
    emitWakeAt(Math.round(w / 2) + wakeFlip * 3, Math.round(h / 2) + wakeFlip * 2);
    emitWakeAt(Math.round(w / 2), Math.max(0, h - 48));
  }

  function wakeControls() {
    lastWakeAt = Date.now();
    emitWake();
    if (!wakeTimer) {
      wakeTimer = setInterval(function () {
        if (Date.now() - lastWakeAt > 20000) {
          clearInterval(wakeTimer);
          wakeTimer = null;
          return;
        }
        emitWake();
      }, 700);
    }
  }

  document.addEventListener('keydown', function (e) {
    var target = e.target;
    if (isEditable(target)) return;
    // The remote-drag helper (when enabled) owns the keys while a row
    // is picked up: arrows move the row, they must not move focus.
    if (window.__leoDragActive) return;
    wakeControls();
    if (target && target.tagName === 'VIDEO') return;
    var dir = directionOf(e);
    if (dir) {
      var el = findInDirection(dir.x, dir.y);
      if (el) {
        focusElement(el);
        e.preventDefault();
        e.stopPropagation();
        return;
      }
      var from = current && document.contains(current) ? current : document.body;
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
