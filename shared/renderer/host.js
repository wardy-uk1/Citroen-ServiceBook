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
 *   { type: 'openUrl', url }      – open a shop search in the browser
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

  function highlight(rep, noScroll) {
    var rows = document.querySelectorAll('.sb-partlist tr');
    var first = null;
    Array.prototype.forEach.call(rows, function (tr) {
      var on = tr.getAttribute('data-repere') === rep;
      tr.classList.toggle('sb-hl', on);
      if (on && !first) first = tr;
    });
    if (first && !noScroll) first.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }

  // ------------------------------------------------- part numbers and shops --
  var SHOPS = [
    { name: 'eBay UK', url: function (pn) { return 'https://www.ebay.co.uk/sch/i.html?_nkw=' + encodeURIComponent(pn); } },
    { name: 'Google', url: function (pn) { return 'https://www.google.com/search?q=' + encodeURIComponent('Citroën ' + pn); } },
    { name: 'Autodoc', url: function (pn) { return 'https://www.autodoc.co.uk/search?keyword=' + encodeURIComponent(pn); } },
    { name: 'Euro Car Parts', url: function (pn) { return 'https://www.google.com/search?q=' + encodeURIComponent('site:eurocarparts.com ' + pn); } },
  ];

  function openUrl(url) {
    if (window.SBNative || (window.chrome && window.chrome.webview) || (window.parent && window.parent !== window)) post({ type: 'openUrl', url: url });
    else window.open(url, '_blank', 'noopener');
  }

  var toastTimer = null;
  function toast(text) {
    var t = document.getElementById('sb-toast');
    if (!t) { t = document.createElement('div'); t.id = 'sb-toast'; t.setAttribute('role', 'status'); document.body.appendChild(t); }
    t.textContent = text;
    t.className = 'show';
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.className = ''; }, 1800);
  }

  function copy(text) {
    var done = function () { toast('Copied ' + text); };
    var fallback = function () {
      var ta = document.createElement('textarea');
      ta.value = text; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('Couldn’t copy'); }
      ta.remove();
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, fallback);
    else fallback();
  }

  /** The parts behind one diagram number: name, part numbers and quantity, from the list rows. */
  function partsFor(rep) {
    var out = [];
    var lastName = '';
    Array.prototype.forEach.call(document.querySelectorAll('.sb-partlist tr[data-repere="' + rep.replace(/"/g, '') + '"]'), function (tr) {
      var desi = tr.querySelector('.coldesi .desi');
      var name = desi ? desi.textContent.trim() : '';
      if (name) lastName = name;
      var pns = Array.prototype.map.call(tr.querySelectorAll('[data-pn]'), function (el) {
        return { pn: el.getAttribute('data-pn'), shown: el.textContent.replace(/^RP\s*/, '').trim(), replacement: el.classList.contains('prremp') };
      });
      if (!pns.length) return;
      var coef = tr.querySelector('.coef');
      var details = ['.cote', '.descomp', '.microappl'].map(function (q) { var el = tr.querySelector(q); return el ? el.textContent.trim() : ''; })
        .filter(Boolean).join(' ').replace(/\s+/g, ' ');
      out.push({ name: name || lastName, pns: pns, qty: coef ? coef.textContent.trim() : '', details: details });
    });
    return out;
  }

  function closeCard() {
    var c = document.getElementById('sb-card');
    if (c) c.remove();
  }

  function showCard(rep, x, y) {
    closeCard();
    var parts = partsFor(rep);
    var card = document.createElement('div');
    card.id = 'sb-card';
    card.setAttribute('role', 'dialog');
    card.setAttribute('aria-label', 'Part ' + rep);
    var html = '<button type="button" class="sb-card-close" aria-label="Close">✕</button><div class="sb-card-rep">' + esc(rep) + '</div>';
    if (!parts.length) html += '<div class="sb-card-empty">No part listed for this number on this version.</div>';
    parts.forEach(function (p) {
      html += '<div class="sb-card-part"><div class="sb-card-name">' + esc(p.name || 'Part') + (p.qty ? ' <span class="sb-card-qty">× ' + esc(p.qty) + '</span>' : '') + '</div>' +
        (p.details ? '<div class="sb-card-details">' + esc(p.details) + '</div>' : '');
      p.pns.forEach(function (n) {
        html += '<div class="sb-card-pn"><span class="sb-card-num" data-pn="' + esc(n.pn) + '" title="Click to copy">' + (n.replacement ? '<em>Replaced by</em> ' : '') + esc(n.shown) + '</span>' +
          '<button type="button" class="sb-btn" data-copy="' + esc(n.pn) + '">Copy</button></div>' +
          '<div class="sb-card-shops">' + SHOPS.map(function (s, i) {
            return '<button type="button" class="sb-btn sb-shop" data-shop="' + i + '" data-for="' + esc(n.pn) + '">' + esc(s.name) + '</button>';
          }).join('') + '</div>';
      });
      html += '</div>';
    });
    card.innerHTML = html;
    document.body.appendChild(card);
    // Place it beside the click, kept inside the window.
    var w = card.offsetWidth, hgt = card.offsetHeight;
    var left = Math.min(Math.max(8, x + 12), window.innerWidth - w - 8);
    var top = y + 12 + hgt > window.innerHeight ? Math.max(8, y - hgt - 12) : y + 12;
    card.style.left = left + window.scrollX + 'px';
    card.style.top = top + window.scrollY + 'px';
  }

  function esc(s) { return String(s).replace(/[&<>"]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]; }); }

  document.addEventListener('click', function (e) {
    var t = e.target;
    // the pop-up card's own buttons
    var inCard = t.closest && t.closest('#sb-card');
    if (inCard) {
      if (t.classList.contains('sb-card-close')) closeCard();
      else if (t.getAttribute('data-copy')) copy(t.getAttribute('data-copy'));
      else if (t.getAttribute('data-shop') != null) openUrl(SHOPS[Number(t.getAttribute('data-shop'))].url(t.getAttribute('data-for')));
      else if (t.closest('[data-pn]')) copy(t.closest('[data-pn]').getAttribute('data-pn'));
      return;
    }
    closeCard();
    // a part number in the list: copy it
    var pnEl = t.closest && t.closest('.sb-partlist [data-pn]');
    if (pnEl) {
      copy(pnEl.getAttribute('data-pn'));
      var r = pnEl.closest('tr[data-repere]');
      if (r) highlight(r.getAttribute('data-repere'));
      return;
    }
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
    if (area) {
      e.preventDefault();
      highlight(area.getAttribute('data-repere'), true); // the card shows the part, so stay on the picture
      showCard(area.getAttribute('data-repere'), e.clientX, e.clientY);
      return;
    }
    if (t.id === 'idImage') { openViewer(t.src); return; }
    var row = t.closest && t.closest('.sb-partlist tr[data-repere]');
    if (row) highlight(row.getAttribute('data-repere'));
  });

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape') { document.getElementById('sb-viewer').className = ''; closeCard(); }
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
