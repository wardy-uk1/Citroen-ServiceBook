// End-to-end smoke test: drives the real app with Playwright and saves screenshots to test-out/.
// Run with a display (e.g. `xvfb-run -a npm test`). SB_DATA=raw is set so documents come from
// raw.githubusercontent.com, for networks where github.io is blocked.
const { _electron: electron } = require('playwright');
const path = require('path');
const fs = require('fs');
const os = require('os');

const out = path.join(__dirname, '..', 'test-out');
const VIN = process.env.SB_TEST_VIN || 'VF73A9HC8EJ825012';
const OWNER = 'citroen-documentation-modern-backup';
const http = require('http');
const { execFileSync } = require('child_process');

// The offline test downloads a whole model. In CI (SB_DATA=pages) that's the real, smallest pack
// from GitHub; elsewhere a small pack is built from real files and served locally.
const REAL = process.env.SB_DATA === 'pages';
const PACK_LDP = REAL ? '2CX2' : '1CS9';

const raw = (repo, p) => execFileSync('curl', ['-sfL', '--retry', '6', '--retry-delay', '5', '--retry-all-errors', `https://raw.githubusercontent.com/${OWNER}/${repo}/main/data/${p}`], { maxBuffer: 64 << 20 });

/** Refs of the first system the car screen offers (same rules as the app), for the local pack. */
function firstLeafRefs(v) {
  const has = (d) => (v.leaves[d.id] && v.leaves[d.id].types.length) || (d.children || []).some(has);
  const top = v.domains.find(has);
  const mid = top.children.find(has);
  const leafOf = (d) => (!d.children || !d.children.length ? d : leafOf(d.children.find(has)));
  const leaf = (v.leaves[mid.id] && !mid.children.length) ? mid : leafOf(mid.children.find(has));
  return v.leaves[leaf.id].types.flatMap((t) => t.refs);
}

