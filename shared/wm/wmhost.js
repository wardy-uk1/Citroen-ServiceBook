/*
 * Host page for workshop-manuals.com pages inside the ServiceBook apps.
 *
 * Apps load wm.html once, then call
 *   WM.show({ base: '<proxy>', path: '/citroen/c4_picasso_b78_2013_2018/fullindex/', theme: 'dark' })
 * where <proxy><path> returns the site's page (from a downloaded copy or the internet).
 *
 * Messages back (Android: SBNative.post, Windows: parent.postMessage / chrome.webview):
 *   { type: 'loaded', path, title, kind, manual: { root, title } | null }
 *   { type: 'navigate', path }   – an in-site link or a search was used
 *   { type: 'external', url }    – a shop link (opens in the browser)
 *   { type: 'error', path, message }
 */
(function () {
  'use strict';
  var base = '', current = '', token = 0, cssDone = {};

  function post(msg) {
    try {
      if (window.SBNative && window.SBNative.post) window.SBNative.post(JSON.stringify(msg));
      else if (window.chrome && window.chrome.webview) window.chrome.webview.postMessage(msg);
      else if (window.parent && window.parent !== window) window.parent.postMessage(Object.assign({ wm: true }, msg), '*');
    } catch (e) { /* no host */ }
  }

  function addCss(paths) {
    paths.forEach(function (p) {
      var key = p.split('?')[0];
      if (cssDone[key]) return;
      cssDone[key] = 1;
      // The site's stylesheet points at its fonts from the site root (url('/assets/fonts/…')),
      // which inside the app would miss the site, so it's read as text and those urls are
      // pointed through the app's own address for the site.
      var st = document.createElement('style');
      st.setAttribute('data-src', p);
      // keep our own tweaks last so they win
      document.head.insertBefore(st, document.querySelector('link[href="wm.css"]'));
      var root = base;
      fetch(base + p).then(function (r) { return r.ok ? r.text() : ''; }).then(function (css) {
        st.textContent = css.replace(/url\(\s*(['"]?)\/(?!\/)/g, function (m, q) { return 'url(' + q + root + '/'; });
      }).catch(function () { cssDone[key] = 0; });
    });
  }

  function show(o) {
    var my = ++token;
    base = (o.base || '').replace(/\/$/, '');
    current = o.path || '/';
    if (o.theme === 'dark' || o.theme === 'light') document.documentElement.className = o.theme;
    var rootEl = document.getElementById('wm-root');
    rootEl.innerHTML = '<div class="wm-status">Loading…</div>';
    return fetch(base + current).then(function (r) {
      if (!r.ok) throw new Error(r.status === 503 ? 'offline' : 'HTTP ' + r.status);
      return r.text();
    }).then(function (html) {
      if (my !== token) return;
      var page = WMReader.clean(html, current);
      addCss(page.css);
      rootEl.innerHTML = page.html;
      rootEl.querySelectorAll('img[data-src]').forEach(function (img) { img.src = base + img.getAttribute('data-src'); });
      document.title = page.title;
      var hash = current.split('#')[1];
      var target = hash && document.getElementById(hash);
      if (target) target.scrollIntoView(); else window.scrollTo(0, 0);
      post({ type: 'loaded', path: current, title: page.title, kind: page.kind, manual: page.manual });
    }).catch(function (e) {
      if (my !== token) return;
      var offline = String(e.message) === 'offline' || e instanceof TypeError;
      rootEl.innerHTML = '<div class="wm-error">' + (offline
        ? 'You’re offline and this page hasn’t been downloaded. Download the manual to read it without a connection.'
        : 'Couldn’t open this page (' + String(e.message).replace(/</g, '&lt;') + ').') + '</div>';
      post({ type: 'error', path: current, message: offline ? 'offline' : String(e.message) });
    });
  }

  function openViewer(src) {
    var v = document.getElementById('wm-viewer');
    v.querySelector('img').src = src;
    v.className = 'open';
  }

  document.addEventListener('click', function (e) {
    var t = e.target;
    var viewer = t.closest && t.closest('#wm-viewer');
    if (viewer) { if (t.tagName === 'IMG') viewer.classList.toggle('zoom'); else viewer.className = ''; return; }
    var a = t.closest && t.closest('a');
    if (a && a.hasAttribute('data-path')) {
      e.preventDefault();
      var p = a.getAttribute('data-path');
      var parts = p.split('#');
      // a section on this same page: just scroll there
      if (parts[1] && parts[0] === current.split('#')[0]) {
        var el = document.getElementById(parts[1]);
        if (el) { if (el.tagName === 'LI') { var d = el.querySelector('details'); if (d) d.open = true; } el.scrollIntoView({ behavior: 'smooth' }); return; }
      }
      post({ type: 'navigate', path: p });
      return;
    }
    if (a && a.hasAttribute('data-external')) { e.preventDefault(); post({ type: 'external', url: a.getAttribute('data-external') }); return; }
    if (t.tagName === 'IMG' && t.closest('.wm-doc, .sheet')) openViewer(t.src);
  });

  document.addEventListener('submit', function (e) {
    var f = e.target;
    e.preventDefault();
    var q = new URLSearchParams(new FormData(f)).toString();
    post({ type: 'navigate', path: (f.getAttribute('data-action') || current.split('?')[0]) + (q ? '?' + q : '') });
  });

  document.addEventListener('keydown', function (e) { if (e.key === 'Escape') document.getElementById('wm-viewer').className = ''; });

  window.WM = { show: show, current: function () { return current; } };
  document.addEventListener('DOMContentLoaded', function () {
    var q = new URLSearchParams(location.search);
    if (q.get('path') && q.get('base')) show({ base: q.get('base'), path: q.get('path'), theme: q.get('theme') });
    post({ type: 'ready' });
  });
})();
