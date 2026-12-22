// workshop-manuals.com for ServiceBook on Windows: pages read from the live site, and whole
// manuals downloadable for offline use. Same layout as the Android app: wm/<manual id>/ holds
// each page gzip-compressed under a hash of its path, index.json maps path → file and mime type,
// .complete marks a finished download; wm/_shared/ holds the site's stylesheet and fonts.
const { net } = require('electron');
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const crypto = require('crypto');

// SB_WM_SITE lets tests use a local copy of a few pages.
const SITE = () => process.env.SB_WM_SITE || 'https://workshop-manuals.com';
const sha1 = (s) => crypto.createHash('sha1').update(s).digest('hex');
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

class WmStore {
  constructor(root) {
    this.root = root;
    this.indexes = new Map();
    fs.mkdirSync(root, { recursive: true });
  }
  id(manualRoot) { return manualRoot.replace(/^\/+|\/+$/g, '').replace(/[^A-Za-z0-9._-]+/g, '_').slice(0, 120); }
  dir(manualRoot) { return path.join(this.root, this.id(manualRoot)); }
  get shared() { return path.join(this.root, '_shared'); }

  packs() {
    return fs.readdirSync(this.root).map((d) => {
      try { return JSON.parse(fs.readFileSync(path.join(this.root, d, '.complete'), 'utf8')); } catch { return null; }
    }).filter(Boolean).sort((a, b) => String(a.title).localeCompare(String(b.title)));
  }
  index(dir) {
    if (!this.indexes.has(dir)) {
      let o = {};
      try { o = JSON.parse(fs.readFileSync(path.join(dir, 'index.json'), 'utf8')); } catch { /* new */ }
      this.indexes.set(dir, o);
    }
    return this.indexes.get(dir);
  }
  readIn(dir, p) {
    const e = this.index(dir)[p];
    if (!e) return null;
    try { return { body: zlib.gunzipSync(fs.readFileSync(path.join(dir, e.file))), mime: e.mime }; } catch { return null; }
  }
  /** The saved copy of a site path from a finished download (or the shared files). */
  read(p) {
    p = p.split('#')[0];
    const dirs = this.packs().filter((k) => p.startsWith(k.root)).map((k) => this.dir(k.root));
    if (p.startsWith('/assets/')) dirs.push(this.shared);
    for (const d of dirs) {
      const hit = this.readIn(d, p) || this.readIn(d, p.split('?')[0]);
      if (hit) return hit;
    }
    return null;
  }
  has(dir, p) { return !!this.index(dir)[p]; }
  write(dir, p, body, mime) {
    fs.mkdirSync(dir, { recursive: true });
    const file = sha1(p);
    fs.writeFileSync(path.join(dir, file), zlib.gzipSync(body));
    this.index(dir)[p] = { file, mime };
  }
  saveIndex(dir) {
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'index.json'), JSON.stringify(this.index(dir)));
  }
  finish(dir, root, title, pages) {
    this.saveIndex(dir);
    this.saveIndex(this.shared);
    let bytes = 0;
    for (const f of fs.readdirSync(dir)) bytes += fs.statSync(path.join(dir, f)).size;
    fs.writeFileSync(path.join(dir, '.complete'), JSON.stringify({ root, title, pages, bytes, saved: Date.now() }));
  }
  remove(root) { fs.rmSync(this.dir(root), { recursive: true, force: true }); this.indexes.delete(this.dir(root)); }
}

class Workshop {
  constructor(root, userAgent, onChange) {
    this.store = new WmStore(root);
    this.ua = userAgent;
    this.onChange = onChange;
    this.jobs = new Map();   // root → { title, done, total, stop }
    this.errors = new Map(); // root → message
  }

  state() {
    const jobs = {};
    for (const [r, j] of this.jobs) jobs[r] = { title: j.title, done: j.done, total: j.total };
    return { packs: this.store.packs(), jobs, errors: Object.fromEntries(this.errors) };
  }
  emit() { this.onChange(this.state()); }

  /** A site path: downloaded copy first, then the internet. */
  async fetch(p) {
    const local = this.store.read(p);
    if (local) return local;
    const r = await net.fetch(SITE() + p, { headers: { 'User-Agent': this.ua } });
    if (!r.ok) { const e = new Error(`HTTP ${r.status}`); e.status = r.status; throw e; }
    return { body: Buffer.from(await r.arrayBuffer()), mime: (r.headers.get('content-type') || 'text/html').split(';')[0] };
  }

  async raw(p) {
    try {
      const r = await net.fetch(SITE() + p, { headers: { 'User-Agent': this.ua } });
      return { body: r.ok ? Buffer.from(await r.arrayBuffer()) : null, mime: (r.headers.get('content-type') || 'text/html').split(';')[0], status: r.status };
    } catch { return { body: null, mime: '', status: -1 }; }
  }