async function servePack(dir) {
  const repo = 'ds-1cs9';
  const files = ['vehicles/1CS9.json', 'variants/1CS9/default.json', 'dict/en_GB.json', 'dict/fr_FR.json', 'search/en_GB/1CS9.json'];
  const variant = JSON.parse(raw(repo, 'variants/1CS9/default.json'));
  for (const r of firstLeafRefs(variant)) files.push(`docs/${r}.json`);
  const root = path.join(dir, 'pack');
  for (const f of files) {
    const target = path.join(root, `${repo}-main`, 'data', f);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, raw(repo, f));
  }
  const zip = path.join(dir, `${repo}.zip`);
  execFileSync('python3', ['-c', 'import shutil,sys; shutil.make_archive(sys.argv[1][:-4], "zip", sys.argv[2])', zip, root]);
  const server = http.createServer((req, res) => {
    const f = path.join(dir, path.basename(req.url));
    if (!fs.existsSync(f)) { res.writeHead(404); return res.end(); }
    res.writeHead(200, { 'content-type': 'application/zip', 'content-length': fs.statSync(f).size });
    fs.createReadStream(f).pipe(res);
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  return { server, url: `http://127.0.0.1:${server.address().port}/{repo}.zip` };
}

/** A local copy of a few workshop-manuals.com pages (scripts/wm-fixture), so the Workshop manuals
 * screens and downloading can be tested without the live site. Unknown paths answer 404. */
async function serveWm() {
  const dir = path.join(__dirname, 'wm-fixture');
  const index = JSON.parse(fs.readFileSync(path.join(dir, 'index.json'), 'utf8'));
  const server = http.createServer((req, res) => {
    const e = index[req.url] || index[decodeURIComponent(req.url)];
    if (!e) { res.writeHead(404); return res.end(); }
    res.writeHead(200, { 'content-type': e.type || 'text/html' });
    res.end(fs.readFileSync(path.join(dir, e.file)));
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  return { server, url: `http://127.0.0.1:${server.address().port}` };
}

(async () => {
  fs.mkdirSync(out, { recursive: true });
  const userData = fs.mkdtempSync(path.join(os.tmpdir(), 'sb-test-'));
  const local = REAL ? null : await servePack(fs.mkdtempSync(path.join(os.tmpdir(), 'sb-pack-')));
  // CI reads the live workshop-manuals.com; elsewhere a local copy of a few pages
  const wmLocal = REAL ? null : await serveWm();
  const app = await electron.launch({
    executablePath: require('electron'),
    args: [path.join(__dirname, '..'), '--no-sandbox'],
    env: { ...process.env, SB_DATA: process.env.SB_DATA || 'raw', SB_USER_DATA: userData, ...(local ? { SB_PACK_URL: local.url } : {}), ...(wmLocal ? { SB_WM_SITE: wmLocal.url } : {}) },
  });
  const errors = [];
  const win = await app.firstWindow();
  win.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
  let offline = false; // while offline, files missing from the pack are expected to be unavailable (503)
  win.on('console', (m) => {
    if (m.type() !== 'error' || (offline && /status of 503/.test(m.text()))) return;
    // the local copy of the site has no manual pictures or fonts: those answer 404 in the reader
    const url = (m.location() || {}).url || '';
    if (wmLocal && /status of (404|503)/.test(m.text()) && /^sb:\/\/app\/wm\/.+\.(png|jpe?g|gif|svg|woff2?)(\?|$)/i.test(url)) return;
    errors.push(`console: ${m.text()} ${url}`);
  });
  await win.setViewportSize({ width: 1400, height: 900 });
  const shot = (name) => win.screenshot({ path: path.join(out, `${name}.png`) });
  const step = (s) => console.log(`• ${s}`);

  try {
    step('home');
    await win.waitForSelector('.hero');
    await win.waitForSelector('.model-grid .model');
    await shot('1-home');

    step(`VIN ${VIN}`);
    await win.fill('.vin-input', VIN);
    await win.click('text=Find my car');
    await win.waitForSelector('.choice', { timeout: 60000 });
    await shot('2-vin');

    step('open the first matching version');
    await win.click('.choice >> nth=0');
    await win.waitForSelector('.tree-item', { timeout: 60000 });

    step('open a system group and the first leaf');
    const group = win.locator('.tree-item.group').first();
    if (await group.count()) {
      await group.click();
      await win.click('.tree-item.leaf >> nth=0');
    } else {
      await win.click('.tree-item >> nth=0');
    }
    await win.waitForSelector('.doc-item', { timeout: 60000 });
    await shot('3-documents');

    step('open the first document');
    await win.click('.doc-item >> nth=0');
    await win.waitForFunction(() => {
      const n = document.querySelector('.doc-name');
      return n && n.textContent && n.textContent !== 'Loading…';
    }, null, { timeout: 60000 });
    const frame = win.frameLocator('.doc-frame');
    await frame.locator('#sb-root').waitFor();
    const docText = (await frame.locator('#sb-root').innerText()).slice(0, 120).replace(/\s+/g, ' ');
    console.log(`  document: ${await win.textContent('.doc-name')} | ${docText}`);
    await win.waitForTimeout(1500);
    await shot('4-document');

    step('click a number on the diagram: part card, copy, shop search');
    const docFrame = win.frameLocator('.doc-frame');
    const spot = await docFrame.locator('body').evaluate(() => {
      const a = document.querySelector('map[name="hotspots"] area');
      if (!a) return null;
      const c = a.getAttribute('coords').split(',').map(Number);
      const shape = a.getAttribute('shape');
      let x, y;
      if (shape === 'circle') { [x, y] = c; } else if (shape === 'rect') { x = (c[0] + c[2]) / 2; y = (c[1] + c[3]) / 2; }
      else { const xs = c.filter((_, i) => i % 2 === 0); const ys = c.filter((_, i) => i % 2 === 1); x = xs.reduce((p, q) => p + q) / xs.length; y = ys.reduce((p, q) => p + q) / ys.length; }
      return { x, y, rep: a.getAttribute('data-repere') };
    });
    if (!spot) throw new Error('This document has no clickable diagram numbers');
    await docFrame.locator('#idImage').click({ position: { x: spot.x, y: spot.y } });
    await docFrame.locator('#sb-card').waitFor();
    const cardText = (await docFrame.locator('#sb-card').innerText()).replace(/\s+/g, ' ');
    console.log(`  number ${spot.rep} → ${cardText.slice(0, 90)}`);
    await win.waitForTimeout(300);
    await shot('4a-part-card');
    await app.evaluate(({ shell }) => { global.__opened = []; shell.openExternal = async (u) => { global.__opened.push(u); }; });
    const firstPn = await docFrame.locator('#sb-card [data-copy]').first().getAttribute('data-copy');
    await docFrame.locator('#sb-card [data-copy]').first().click();
    await docFrame.locator('#sb-toast.show').waitFor();
    const clip = await app.evaluate(({ clipboard }) => clipboard.readText());
    if (clip !== firstPn) throw new Error(`Clipboard has "${clip}", expected "${firstPn}"`);
    await docFrame.locator('#sb-card .sb-shop:has-text("eBay")').first().click();
    await win.waitForTimeout(500);
    const opened = await app.evaluate(() => global.__opened);
    if (!opened.length || !opened[0].startsWith('https://www.ebay.co.uk/') || !opened[0].includes(firstPn)) throw new Error(`eBay search not opened: ${JSON.stringify(opened)}`);
    console.log(`  copied ${clip}; eBay search → ${opened[0]}`);
    await win.keyboard.press('Escape');
    await docFrame.locator('body').press('Escape');

    step('click a part number in the list to copy it');
    await app.evaluate(({ clipboard }) => clipboard.writeText(''));
    const listPn = docFrame.locator('.sb-partlist [data-pn]').nth(1);
    const want = await listPn.getAttribute('data-pn');
    await listPn.click();
    await win.waitForTimeout(400);
    const clip2 = await app.evaluate(({ clipboard }) => clipboard.readText());
    if (clip2 !== want) throw new Error(`Clipboard has "${clip2}", expected "${want}"`);
    console.log(`  copied ${clip2}`);

    step('save the document as a PDF');
    const pdfPath = path.join(out, 'document.pdf');
    fs.rmSync(pdfPath, { force: true });
    await app.evaluate(({ dialog, shell }, file) => {
      dialog.showSaveDialog = async () => ({ canceled: false, filePath: file });
      shell.showItemInFolder = () => {};
    }, pdfPath);
    await win.click('button[title="Save as PDF"]');
    for (let i = 0; i < 120 && !fs.existsSync(pdfPath); i++) await win.waitForTimeout(500);
    if (!fs.existsSync(pdfPath)) throw new Error('PDF was not written');
    const head = fs.readFileSync(pdfPath).subarray(0, 5).toString();
    console.log(`  PDF: ${fs.statSync(pdfPath).size} bytes, starts ${head}`);
    if (head !== '%PDF-') throw new Error('Not a PDF');

    step('print opens a preview of the pages');
    await win.click('button[title="Print"]');
    let preview = null;
    for (let i = 0; i < 180 && !preview; i++) {
      preview = app.windows().find((w) => /\.pdf$/.test(w.url())) || null;
      if (!preview) await win.waitForTimeout(500);
    }
    if (!preview) throw new Error('Print preview window did not open');
    await win.waitForTimeout(3000);
    const pv = await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows().map((w) => ({ url: w.webContents.getURL(), title: w.getTitle(), visible: w.isVisible() })));
    const p = pv.find((w) => /\.pdf$/.test(w.url));
    if (!p || !p.visible) throw new Error(`No print preview window: ${JSON.stringify(pv)}`);
    console.log(`  preview: "${p.title}"`);
    await preview.screenshot({ path: path.join(out, '4b-print-preview.png') });
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows().filter((w) => /\.pdf$/.test(w.webContents.getURL())).forEach((w) => w.close()));

    step('bookmark the document (with a note) and its system');
    await win.click('.doc-tools .icon-btn.star');
    await win.waitForSelector('.dialog');
    await win.fill('.dialog input.field', 'Torque 25 Nm');
    await win.click('.dialog .btn.primary');
    await win.waitForSelector('.doc-tools .icon-btn.star.on');
    await win.click('.system-head .icon-btn.star');
    await win.waitForSelector('.dialog');
    await win.click('.dialog .btn.primary');
    await win.waitForSelector('.system-head .icon-btn.star.on');
    await win.waitForSelector('.mark-row >> nth=1');
    const marks = await win.$$eval('.mark-row .tree-item.mark', (els) => els.map((e) => e.innerText.replace(/\s+/g, ' ').trim()));
    console.log(`  bookmarks: ${marks.join(' | ')}`);
    if (!marks.some((m) => m.includes('Torque 25 Nm'))) throw new Error('bookmark note missing');
    await shot('4c-bookmarks');
    step('a bookmark opens its document');
    await win.click('.tree-item.leaf >> nth=0').catch(() => {});
    await win.click('.mark-row .tree-item.mark:has(.mark-note)');
    await win.waitForSelector('.doc-tools .icon-btn.star.on');

    step('My garage has the car');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.waitForSelector('.car-card');
    await win.waitForSelector('.car-card .car-marks:has-text("2 bookmarks")');
    await shot('5-home-garage');
    const saved = JSON.parse(fs.readFileSync(path.join(userData, 'garage.json'), 'utf8'));
    if (!saved.length || saved[0].vin !== VIN) throw new Error('Car was not saved to My garage');

    step('service history: add a job with the next service due in a week');
    await win.click('.car-card .link:has-text("Service history")');
    await win.waitForSelector('.next-card');
    await win.click('button:has-text("Add job")');
    await win.waitForSelector('.job-form');
    await win.click('.job-form .chip:has-text("Full service")');
    await win.fill('.job-form input[inputmode="numeric"] >> nth=0', '85000');
    const inAWeek = new Date(Date.now() + 7 * 86400000).toISOString().slice(0, 10);
    await win.fill('.job-form input[type="date"] >> nth=1', inAWeek);
    await shot('6a-job-form');
    await win.click('.job-form button[type="submit"]');
    await win.waitForSelector('.job-title:has-text("Full service")');
    await win.waitForSelector('.due-big.soon');
    console.log(`  next service: ${await win.textContent('.due-big')}`);
    await shot('6b-history');
    await win.waitForFunction(() => true);
    for (let i = 0; i < 20; i++) {
      const st = JSON.parse(fs.readFileSync(path.join(userData, 'settings.json'), 'utf8'));
      if ((st.remindersSent || []).length) { console.log(`  reminder shown: ${st.remindersSent[0]}`); break; }
      if (i === 19) console.log('  (no notification service in this environment – reminder not marked as shown)');
      await win.waitForTimeout(250);
    }
    await win.evaluate(() => { location.hash = '#/'; });
    await win.waitForSelector('.car-card .due.soon');

    step('log a job from a document');
    await win.click('.car-card');
    await win.waitForSelector('.tree-item');
    await win.fill('.search-input', 'timing belt');
    await win.waitForSelector('.docs-body .doc-item');
    await win.click('.docs-body .doc-item >> nth=0');
    await win.waitForSelector('button:has-text("Log this job")');
    await win.waitForFunction(() => { const n = document.querySelector('.doc-name'); return n && !/Loading/.test(n.textContent); });
    await win.click('button:has-text("Log this job")');
    await win.waitForSelector('.doc-link');
    await win.click('.job-form button[type="submit"]');
    await win.waitForSelector('.job-sub:has-text("procedure attached")');
    const jobs = JSON.parse(fs.readFileSync(path.join(userData, 'services.json'), 'utf8'));
    if (jobs.length !== 2 || !jobs.some((j) => j.doc && j.doc.ref)) throw new Error('Jobs not saved as expected');

    step('back up, remove the car, restore');
    const backupPath = path.join(out, 'backup.json');
    await app.evaluate(({ dialog }, file) => {
      dialog.showSaveDialog = async () => ({ canceled: false, filePath: file });
      dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [file] });
    }, backupPath);
    await win.click('button[title="More"]');
    await win.click('.menu-item:has-text("Back up")');
    for (let i = 0; i < 40 && !fs.existsSync(backupPath); i++) await win.waitForTimeout(250);
    const backup = JSON.parse(fs.readFileSync(backupPath, 'utf8'));
    if (backup.app !== 'ServiceBook' || backup.cars.length !== 1 || backup.services.length !== 2) throw new Error('Backup content wrong');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.click('.car-card button[title="Remove from My garage"]');
    await win.click('.dialog button:has-text("Remove")');
    await win.waitForFunction(() => !document.querySelector('.car-card'));
    await win.click('button[title="More"]');
    await win.click('.menu-item:has-text("Restore")');
    await win.waitForSelector('.car-card .due.soon');
    console.log(`  restored: ${await win.textContent('.toast')}`);

    step('model screen filters');
    await win.click('.model-grid .model:has-text("C4 PICASSO (B78)")');
    await win.waitForSelector('.filters .chip', { timeout: 60000 });
    await win.click('.filters .chip >> nth=0');
    await shot('6-model');

    step('a model with one version opens straight away');
    await win.evaluate(() => { location.hash = '#/model/1CS9'; });
    await win.waitForSelector('.tree-item', { timeout: 60000 });
    if (!(await win.evaluate(() => location.hash)).startsWith('#/car/1CS9/')) throw new Error('AX did not open directly');
    await shot('7-single-version');

    step('search this car');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.click('.car-card');
    await win.waitForSelector('.search-input');
    await win.fill('.search-input', 'timming belt');
    await win.waitForSelector('.result-head', { timeout: 60000 });
    const firstHit = await win.textContent('.docs-body .doc-item .doc-item-title');
    console.log(`  "timming belt" → ${await win.locator('.docs-body .doc-item').count()} results, first: ${firstHit}`);
    if (!/timing belt/i.test(firstHit)) throw new Error('Search did not find the timing belt');
    await win.click('.docs-body .doc-item >> nth=0');
    await win.waitForFunction(() => { const n = document.querySelector('.doc-name'); return n && /timing belt/i.test(n.textContent); }, null, { timeout: 60000 });
    await shot('8-search');

    step('recent searches: shown when the box is empty, rerun, remove');
    await win.fill('.search-input', '');
    await win.waitForSelector('.recent-q:has-text("timming belt")');
    await shot('8a-recent');
    await win.click('.recent-q:has-text("timming belt")');
    await win.waitForSelector('.result-head', { timeout: 60000 });
    if ((await win.inputValue('.search-input')) !== 'timming belt') throw new Error('Recent search did not fill the box');
    const savedSearches = JSON.parse(fs.readFileSync(path.join(userData, 'settings.json'), 'utf8')).searchHistory;
    console.log(`  saved: ${JSON.stringify(savedSearches)}`);
    await win.fill('.search-input', '');
    await win.click('.recent-x[title*="timming belt"]');
    await win.waitForFunction(() => ![...document.querySelectorAll('.recent-q')].some((b) => b.textContent.includes('timming belt')));

    step(`download ${PACK_LDP} for offline use`);
    await win.evaluate(() => { location.hash = '#/downloads'; });
    const model = await win.evaluate((ldp) => new Promise((r) => {
      import('./js/lib.js').then(async ({ Catalog }) => { const c = await Catalog.load(); r(c.byLdp(ldp)); });
    }), PACK_LDP);
    const target = win.locator('.dl-row').filter({ hasText: model.name }).first();
    await target.locator('button:has-text("Download")').click();
    await win.waitForTimeout(800);
    await shot('9-downloading');
    await target.locator('text=/Downloaded ·/').waitFor({ timeout: 300000 });
    await shot('10-downloaded');
    if (!fs.existsSync(path.join(userData, 'packs', model.repo, '.complete'))) throw new Error('Pack not installed');

    step('read it with no internet');
    await app.evaluate(() => { process.env.SB_OFFLINE = '1'; });
    offline = true;
    await win.evaluate((ldp) => { location.hash = `#/model/${ldp}`; }, PACK_LDP);
    await win.waitForSelector('.tree-item, .choice', { timeout: 60000 });
    if (await win.locator('.choice').count() && !(await win.locator('.tree-item').count())) await win.click('.choice >> nth=0');
    await win.waitForSelector('.tree-item', { timeout: 60000 });
    if (!(await win.locator('.badge.ok').count())) throw new Error('Car screen does not say "Available offline"');
    const g = win.locator('.tree-item.group').first();
    if (await g.count()) { await g.click(); await win.click('.tree-item.leaf >> nth=0'); } else await win.click('.tree-item >> nth=0');
    await win.waitForSelector('.doc-item', { timeout: 60000 });
    await win.click('.doc-item >> nth=0');
    await win.waitForFunction(() => { const n = document.querySelector('.doc-name'); return n && n.textContent && !/Loading|Not available/.test(n.textContent); }, null, { timeout: 60000 });
    console.log(`  offline document: ${await win.textContent('.doc-name')}`);
    await shot('11-offline-document');
    const offlineTitle = (await win.textContent('.doc-name')).split(/\s+/)[0];
    await win.fill('.search-input', offlineTitle);
    await win.waitForSelector('.result-head', { timeout: 60000 });
    console.log(`  offline search "${offlineTitle}" → ${await win.locator('.docs-body .doc-item').count()} results`);

    step('parts search: part number → diagram, name → part numbers');
    const offFrame = win.frameLocator('.doc-frame');
    const offDocTitle = (await win.textContent('.doc-name')).trim();
    const pnEl = offFrame.locator('.sb-partlist [data-pn]').first();
    if (!(await pnEl.count())) throw new Error(`"${offDocTitle}" has no part numbers to test with`);
    const shownPn = (await pnEl.textContent()).replace(/^RP\s*/, '').trim(); // e.g. "98 047 468 80": spaces must not matter
    const partName = (await offFrame.locator('.sb-partlist .coldesi .desi').first().textContent()).trim();
    await win.fill('.search-input', shownPn);
    await win.waitForSelector('.part-hit', { timeout: 180000 });
    await win.waitForFunction(() => !document.querySelector('.parts-progress .spin'), null, { timeout: 180000 });
    const where = await win.textContent('.part-hit .part-hit-where');
    console.log(`  "${shownPn}" → ${await win.textContent('.part-hit .part-hit-name')} | ${where}`);
    if (!where.includes(offDocTitle)) throw new Error(`Part number search should point to "${offDocTitle}", got "${where}"`);
    await shot('11a-part-number-search');
    const word = partName.split(/\s+/)[0].toLowerCase();
    await win.fill('.search-input', word);
    await win.waitForFunction((w) => [...document.querySelectorAll('.part-hit .part-hit-name')].some((n) => n.textContent.toLowerCase().includes(w)), word, { timeout: 60000 });
    console.log(`  "${word}" → ${await win.locator('.part-hit').count()} parts, e.g. ${await win.textContent('.part-hit .part-pn')}`);
    await win.click('.part-hit >> nth=0');
    await win.waitForFunction(() => { const n = document.querySelector('.doc-name'); return n && !/Loading/.test(n.textContent); }, null, { timeout: 60000 });
    await offFrame.locator('.sb-partlist tr.sb-hl').first().waitFor({ timeout: 20000 });
    console.log('  opened the diagram with the part highlighted');
    await shot('11b-part-name-search');
    await app.evaluate(() => { delete process.env.SB_OFFLINE; });
    offline = false;

    step('workshop manuals: every make → Citroën → C4 Picasso → B78 manual');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.click('.wm-entry');
    await win.waitForSelector('.model-grid .model', { timeout: 60000 });
    console.log(`  ${await win.locator('.model-grid .model').count()} makes`);
    await shot('12-wm-makes');
    await win.click('.model-grid .model:has-text("Citroën")');
    await win.waitForSelector('.wm-row', { timeout: 60000 });
    await win.click('.wm-row:has-text("C4 Picasso")');
    await win.click('.wm-sub .wm-row:has-text("B78")');
    const wmFrame = win.frameLocator('.wm-frame');
    await wmFrame.locator('.chap__line').first().waitFor({ timeout: 60000 });
    await win.waitForFunction(() => !/Loading/.test(document.querySelector('.bar h1').textContent), null, { timeout: 30000 });
    console.log(`  reader: ${await win.textContent('.bar h1')} | ${await win.textContent('.bar .subtitle')}`);
    if (await wmFrame.locator('#wm-root .adsbygoogle, #wm-root .ad-wrap, #wm-root script').count()) throw new Error('The reader should show no ads or scripts');
    await shot('13-wm-index');
    step('a page of the manual, and its link back into the app');
    await wmFrame.locator('.chap__line a[data-path]').first().click();
    await wmFrame.locator('.wm-doc').waitFor({ timeout: 60000 });
    console.log(`  page: ${await win.textContent('.bar h1')}`);
    await shot('14-wm-page');
    step('save the page with a note');
    await win.click('.bar .icon-btn.star');
    await win.waitForSelector('.dialog');
    await win.fill('.dialog input.field', 'Oil 3.75 L with filter');
    await win.click('.dialog .btn.primary');
    await win.waitForSelector('.bar .icon-btn.star.on');
    if (wmLocal) {
      step('download the manual (local copy of the site)');
      await win.click('.bar button:has-text("Download manual")');
      await win.click('.dialog .btn.primary');
      await win.waitForSelector('.bar button:has-text("Downloaded")', { timeout: 180000 });
      const marker = fs.readdirSync(path.join(userData, 'wm')).find((d) => fs.existsSync(path.join(userData, 'wm', d, '.complete')));
      if (!marker) throw new Error('Manual not downloaded');
      console.log(`  downloaded: ${JSON.parse(fs.readFileSync(path.join(userData, 'wm', marker, '.complete'), 'utf8')).pages} pages listed`);
      step('read the downloaded manual with the site gone');
      wmLocal.server.close();
      await win.evaluate(() => { location.hash = '#/wm'; });
      await win.waitForSelector('.wm-row:has-text("works offline")', { timeout: 30000 });
      if (!(await win.locator('.wm-row:has-text("Oil 3.75 L")').count())) throw new Error('Saved page missing from Workshop manuals');
      await win.click('.wm-row:has-text("Oil 3.75 L")');
      await wmFrame.locator('.wm-doc').waitFor({ timeout: 30000 });
      console.log(`  offline page: ${await win.textContent('.bar h1')}`);
      await shot('15-wm-offline');
    }

    step('start with Windows: on by default; closing hides to the tray');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.click('button[title="More"]');
    const check = win.locator('.menu-check');
    if ((await check.getAttribute('aria-checked')) !== 'true') throw new Error('Start with Windows is not on by default');
    await shot('12-menu');
    await win.keyboard.press('Escape');
    await win.mouse.click(5, 300);
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].close());
    await win.waitForTimeout(500);
    const afterClose = await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows().map((w) => w.isVisible()));
    if (afterClose.length !== 1 || afterClose[0]) throw new Error(`Closing should hide the window, got ${JSON.stringify(afterClose)}`);
    await app.evaluate(({ BrowserWindow }) => { const w = BrowserWindow.getAllWindows()[0]; w.show(); });
    console.log('  closed → hidden in the tray, still running');

    step('turn it off and on again');
    await win.click('button[title="More"]');
    await win.click('.menu-check');
    await win.waitForTimeout(300);
    if (JSON.parse(fs.readFileSync(path.join(userData, 'background.json'), 'utf8')).enabled !== false) throw new Error('Setting not saved as off');
    await win.click('button[title="More"]');
    if ((await win.locator('.menu-check').getAttribute('aria-checked')) !== 'false') throw new Error('Menu tick did not clear');
    await win.click('.menu-check');
    await win.waitForTimeout(300);
    if (JSON.parse(fs.readFileSync(path.join(userData, 'background.json'), 'utf8')).enabled !== true) throw new Error('Setting not saved as on');

    step('dark mode');
    await win.emulateMedia({ colorScheme: 'dark' });
    await win.evaluate(() => { location.hash = '#/'; });
    await win.waitForSelector('.car-card');
    await win.click('.car-card');
    await win.waitForSelector('.tree-item');
    await shot('8-dark');

    if (errors.length) throw new Error(`Errors in the page:\n${errors.join('\n')}`);
    console.log('PASS');
  } catch (e) {
    await shot('failure').catch(() => {});
    console.error('FAIL:', e.message);
    if (errors.length) console.error(errors.join('\n'));
    process.exitCode = 1;
  } finally {
    await app.close();
    if (local) local.server.close();
  }
  if (!process.exitCode) {
    step('starting hidden (as Windows does at sign-in) shows no window but keeps running');
    const hiddenApp = await electron.launch({
      executablePath: require('electron'),
      args: [path.join(__dirname, '..'), '--no-sandbox'],
      env: { ...process.env, SB_DATA: process.env.SB_DATA || 'raw', SB_USER_DATA: userData, SB_START_HIDDEN: '1' },
    });
    try {
      const w = await hiddenApp.firstWindow();
      await w.waitForSelector('.hero');
      const vis = await hiddenApp.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows().map((x) => x.isVisible()));
      if (vis.length !== 1 || vis[0]) throw new Error(`Expected one hidden window, got ${JSON.stringify(vis)}`);
      console.log('  started hidden, page loaded (reminders run)');
      console.log('PASS (hidden start)');
    } catch (e) {
      console.error('FAIL:', e.message);
      process.exitCode = 1;
    } finally {
      await hiddenApp.close();
    }
  }
  {
    fs.rmSync(userData, { recursive: true, force: true });
  }
})();
