/*
 * ServiceBook document host page.
 *
 * Apps load doc.html once, then call:
 *   SB.show({ base: 'https://…/ds-1ch5/data/', ldp: '1CH5',
 *             variant: 'B0D=B0DAF&B0F=B0FBM', ref: 'B1BB015UP0', lang: 'en_GB' })
 * or open doc.html?base=…&ldp=…&variant=…&ref=… directly.
 *
 * Messages back to the app (Android: SBNative.post; Windows: parent.postMessage when shown in an
 * iframe, or chrome.webview.postMessage in WebView2):
 *   { type: 'loaded', ref, title, applicability, nature, kind }
 *   { type: 'openDoc', ref }      – a link to another document was tapped
 *   { type: 'error', ref, message }
 */
(function () {
  'use strict';

  var cache = {};
  function getJSON(url) {
    if (!cache[url]) {
      cache[url] = fetch(url).then(function (r) {
        if (!r.ok) throw new Error('HTTP ' + r.status + ' for ' + url.split('/').slice(-2).join('/'));
        return r.json();
      });
      cache[url].catch(function () { delete cache[url]; });
    }
    return cache[url];
  }

  function post(msg) {
    try {
      if (window.SBNative && window.SBNative.post) window.SBNative.post(JSON.stringify(msg));
      else if (window.chrome && window.chrome.webview) window.chrome.webview.postMessage(msg);
      else if (window.parent && window.parent !== window) window.parent.postMessage({ sb: msg }, '*');
    } catch (e) { /* no host */ }
  }

  function variantKey(v) {
    // Accept both "B0D=B0DAF&B0F=B0FBM" and the URL form "B0D-B0DAF_B0F-B0FBM".
    if (!v || v.indexOf('=') >= 0) return v || '';
    return v.split('_').map(function (p) { return p.replace('-', '='); }).join('&');
  }
  function variantFile(key) { return key ? key.replace(/=/g, '-').replace(/&/g, '_') : 'default'; }

  function imageUrl(base) {
    return function (path) { return base + ('img' + path).replace(/\.(jpe?g|gif|png)$/i, '.avif'); };
  }

  var current = 0;

  function show(o) {
    var token = ++current;
    var rootEl = document.getElementById('sb-root');
    var base = o.base.replace(/\/?$/, '/');
    var lang = o.lang || 'en_GB';
    var key = variantKey(o.variant);
    if (o.theme === 'dark' || o.theme === 'light') document.documentElement.className = o.theme;
    rootEl.innerHTML = '<div class="sb-status">Loading…</div>';

    var selP = key
      ? getJSON(base + 'variants/' + o.ldp + '/' + variantFile(key) + '.json').then(function (v) {
          return { ldp: o.ldp, lcdv: Object.keys(v.variant.selections).map(function (k) { return v.variant.selections[k]; }),
            groups: v.variant.groups, undecided: v.variant.undecided };
        }).catch(function () { return { ldp: o.ldp, lcdv: [] }; })
      : Promise.resolve({ ldp: o.ldp, lcdv: [] });

    return Promise.all([getJSON(base + 'docs/' + o.ref + '.json'), getJSON(base + 'dict/' + lang + '.json'), selP]).then(function (r) {
      if (token !== current) return;
      var out = SBRender.render(r[0], { dict: r[1], selection: r[2], imageUrl: imageUrl(base) });
      rootEl.innerHTML = out.html || '<div class="sb-error">This document has no content in the backup.</div>';
      document.title = out.title;
      setupHotspots();
      window.scrollTo(0, 0);
      post({ type: 'loaded', ref: o.ref, title: out.title, applicability: out.applicability, nature: out.nature, kind: out.kind });
    }).catch(function (e) {
      if (token !== current) return;
      rootEl.innerHTML = '<div class="sb-error">Couldn’t open this document: ' + String(e.message || e).replace(/</g, '&lt;') +
        '<br>If you’re offline, download this model in the app first.</div>';
      post({ type: 'error', ref: o.ref, message: String(e.message || e) });
    });
  }

  // Hotspot coordinates are for the picture at its natural size; rescale them to
  // the size it's drawn at so taps land on the right part number.
  function setupHotspots() {
    var img = document.getElementById('idImage');
    if (!img) return;
    var areas = document.querySelectorAll('map[name="hotspots"] area');
    Array.prototype.forEach.call(areas, function (a) { a.setAttribute('data-coords', a.getAttribute('coords') || ''); });
    function scale() {
      if (!img.naturalWidth) return;
      var f = img.clientWidth / img.naturalWidth;
      Array.prototype.forEach.call(areas, function (a) {
        a.setAttribute('coords', a.getAttribute('data-coords').split(',').map(function (n) { return Math.round(Number(n) * f); }).join(','));
      });
    }
    if (img.complete) scale(); else img.addEventListener('load', scale);
    window.onresize = scale;
  }

  // ------------------------------------------------------------ interaction --
  function openViewer(src) {
    var v = document.getElementById('sb-viewer');
    v.querySelector('img').src = src;
    v.className = 'open';
  }

  function highlight(rep) {
    var rows = document.querySelectorAll('.sb-partlist tr');
    var first = null;
    Array.prototype.forEach.call(rows, function (tr) {
      var on = tr.getAttribute('data-repere') === rep;
      tr.classList.toggle('sb-hl', on);
      if (on && !first) first = tr;
    });
    if (first) first.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }

  document.addEventListener('click', function (e) {
    var t = e.target;
    var viewer = t.closest && t.closest('#sb-viewer');
    if (viewer) {
      if (t.tagName === 'BUTTON') viewer.className = '';
      else if (t.tagName === 'IMG') viewer.classList.toggle('zoom');
      else viewer.className = '';
      return;
    }
    var fig = t.closest && t.closest('a[data-figure]');
    if (fig) { e.preventDefault(); openViewer(fig.getAttribute('href')); return; }
    var link = t.closest && t.closest('a[data-docref]');
    if (link) { e.preventDefault(); post({ type: 'openDoc', ref: link.getAttribute('data-docref') }); return; }
    var area = t.closest && t.closest('area[data-repere]');
    if (area) { e.preventDefault(); highlight(area.getAttribute('data-repere')); return; }
    if (t.id === 'idImage') { openViewer(t.src); return; }
    var row = t.closest && t.closest('.sb-partlist tr[data-repere]');
    if (row) highlight(row.getAttribute('data-repere'));
  });

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape') document.getElementById('sb-viewer').className = '';
  });

  window.SB = { show: show };

  document.addEventListener('DOMContentLoaded', function () {
    var q = new URLSearchParams(location.search);
    if (q.get('ref') && q.get('base')) {
      show({ base: q.get('base'), ldp: q.get('ldp'), variant: q.get('variant'), ref: q.get('ref'), lang: q.get('lang'), theme: q.get('theme') });
    }
    post({ type: 'ready' });
  });
})();
