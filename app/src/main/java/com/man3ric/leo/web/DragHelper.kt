package com.man3ric.leo.web

/**
 * Remote-friendly drag for web lists, injected only when the user turns
 * "Remote drag for lists" on in Settings (default off).
 *
 * Sites like Cinejoy reorder their server list by dragging rows to a new
 * position and persisting the order — impossible with a remote, which
 * cannot hold OK and press UP at the same time. This helper translates
 * the remote's sequential keys into that drag:
 *
 * - Focus a row's drag handle (on Cinejoy the small handle button at the
 *   left of each server row is the focusable part). Handle recognition
 *   is deliberately broad — a `draggable` attribute, a grab/move cursor,
 *   drag-word classes or icon fonts (drag, handle, grip, move,
 *   reorder…), an aria-label mentioning drag, data attributes — with
 *   strong signals (anything but the cursor) on descendants preferred
 *   over a weak cursor match on the row itself, so the pointer lands
 *   on the actual handle button. Strict enough that movie posters and
 *   ordinary links are never mistaken for rows.
 * - OK picks the row up; UP/DOWN (or LEFT/RIGHT) drags it one slot at a
 *   time via synthesised pointer/touch/mouse events in native order,
 *   retargeted at whatever is under the pointer like a real drag (or
 *   HTML5 drag events for natively draggable rows), which is what
 *   sortable-list libraries listen for; OK again drops it and the
 *   site saves the new order.
 *
 * It registers on document capture BEFORE [DpadNav] (see pageScript's
 * ordering) and consumes only the keys it acts on. While a row is
 * picked up, `window.__leoDragActive` tells DpadNav to stand down, so
 * arrows move the row instead of the focus ring. BACK drops via
 * window.__leoDropDrag (the activity asks, since BACK never reaches
 * page JS), and a watchdog drops a drag whose row vanished or sat
 * idle — the remote can never be trapped. With the setting off
 * this script is never injected and navigation is exactly as before.
 *
 * Written in ES5 like the rest of the injected scripts, and with no
 * dollar signs anywhere (Kotlin raw strings interpolate them).
 */
object DragHelper {

    /** The helper script; see the class doc for how it behaves. */
    fun script(): String = SCRIPT

