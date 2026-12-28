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
 * - Focus a row that looks draggable (a `draggable` attribute, a grab
 *   cursor, or a drag handle inside it — strict signals only, so movie
 *   posters and ordinary links are never mistaken for rows).
 * - OK picks the row up; UP/DOWN (or LEFT/RIGHT) drags it one slot at a
 *   time via synthesised pointer/mouse events (or HTML5 drag events for
 *   natively draggable rows), which is what sortable-list libraries
 *   listen for; OK again drops it and the site saves the new order.
 *
 * It registers on document capture BEFORE [DpadNav] (see pageScript's
 * ordering) and consumes only the keys it acts on. While a row is
 * picked up, `window.__leoDragActive` tells DpadNav to stand down, so
 * arrows move the row instead of the focus ring. With the setting off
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

  function selfDraggable(el) {
    if (!el || el.nodeType !== 1) return false;
    try {
      if (el.getAttribute && el.getAttribute('draggable') === 'true') return true;
    } catch (e) {}
    try {
      var cs = window.getComputedStyle(el);
      if (cs && (cs.cursor === 'grab' || cs.cursor === 'grabbing')) return true;
    } catch (e) {}
    var padded = ' ' + (classText(el) + ' ' + (el.id || '')).toLowerCase()
      .split(/[\s_-]+/).join(' ') + ' ';
    return padded.indexOf(' drag ') >= 0 || padded.indexOf(' handle ') >= 0 ||
      padded.indexOf(' grip ') >= 0 || padded.indexOf(' sortable ') >= 0;
  }

  function findHandleIn(root) {
    if (!root || root.nodeType !== 1) return null;
    if (selfDraggable(root)) return root;
    var kids = [];
    try { kids = root.querySelectorAll('*'); } catch (e) { return null; }
    var lim = Math.min(kids.length, 60);
    for (var i = 0; i < lim; i++) {
      if (selfDraggable(kids[i])) return kids[i];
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
    return null;
  }

  function showHint(text) {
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
    showHint('▲▼ move · OK drop');
  }

  function drop() {
    if (!picked) return;
    restoreOutline(picked, pickedOutline);
    try { picked.style.outlineOffset = pickedOffset; } catch (e) {}
    picked = null;
    pickedHandle = null;
    pickedOutline = null;
    window.__leoDragActive = false;
    hideHint();
  }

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
    firePointer('pointerdown', handle, sx, sy, 1);
    fireMouse('mousedown', handle, sx, sy, 1);
    var steps2 = 8;
    var j = 0;
    (function stepPointer() {
      j++;
      var t2 = j / steps2;
      var x2 = sx + (ex - sx) * t2;
      var y2 = sy + (ey - sy) * t2;
      firePointer('pointermove', document, x2, y2, 1);
      fireMouse('mousemove', document, x2, y2, 1);
      firePointer('pointermove', handle, x2, y2, 1);
      if (j < steps2) {
        setTimeout(stepPointer, 45);
      } else {
        setTimeout(function () {
          firePointer('pointerup', document, ex, ey, 0);
          fireMouse('mouseup', document, ex, ey, 0);
          firePointer('pointerup', handle, ex, ey, 0);
          fireMouse('mouseup', handle, ex, ey, 0);
          refocus(item);
        }, 60);
      }
    })();
  }

  function moveBy(dir) {
    if (!picked || !picked.parentElement) return;
    var target = dir < 0 ? picked.previousElementSibling : picked.nextElementSibling;
    if (!target) return;
    var info = findDragInfo(picked);
    dragOnce(picked, info ? info.handle : picked, target, dir);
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