  chapterPaths(root, html) {
    const re = new RegExp(`href="(?:${esc(SITE())}|https://workshop-manuals\\.com)?(${esc(root)}fullindex/chapter-\\d+/)`, 'g');
    return [...new Set([...html.matchAll(re)].map((m) => m[1]))];
  }
  pagePaths(root, html) {
    const re = new RegExp(`href="(?:${esc(SITE())}|https://workshop-manuals\\.com)?(${esc(root)}[^"#?]*)`, 'g');
    return [...new Set([...html.matchAll(re)].map((m) => m[1]))].filter((p) => !p.includes('/fullindex') && p !== root && !p.includes('/assets/'));
  }
  assetPaths(html) {
    return [...new Set([...html.matchAll(/<img[^>]+src="(\/[^"]+)"/g), ...html.matchAll(/<link rel="stylesheet" href="(\/[^"]+)"/g)].map((m) => m[1]))];
  }

  cancel(root) { const j = this.jobs.get(root); if (j) j.stop = true; }
  remove(root) { this.cancel(root); this.store.remove(root); this.errors.delete(root); this.emit(); }

  /** Downloads a whole manual: index, chapter pages, every page, pictures and stylesheet. */
  async download(root, title) {
    if (this.jobs.has(root)) return;
    const job = { title, done: 0, total: 0, stop: false };
    this.jobs.set(root, job);
    this.errors.delete(root);
    this.emit();
    const store = this.store;
    const dir = store.dir(root);
    let lastEmit = 0;
    const tick = () => { job.done++; if (Date.now() - lastEmit > 500) { lastEmit = Date.now(); this.emit(); } };

    const get = async (p, into) => {
      if (job.stop) throw new Error('Cancelled');
      if (store.has(into, p)) return store.readIn(into, p);
      let wait = 15000;
      for (let attempt = 0; attempt < 4; attempt++) {
        const r = await this.raw(p);
        if (r.body) { store.write(into, p, r.body, r.mime); return { body: r.body, mime: r.mime }; }
        if (r.status === 404) return null; // a dead link in the manual: skip it
        if ([429, 403, 503, -1].includes(r.status) || r.status >= 500) {
          if (attempt === 3) throw new Error(r.status === -1 ? 'Lost the connection' : `The site is limiting downloads right now (HTTP ${r.status})`);
          await sleep(wait); wait *= 2;
          continue;
        }
        throw new Error(`The site answered ${r.status} for a page`);
      }
      return null;
    };
    const pool = async (items, fn, n = 4) => {
      let i = 0;
      await Promise.all(Array.from({ length: n }, async () => { while (i < items.length) { const it = items[i++]; await fn(it); } }));
    };

    try {
      const index = await get(`${root}fullindex/`, dir);
      if (!index) throw new Error('Couldn’t open the manual’s index');
      const indexHtml = index.body.toString('utf8');
      const pages = new Set(this.pagePaths(root, indexHtml));
      const assets = new Set(this.assetPaths(indexHtml));
      for (const ch of this.chapterPaths(root, indexHtml)) {
        const c = await get(ch, dir);
        if (!c) continue;
        const html = c.body.toString('utf8');
        this.pagePaths(root, html).forEach((p) => pages.add(p));
        this.assetPaths(html).forEach((a) => assets.add(a));
        await sleep(150);
      }
      store.saveIndex(dir);
      job.total = pages.size;
      this.emit();
      await pool([...pages], async (p) => {
        const b = await get(p, dir);
        if (b) this.assetPaths(b.body.toString('utf8')).forEach((a) => assets.add(a));
        tick();
        if (job.done % 100 === 0) store.saveIndex(dir);
        await sleep(120);
      });
      store.saveIndex(dir);
      job.total += assets.size;
      await pool([...assets], async (a) => {
        const into = a.startsWith(root) ? dir : store.shared;
        const b = await get(a, into);
        if (b && a.split('?')[0].endsWith('.css')) {
          for (const m of new Set([...b.body.toString('utf8').matchAll(/url\(["']?(\/[^)"']+)/g)].map((x) => x[1]))) await get(m, store.shared);
        }
        tick();
        await sleep(60);
      });
      store.finish(dir, root, title, pages.size);
    } catch (e) {
      store.saveIndex(dir); // keep what we have, so trying again carries on
      if (!job.stop) this.errors.set(root, e.message || 'Download failed');
    } finally {
      this.jobs.delete(root);
      this.emit();
    }
  }
}

module.exports = { Workshop };