    private val SCRIPT = """
(function () {
  if (window.__leoDragHelper) return;
  window.__leoDragHelper = true;
  var picked = null;
  var pickedHandle = null;
  var pickedOutline = null;
  var pickedOffset = '';
  var hinted = null;
  var hintedOutline = null;
  var hintEl = null;
  var hintTimer = null;
  var lastDragKeyAt = 0;

  function classText(el) {
    try {
      var c = el.className;
      if (c && c.baseVal !== undefined) return '' + c.baseVal;
      return '' + (c || '');
    } catch (e) { return ''; }
  }

  function saveOutline(el) {
    var saved = { v: '', p: '' };
    try {
      saved.v = el.style.getPropertyValue('outline') || '';
      saved.p = el.style.getPropertyPriority('outline') || '';
    } catch (e) {}
    return saved;
  }

  function restoreOutline(el, saved) {
    if (!el || !saved) return;
    try {
      if (saved.v) el.style.setProperty('outline', saved.v, saved.p);
      else el.style.removeProperty('outline');
    } catch (e) {}
  }

  function tokenHit(el) {
    var padded = ' ' + (classText(el) + ' ' + (el.id || '')).toLowerCase()
      .split(/[\s_-]+/).join(' ') + ' ';
    return padded.indexOf(' drag ') >= 0 || padded.indexOf(' handle ') >= 0 ||
      padded.indexOf(' grip ') >= 0 || padded.indexOf(' sortable ') >= 0 ||
      padded.indexOf(' move ') >= 0 || padded.indexOf(' reorder ') >= 0 ||
      padded.indexOf(' draggable ') >= 0;
  }

  // Strong signals: anything that says "I am for dragging" outright.
  function strongDraggable(el) {
    if (!el || el.nodeType !== 1) return false;
    try {
      if (el.getAttribute) {
        if (el.getAttribute('draggable') === 'true') return true;
        if (el.getAttribute('aria-grabbed') === 'true') return true;
        var label = ((el.getAttribute('aria-label') || '') + ' ' +
          (el.getAttribute('title') || '')).toLowerCase();
        if (label.indexOf('drag') >= 0 || label.indexOf('reorder') >= 0) {
          return true;
        }
        var attrs = el.attributes;
        if (attrs) {
          for (var a = 0; a < attrs.length; a++) {
            if (attrs[a].name.toLowerCase().indexOf('drag') >= 0) return true;
          }
        }
      }
    } catch (e) {}
    return tokenHit(el);
  }

  // Weak signal: the pointer style of a drag affordance.
  function weakDraggable(el) {
    if (!el || el.nodeType !== 1) return false;
    try {
      var cs = window.getComputedStyle(el);
      return !!cs && (cs.cursor === 'grab' || cs.cursor === 'grabbing' ||
        cs.cursor === 'move');
    } catch (e) { return false; }
  }

  function findHandleIn(root) {
    if (!root || root.nodeType !== 1) return null;
    var kids = [];
    try { kids = root.querySelectorAll('*'); } catch (e) { kids = []; }
    var lim = Math.min(kids.length, 60);
    var i;
    // Strong on the element itself first (the focused handle button),
    // then strong on descendants (the icon inside it, or the handle
    // button inside a row) — so the pointer lands on the real handle,
    // not merely on a row that happens to carry a grab cursor.
    if (strongDraggable(root)) return root;
    for (i = 0; i < lim; i++) {
      if (strongDraggable(kids[i])) return kids[i];
    }
    if (weakDraggable(root)) return root;
    for (i = 0; i < lim; i++) {
      if (weakDraggable(kids[i])) return kids[i];
    }
    return null;
  }

  function looksLikeRow(el) {
    var p = el.parentElement;
    if (!p || !p.children) return false;
    var sameTag = 0;
    var sameClass = 0;
    var mine = classText(el);
    for (var i = 0; i < p.children.length; i++) {
      var c = p.children[i];
      if (c.tagName === el.tagName) {
        sameTag++;
        if (classText(c) === mine) sameClass++;
      }
    }
    return sameTag >= 2 && (sameClass >= 2 || el.tagName === 'LI');
  }

  function resolveItem(handle) {
    var n = handle;
    for (var i = 0; i < 5 && n && n.nodeType === 1; i++) {
      if (n.tagName === 'BODY' || n.tagName === 'HTML') break;
      if (looksLikeRow(n)) return n;
      n = n.parentElement;
    }
    var p = handle.parentElement;
    if (p && p.children && p.children.length >= 2 &&
        p.tagName !== 'UL' && p.tagName !== 'OL') return p;
    return handle;
  }

  // Width of the VISIBLE text on an element, in px. Icon-only
  // handles measure ~0 (SVG) or one glyph (~16px, icon font);
  // visually-hidden labels (sr-only spans, 1px boxes) are skipped
  // because their parent is a 1px box; real words measure far more.
  // (The earlier textContent-length check failed on exactly those
  // hidden labels.)
  function visibleTextWidth(el) {
    var total = 0;
    try {
      var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, null);
      var node = null;
      while ((node = walker.nextNode())) {
        var parent = node.parentElement;
        if (!parent) continue;
        var pr = parent.getBoundingClientRect();
        if (!pr.width || pr.height < 2) continue;
        var range = document.createRange();
        range.selectNodeContents(node);
        var r = range.getBoundingClientRect();
        if (r.width > 0 && r.height > 0 && r.height < pr.height * 2) {
          total += r.width;
          if (total > 48) return total;
        }
      }
    } catch (e) {}
    return total;
  }

  // A small, near-square, icon-only control at a row's left/right edge.
  function isEdgeIconCandidate(el, row) {
    if (!el || el.nodeType !== 1) return false;
    var tag = el.tagName;
    var role = '';
    try { role = (el.getAttribute('role') || '').toLowerCase(); } catch (e) {}
    var tabbable = false;
    try { tabbable = el.tabIndex !== undefined && el.tabIndex >= 0; } catch (e) {}
    if (!(tag === 'BUTTON' || tag === 'A' || role === 'button' || tabbable)) return false;
    // Form controls and toggle switches are never drag handles,
    // however icon-like they look at a row's edge.
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return false;
    if (role === 'switch' || role === 'checkbox' || role === 'radio' ||
        role === 'tab' || role === 'menuitemcheckbox' ||
        role === 'menuitemradio') return false;
    try {
      if (el.getAttribute('aria-checked') !== null ||
          el.getAttribute('aria-pressed') !== null) return false;
    } catch (e) {}
    if (visibleTextWidth(el) > 48) return false;
    var er = rectOf(el);
    var rr = rectOf(row);
    if (!rr.width || !rr.height || !er.width || !er.height) return false;
    if (er.width > rr.width * 0.35) return false;
    if (er.height > rr.height * 1.05) return false;
    if (er.width > er.height * 2.2) return false;
    var atLeft = (er.left - rr.left) < rr.width * 0.15;
    var atRight = (rr.right - er.right) < rr.width * 0.15;
    return atLeft || atRight;
  }

  // Tabbable-and-visible controls in a row (tabindex=-1 clutter the
  // earlier count tripped on does not count).
  function tabbableVisibleCount(row) {
    var els = row.querySelectorAll('a[href],button,input,select,textarea,[tabindex]');
    var n = 0;
    for (var i = 0; i < els.length; i++) {
      var e2 = els[i];
      try { if (e2.tabIndex < 0) continue; } catch (e3) { continue; }
      var r = rectOf(e2);
      if (r.width > 0 && r.height > 0) n++;
    }
    return n;
  }

  // Settings-style rows (toggles, inputs) are not sortable rows,
  // however icon-like their edge control looks.
  function rowHasFormControls(row) {
    var els = row.querySelectorAll(
      'input,select,textarea,[role="switch"],[role="checkbox"],[aria-checked]');
    for (var i = 0; i < els.length; i++) {
      var r = rectOf(els[i]);
      if (r.width > 0 && r.height > 0) return true;
    }
    return false;
  }

  // Structural fallback for handles that carry no drag signals at
  // all: a small icon-only control at the edge of a WIDE, SHORT list
  // row (width at least 1.8x height — server/settings rows yes, poster
  // cards no), the row holding at most two tabbable controls. The
  // candidate may be the focused element itself or another control
  // inside the row (in case focus landed on the row).
  function structuralInfo(el) {
    if (!el || el.nodeType !== 1) return null;
    var n = el;
    for (var i = 0; i < 6 && n && n.nodeType === 1 && n !== document.body; i++) {
      if (looksLikeRow(n)) {
        var rr = rectOf(n);
        if (rr.width > 0 && rr.height > 0 &&
            rr.width >= rr.height * 1.8 &&
            !rowHasFormControls(n) &&
            tabbableVisibleCount(n) <= 2) {
          if (isEdgeIconCandidate(el, n)) return { item: n, handle: el };
          var kids = n.querySelectorAll('button,a[href],[role="button"],[tabindex]');
          for (var k = 0; k < kids.length && k < 24; k++) {
            if (isEdgeIconCandidate(kids[k], n)) {
              return { item: n, handle: kids[k] };
            }
          }
        }
      }
      n = n.parentElement;
    }
    return null;
  }

  function describeEl(el) {
    try {
      var t = (el && el.tagName) || '?';
      var c = classText(el || document.body).replace(/\s+/g, ' ');
      c = c.replace(/^\s+|\s+$/g, '');
      if (c.length > 34) c = c.substring(0, 34) + '...';
      return t + (c ? ' ' + c : '');
    } catch (e) { return '?'; }
  }

  function showMissPill(el) {
    showHint('Leo drag: no handle recognised on ' + describeEl(el));
    try {
      if (hintTimer) clearTimeout(hintTimer);
      hintTimer = setTimeout(hideHint, 3500);
    } catch (e) {}
  }

  function findDragInfo(el) {
    if (!el || el.nodeType !== 1 || el === document.body) return null;
    var n = el;
    for (var i = 0; i < 5 && n && n.nodeType === 1 && n !== document.body; i++) {
      var handle = findHandleIn(n);
      if (handle) {
        var item = resolveItem(handle);
        if (item && item.parentElement &&
            item.parentElement.children.length >= 2) {
          return { item: item, handle: handle };
        }
      }
      n = n.parentElement;
    }
    return structuralInfo(el);
  }

  function showHint(text) {
    try { if (hintTimer) { clearTimeout(hintTimer); hintTimer = null; } } catch (e) {}
    try {
      if (!hintEl) {
        hintEl = document.createElement('div');
        hintEl.setAttribute('style',
          'position:fixed;left:50%;bottom:18px;transform:translateX(-50%);' +
          'background:rgba(10,12,16,0.88);color:#ffffff;font:14px sans-serif;' +
          'padding:8px 14px;border-radius:999px;z-index:99999;pointer-events:none;');
        (document.body || document.documentElement).appendChild(hintEl);
      }
      hintEl.textContent = text;
      hintEl.style.display = 'block';
    } catch (e) {}
  }

  function hideHint() {
    try { if (hintEl) hintEl.style.display = 'none'; } catch (e) {}
  }

  function pickUp(info) {
    picked = info.item;
    pickedHandle = info.handle;
    window.__leoDragActive = true;
    if (hinted === picked) {
      pickedOutline = hintedOutline;
      hinted = null;
      hintedOutline = null;
    } else {
      pickedOutline = saveOutline(picked);
    }
    try { pickedOffset = picked.style.outlineOffset || ''; } catch (e) {}
    try {
      picked.style.setProperty('outline', '3px dashed #4da3ff', 'important');
      picked.style.outlineOffset = '-3px';
    } catch (e) {}
    showHint('▲▼ move · OK/BACK drop');
  }

  function drop() {
    if (!picked) return;
    var item = picked;
    restoreOutline(item, pickedOutline);
    try { item.style.outlineOffset = pickedOffset; } catch (e) {}
    picked = null;
    pickedHandle = null;
    pickedOutline = null;
    window.__leoDragActive = false;
    hideHint();
    // Keep the remote where the action was, so navigation resumes
    // from the dropped row instead of wherever focus fell.
    if (document.contains(item)) refocus(item);
  }

  // Android BACK never reaches page JS; the browser activity calls
  // this to drop first. Returns true when a drag was active.
  window.__leoDropDrag = function () {
    if (!picked) return false;
    drop();
    return true;
  };

  // Fail-safe: a drag whose row was re-rendered away, or left idle
  // too long, drops itself instead of trapping the remote forever.
  setInterval(function () {
    try {
      if (!picked) return;
      if (!document.contains(picked)) { drop(); return; }
      if (lastDragKeyAt && Date.now() - lastDragKeyAt > 45000) drop();
    } catch (e) {}
  }, 800);

  function rectOf(el) {
    var r = el.getBoundingClientRect();
    return {
      left: r.left, top: r.top, right: r.right, bottom: r.bottom,
      width: r.width, height: r.height,
      cx: r.left + r.width / 2, cy: r.top + r.height / 2
    };
  }

  function refocus(item) {
    try {
      if (document.activeElement !== item) item.focus({ preventScroll: true });
    } catch (e) {
      try { item.focus(); } catch (e2) {}
    }
  }

  function firePointer(type, el, x, y, buttons) {
    var ev = null;
    try {
      ev = new PointerEvent(type, {
        bubbles: true, cancelable: true, composed: true,
        isPrimary: true, pointerId: 7, pointerType: 'mouse',
        button: 0, buttons: buttons, clientX: x, clientY: y
      });
    } catch (e) { return; }
    (el || document).dispatchEvent(ev);
  }

  function fireMouse(type, el, x, y, buttons) {
    var ev = null;
    try {
      ev = new MouseEvent(type, {
        bubbles: true, cancelable: true, composed: true,
        button: 0, buttons: buttons, clientX: x, clientY: y
      });
    } catch (e) { return; }
    (el || document).dispatchEvent(ev);
  }

  function fireTouch(type, el, x, y, isEnd) {
    if (!el || el.nodeType !== 1) return;
    var t = null;
    try {
      t = new Touch({ identifier: 7, target: el, clientX: x, clientY: y });
    } catch (e) { return; }
    var ev = null;
    try {
      ev = new TouchEvent(type, {
        bubbles: true, cancelable: true, composed: true,
        touches: isEnd ? [] : [t],
        targetTouches: isEnd ? [] : [t],
        changedTouches: [t]
      });
    } catch (e) { return; }
    el.dispatchEvent(ev);
  }

  function dragOnce(item, handle, target, dir) {
    var useHtml5 = false;
    try {
      useHtml5 = handle.getAttribute('draggable') === 'true' ||
        item.getAttribute('draggable') === 'true';
    } catch (e) {}
    var fr = rectOf(handle);
    var ir = rectOf(item);
    var tr = rectOf(target);
    if (!fr.width && !tr.width) return;
    var sx = fr.cx;
    var sy = fr.cy;
    var ex = ir.cx;
    var ey = dir > 0 ? (tr.bottom - 3) : (tr.top + 3);
    if (useHtml5) {
      var dt = null;
      try { dt = new DataTransfer(); } catch (e) {}
      try { if (dt) dt.setData('text/plain', 'leo-drag'); } catch (e) {}
      function fireDrag(type, el, x, y) {
        var ev = null;
        try {
          ev = new DragEvent(type, {
            bubbles: true, cancelable: true, composed: true,
            dataTransfer: dt, clientX: x, clientY: y
          });
        } catch (e) { return; }
        el.dispatchEvent(ev);
      }
      fireDrag('dragstart', handle, sx, sy);
      var steps = 6;
      var i = 0;
      (function stepHtml5() {
        i++;
        var t = i / steps;
        fireDrag('dragenter', target, sx + (ex - sx) * t, sy + (ey - sy) * t);
        fireDrag('dragover', target, sx + (ex - sx) * t, sy + (ey - sy) * t);
        if (i < steps) {
          setTimeout(stepHtml5, 40);
        } else {
          setTimeout(function () {
            fireDrag('drop', target, ex, ey);
            fireDrag('dragend', handle, ex, ey);
            refocus(item);
          }, 50);
        }
      })();
      return;
    }
    function moveTargets(x, y) {
      var list = [];
      var el = null;
      try { el = document.elementFromPoint(x, y); } catch (e) {}
      if (el) list.push(el);
      if (handle && handle !== el) list.push(handle);
      list.push(document);
      return list;
    }
    function fireMove(x, y) {
      var targets = moveTargets(x, y);
      for (var k = 0; k < targets.length; k++) {
        firePointer('pointermove', targets[k], x, y, 1);
        fireTouch('touchmove', targets[k], x, y, false);
        fireMouse('mousemove', targets[k], x, y, 1);
      }
    }
    firePointer('pointerdown', handle, sx, sy, 1);
    fireTouch('touchstart', handle, sx, sy, false);
    fireMouse('mousedown', handle, sx, sy, 1);
    setTimeout(function () { fireMove(sx, sy); }, 30);
    var steps2 = 10;
    var j = 0;
    (function stepPointer() {
      j++;
      var t2 = j / steps2;
      fireMove(sx + (ex - sx) * t2, sy + (ey - sy) * t2);
      if (j < steps2) {
        setTimeout(stepPointer, 55);
      } else {
        setTimeout(function () {
          var targets = moveTargets(ex, ey);
          for (var k = 0; k < targets.length; k++) {
            firePointer('pointerup', targets[k], ex, ey, 0);
            fireTouch('touchend', targets[k], ex, ey, true);
            fireMouse('mouseup', targets[k], ex, ey, 0);
          }
          refocus(item);
        }, 70);
      }
    })();
  }

  function moveBy(dir) {
    if (!picked || !picked.parentElement) return;
    var target = dir < 0 ? picked.previousElementSibling : picked.nextElementSibling;
    if (!target) return;
    // Reuse the grabbed handle node (re-resolving from the row can
    // lose a structurally-detected handle); only look again when the
    // cached one has left the document (a re-rendered row).
    var handle = pickedHandle;
    if (!handle || !document.contains(handle)) {
      var info = findDragInfo(picked);
      handle = info ? info.handle : picked;
      pickedHandle = handle;
    }
    dragOnce(picked, handle, target, dir);
  }

  document.addEventListener('keydown', function (e) {
    try {
      var t = e.target;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' ||
          t.tagName === 'SELECT' || t.isContentEditable)) return;
      var key = e.key || '';
      var code = e.keyCode || e.which || 0;
      var isEnter = key === 'Enter' || code === 13;
      var isSpace = key === ' ' || key === 'Spacebar' || code === 32;
      if (picked) {
        lastDragKeyAt = Date.now();
        if (isEnter || isSpace) {
          e.preventDefault(); e.stopPropagation(); drop();
        } else if (key === 'Escape' || code === 27) {
          e.preventDefault(); e.stopPropagation(); drop();
        } else if (key === 'ArrowUp' || key === 'ArrowLeft' ||
            code === 38 || code === 37) {
          e.preventDefault(); e.stopPropagation(); moveBy(-1);
        } else if (key === 'ArrowDown' || key === 'ArrowRight' ||
            code === 40 || code === 39) {
          e.preventDefault(); e.stopPropagation(); moveBy(1);
        }
        return;
      }
      if (isEnter || isSpace) {
        var info = findDragInfo(document.activeElement);
        if (info) {
          e.preventDefault(); e.stopPropagation(); pickUp(info);
        } else {
          // Diagnostic for the couch: exactly what Leo failed to
          // recognise, so the report can name the element.
          showMissPill(document.activeElement);
        }
      }
    } catch (err) {}
  }, true);

  document.addEventListener('focusin', function (e) {
    try {
      if (picked) return;
      if (hinted) {
        restoreOutline(hinted, hintedOutline);
        hinted = null;
        hintedOutline = null;
      }
      var info = findDragInfo(e.target);
      if (info) {
        hinted = info.item;
        hintedOutline = saveOutline(hinted);
        hinted.style.setProperty('outline', '2px dotted #4da3ff', 'important');
      }
    } catch (err) {}
  }, true);
})();
""".trimIndent()
}
