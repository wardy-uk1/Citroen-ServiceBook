// End-to-end smoke test: drives the real app with Playwright and saves screenshots to test-out/.
// Run with a display (e.g. `xvfb-run -a npm test`). SB_DATA=raw is set so documents come from
// raw.githubusercontent.com, for networks where github.io is blocked.
const { _electron: electron } = require('playwright');
const path = require('path');
const fs = require('fs');
const os = require('os');

const out = path.join(__dirname, '..', 'test-out');
const VIN = process.env.SB_TEST_VIN || 'VF73A9HC8EJ825012';

(async () => {
  fs.mkdirSync(out, { recursive: true });
  const userData = fs.mkdtempSync(path.join(os.tmpdir(), 'sb-test-'));
  const app = await electron.launch({
    executablePath: require('electron'),
    args: [path.join(__dirname, '..'), '--no-sandbox'],
    env: { ...process.env, SB_DATA: process.env.SB_DATA || 'raw', SB_USER_DATA: userData },
  });
  const errors = [];
  const win = await app.firstWindow();
  win.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
  win.on('console', (m) => { if (m.type() === 'error') errors.push(`console: ${m.text()}`); });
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

    step('My garage has the car');
    await win.evaluate(() => { location.hash = '#/'; });
    await win.waitForSelector('.car-card');
    await shot('5-home-garage');
    const saved = JSON.parse(fs.readFileSync(path.join(userData, 'garage.json'), 'utf8'));
    if (!saved.length || saved[0].vin !== VIN) throw new Error('Car was not saved to My garage');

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
    fs.rmSync(userData, { recursive: true, force: true });
  }
})();
