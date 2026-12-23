/*
 * ServiceBook reader for workshop-manuals.com
 * -------------------------------------------
 * Turns a page from workshop-manuals.com into a clean in-app page: the manual text,
 * tables and figures, chapter/section navigation and the site's "Parts & tools" box,
 * without the Google ads, donation pop-ups or scripts. Links stay inside the app.
 *
 * WMReader.clean(html, path) → { title, kind, manual: { root, title } | null, html, css }
 *   kind: 'page' (a manual page), 'index' (a manual's chapter list), 'chapter',
 *         'make', 'model', 'search' or 'other'
 */
(function (root) {
  'use strict';

  var SITE = 'https://workshop-manuals.com';
  var DROP = [
    'script', 'noscript', 'iframe', 'ins.adsbygoogle', '.ad-wrap', '.ad-unit', '.sbox.donate',
    '.js-open-popup', '#ts-box', '.side-aff', '.side-search', '.msearch', '.legend', '.chap-hint', '.crumbs',
  ];

  /** Site path for an href, or null if it leaves the site. */
  function sitePath(href) {
    if (!href) return null;
    if (href.indexOf(SITE) === 0) href = href.slice(SITE.length) || '/';
    if (href.charAt(0) !== '/' || href.charAt(1) === '/') return null;
    return href;
  }

  /** "/citroen/c4_picasso_b78_2013_2018/" for any page of that manual. */
  function manualRoot(path, doc) {
    var m = /^(\/.+?\/)fullindex\//.exec(path);
    if (m) return m[1];
    var links = doc.querySelectorAll('a[href*="/fullindex/"]');
    for (var i = 0; i < links.length; i++) {
      var p = sitePath(links[i].getAttribute('href'));
      var r = p && /^(\/.+?\/)fullindex\/(?:chapter-\d+\/)?(?:[?#].*)?$/.exec(p);
      // ignore "Also for this vehicle" links to another manual
      if (r && !links[i].closest('.twins-note')) return r[1];
    }
    return null;
  }

  function manualTitle(doc, rootPath) {
    var crumbs = doc.querySelectorAll('.crumbs a');
    for (var i = 0; i < crumbs.length; i++) {
      var p = sitePath(crumbs[i].getAttribute('href'));
      if (p && rootPath && p.indexOf(rootPath + 'fullindex/') === 0) return crumbs[i].textContent.trim();
    }
    // "<page> – Citroën C4 Picasso (B78) Factory Workshop Manual (2013-2018)"
    var t = (doc.querySelector('title') || {}).textContent || '';
    var parts = t.split(' – ').map(function (x) { return x.trim(); })
      .filter(function (x) { return x && !/^free online$/i.test(x); });
    return parts.length ? parts[parts.length - 1] : '';
  }

  function kindOf(path, doc) {
    if (/\/fullindex\/chapter-\d+\//.test(path)) return 'chapter';
    if (/\/fullindex\/(\?|$)/.test(path)) return 'index';
    if (doc.querySelector('.wm-doc')) return 'page';
    if (/^\/search\//.test(path)) return 'search';
    if (/^\/[^/]+\/$/.test(path)) return 'make';
    if (doc.querySelector('table.mt')) return 'model';
    return 'other';
  }

  function clean(html, path) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    // <main> holds the content area plus the Next button and the Parts & tools box.
    var area = doc.querySelector('main') || doc.querySelector('#content-area') || doc.body;
    var rootPath = manualRoot(path, doc);
    var kind = kindOf(path, doc);
    var h1 = doc.querySelector('h1');
    var title = (h1 ? h1.textContent : (doc.querySelector('title') || {}).textContent || '').replace(/\s+/g, ' ').trim();

    var out = doc.createElement('div');
    out.className = 'wmr';
    // The page heading sits above the content area on index/make pages.
    if (h1 && !area.contains(h1)) { var hh = doc.createElement('h1'); hh.className = 'h1'; hh.textContent = h1.textContent; out.appendChild(hh); }
    out.appendChild(area);
    // Chapter and section navigation from the sidebar, after the page.
    ['nav.side-chapters', 'nav.side-sections'].forEach(function (sel) {
      var n = doc.querySelector(sel);
      if (n) { var d = doc.createElement('div'); d.className = 'wmr-side'; d.appendChild(n); out.appendChild(d); }
    });
    DROP.forEach(function (sel) { out.querySelectorAll(sel).forEach(function (n) { n.remove(); }); });

    // Links: inside the site → in-app; anything else → the system browser.
    out.querySelectorAll('a[href]').forEach(function (a) {
      var href = a.getAttribute('href');
      if (href.charAt(0) === '#') return;
      var p = sitePath(href);
      if (p) { a.setAttribute('data-path', p); a.setAttribute('href', '#'); }
      else if (/^https?:/.test(href)) { a.setAttribute('data-external', href); a.setAttribute('href', '#'); a.removeAttribute('target'); }
    });
    out.querySelectorAll('form').forEach(function (f) {
      var action = sitePath(f.getAttribute('action') || '') || path.split(/[?#]/)[0];
      f.setAttribute('data-action', action);
      f.removeAttribute('action');
    });
    // Images: site paths are loaded through the app (offline copy or network).
    out.querySelectorAll('img').forEach(function (img) {
      var p = sitePath(img.getAttribute('src'));
      img.removeAttribute('srcset'); img.removeAttribute('sizes');
      if (p) img.setAttribute('data-src', p);
    });

    var css = [];
    doc.querySelectorAll('link[rel="stylesheet"]').forEach(function (l) { var p = sitePath(l.getAttribute('href')); if (p) css.push(p); });

    return {
      title: title || path,
      kind: kind,
      manual: rootPath ? { root: rootPath, title: manualTitle(doc, rootPath) } : null,
      html: out.innerHTML,
      css: css,
    };
  }

  /** Every page link of a manual on an index/chapter page (used to plan downloads). */
  function pageLinks(html, rootPath) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var seen = {}, out = [];
    doc.querySelectorAll('a[href]').forEach(function (a) {
      var p = sitePath(a.getAttribute('href'));
      if (!p) return;
      p = p.split('#')[0];
      if (p.indexOf(rootPath) !== 0 || p.indexOf('/fullindex') >= 0 || p.indexOf('?') >= 0 || seen[p]) return;
      seen[p] = 1; out.push(p);
    });
    return out;
  }

  var api = { clean: clean, pageLinks: pageLinks, sitePath: sitePath, SITE: SITE };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.WMReader = api;
})(typeof self !== 'undefined' ? self : this);
