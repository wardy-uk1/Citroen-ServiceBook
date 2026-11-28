// Offline model packs: a whole model's documentation, pictures and English dictionary,
// downloaded once (as the repository's zip) and kept in the user's app-data folder.
// Same layout as the Android app: packs/<repo>/<path inside data/>, plus a .complete marker.
const { net } = require('electron');
const fs = require('fs');
const path = require('path');
const yauzl = require('yauzl');

const OWNER = 'citroen-documentation-modern-backup';
// SB_PACK_URL lets tests serve packs locally: "http://127.0.0.1:1234/{repo}.zip"
const packUrl = (repo) => (process.env.SB_PACK_URL
  ? process.env.SB_PACK_URL.replace('{repo}', repo)
  : `https://codeload.github.com/${OWNER}/${repo}/zip/refs/heads/main`);

/** English only, to save space; pictures, documents and the function tree are all kept. */
function wanted(p) {
  if (p.startsWith('dict/')) return p === 'dict/en_GB.json';
  if (p.startsWith('search/')) return p.startsWith('search/en_GB/');
  return true;
}

class Packs {
  constructor(root, onChange) {
    this.root = root;
    this.onChange = onChange; // (state) => void
    this.jobs = new Map();    // repo → { controller, bytes, total, phase }
    this.errors = new Map();  // repo → last error
    fs.mkdirSync(root, { recursive: true });
    // Leftovers from a download that was interrupted by closing the app.
    for (const f of fs.readdirSync(root)) if (f.endsWith('.partial') || f.endsWith('.zip')) fs.rmSync(path.join(root, f), { recursive: true, force: true });
  }

  dir(repo) { return path.join(this.root, repo); }

  /** repo → size in bytes, for every downloaded pack. */
  installed() {
    const out = {};
    for (const name of fs.readdirSync(this.root)) {
      const marker = path.join(this.root, name, '.complete');
      if (fs.existsSync(marker)) out[name] = Number(fs.readFileSync(marker, 'utf8')) || 0;
    }
    return out;
  }

  state() {
    const jobs = {};
    for (const [repo, j] of this.jobs) jobs[repo] = { bytes: j.bytes, total: j.total, phase: j.phase };
    return { installed: this.installed(), jobs, errors: Object.fromEntries(this.errors) };
  }

  emit() { this.onChange(this.state()); }

  delete(repo) {
    this.cancel(repo);
    fs.rmSync(this.dir(repo), { recursive: true, force: true });
    this.errors.delete(repo);
    this.emit();
  }

  cancel(repo) {
    const j = this.jobs.get(repo);
    if (j) { j.cancelled = true; j.controller.abort(); }
  }

  /** Starts a download (no-op if one is already running for this model). */
  download(repo, estimate = 0) {
    if (this.jobs.has(repo)) return;
    const job = { controller: new AbortController(), bytes: 0, total: estimate, phase: 'downloading', cancelled: false };
    this.jobs.set(repo, job);
    this.errors.delete(repo);
    this.emit();
    this.run(repo, job).then(() => {
      this.jobs.delete(repo);
      this.emit();
    }, (e) => {
      this.jobs.delete(repo);
      if (!job.cancelled) this.errors.set(repo, String((e && e.message) || e));
      this.emit();
    });
  }

  async run(repo, job) {
    const zipFile = path.join(this.root, `${repo}.zip`);
    const tmp = path.join(this.root, `${repo}.partial`);
    fs.rmSync(tmp, { recursive: true, force: true });
    try {
      // 1. download the zip to disk (GitHub doesn't say how big it is, so the estimate is from the manifest)
      const res = await net.fetch(packUrl(repo), { signal: job.controller.signal, cache: 'no-store' });
      if (!res.ok) throw new Error(`Download failed (HTTP ${res.status}).`);
      const len = Number(res.headers.get('content-length')) || 0;
      if (len) job.total = len;
      const out = fs.createWriteStream(zipFile);
      let last = 0;
      const reader = res.body.getReader();
      try {
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          if (!out.write(value)) await new Promise((r) => out.once('drain', r));
          job.bytes += value.length;
          if (job.bytes - last > 1_000_000) { last = job.bytes; this.emit(); }
        }
      } finally {
        await new Promise((r) => out.end(r));
      }
      if (job.cancelled) throw new Error('Cancelled');

      // 2. unpack what the app uses
      job.phase = 'unpacking';
      this.emit();
      const written = await this.extract(zipFile, tmp, job);
      if (!written) throw new Error('The download was empty.');

      // 3. swap it in
      fs.rmSync(this.dir(repo), { recursive: true, force: true });
      fs.renameSync(tmp, this.dir(repo));
      fs.writeFileSync(path.join(this.dir(repo), '.complete'), String(written));
    } finally {
      fs.rmSync(zipFile, { force: true });
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  }

  extract(zipFile, dest, job) {
    return new Promise((resolve, reject) => {
      yauzl.open(zipFile, { lazyEntries: true, autoClose: true }, (err, zip) => {
        if (err) return reject(new Error('The download is damaged.'));
        let written = 0;
        zip.on('error', reject);
        zip.on('end', () => resolve(written));
        zip.on('entry', (e) => {
          if (job.cancelled) { zip.close(); return reject(new Error('Cancelled')); }
          // Entries look like "ds-1ch5-main/data/docs/X.json"; keep only data/ and what the app uses.
          const rel = e.fileName.slice(e.fileName.indexOf('/') + 1);
          if (e.fileName.endsWith('/') || !rel.startsWith('data/')) return zip.readEntry();
          const p = rel.slice('data/'.length);
          const target = path.join(dest, p);
          if (!wanted(p) || !target.startsWith(dest + path.sep)) return zip.readEntry();
          fs.mkdirSync(path.dirname(target), { recursive: true });
          zip.openReadStream(e, (err2, stream) => {
            if (err2) return reject(err2);
            const w = fs.createWriteStream(target);
            stream.on('error', reject);
            w.on('error', reject);
            w.on('finish', () => { written += e.uncompressedSize; zip.readEntry(); });
            stream.pipe(w);
          });
        });
        zip.readEntry();
      });
    });
  }
}

module.exports = { Packs, wanted };
