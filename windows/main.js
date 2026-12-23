// ServiceBook for Windows – main process.
// Serves the app and the documentation through a private sb:// scheme, so documents
// come from an offline download when there is one and from the online backup otherwise.
const { app, BrowserWindow, protocol, net, ipcMain, dialog, shell, Menu, Notification } = require('electron');
const path = require('path');
const fs = require('fs');
const { Packs } = require('./packs');
const { Workshop } = require('./wm');

const APP_DIR = path.join(__dirname, 'app');
const OWNER = 'citroen-documentation-modern-backup';
// SB_DATA=raw reads the backup through raw.githubusercontent.com (used by tests where github.io is blocked).
const dataUrl = (repo, p) => process.env.SB_DATA === 'raw'
  ? `https://raw.githubusercontent.com/${OWNER}/${repo}/main/data/${p}`
  : `https://${OWNER}.github.io/${repo}/data/${p}`;

protocol.registerSchemesAsPrivileged([
  { scheme: 'sb', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } },
]);

if (process.env.SB_USER_DATA) app.setPath('userData', process.env.SB_USER_DATA);
// UK English throughout (dates as day/month/year), to match miles, £ and the V5C wording.
app.commandLine.appendSwitch('lang', 'en-GB');
const userDir = () => app.getPath('userData');
const packsDir = () => path.join(userDir(), 'packs');

const MIME = {
  '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.avif': 'image/avif', '.gif': 'image/gif',
  '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.ico': 'image/x-icon',
};
const fileResponse = (file) => new Response(fs.createReadStream(file), {
  headers: { 'content-type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream' },
});
const notFound = (msg = 'Not found') => new Response(msg, { status: 404, headers: { 'content-type': 'text/plain' } });

/** Offline copy of a data file, if that model has been downloaded. */
let packs = null;
let workshop = null;
function packFile(repo, p) {
  const root = path.join(packsDir(), repo);
  if (!fs.existsSync(path.join(root, '.complete'))) return null;
  const f = path.join(root, p);
  return f.startsWith(root + path.sep) && fs.existsSync(f) ? f : null;
}

async function serve(request) {
  const url = new URL(request.url);
  const p = decodeURIComponent(url.pathname);
  // sb://app/data/<repo>/data/<path> → documentation
  const m = p.match(/^\/data\/([a-z0-9-]+)\/data\/(.+)$/);
  if (m) {
    const [, repo, rel] = m;
    const local = packFile(repo, rel);
    if (local) return fileResponse(local);
    try {
      if (process.env.SB_OFFLINE) throw new Error('offline (test)');
      const r = await net.fetch(dataUrl(repo, rel));
      if (!r.ok) return notFound(`HTTP ${r.status}`);
      return new Response(r.body, { headers: { 'content-type': MIME[path.extname(rel).toLowerCase()] || 'application/octet-stream' } });
    } catch (e) {
      return new Response('Offline', { status: 503, headers: { 'content-type': 'text/plain' } });
    }
  }
  // sb://app/wm/<site path> → workshop-manuals.com (a downloaded manual, or the live site)
  if (p.startsWith('/wm/') && workshop) {
    try {
      const r = await workshop.fetch(url.pathname.slice(3) + url.search);
      return new Response(r.body, { headers: { 'content-type': r.mime || 'text/html' } });
    } catch (e) {
      return new Response(e.status ? `HTTP ${e.status}` : 'Offline', { status: e.status || 503, headers: { 'content-type': 'text/plain' } });
    }
  }
  // Everything else is the app itself.
  const file = path.normalize(path.join(APP_DIR, p === '/' ? 'index.html' : p));
  if (!file.startsWith(APP_DIR) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) return notFound();
  return fileResponse(file);
}

// ------------------------------------------------------------------- storage --
// Small JSON files in the user's app-data folder (My garage, settings…).
const storeFile = (name) => path.join(userDir(), `${name.replace(/[^a-z0-9-]/gi, '')}.json`);
ipcMain.handle('store:get', (_e, name) => {
  try { return JSON.parse(fs.readFileSync(storeFile(name), 'utf8')); } catch { return null; }
});
ipcMain.handle('store:set', (_e, name, value) => {
  const f = storeFile(name);
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f + '.tmp', JSON.stringify(value, null, 1));
  fs.renameSync(f + '.tmp', f);
  return true;
});

// ---------------------------------------------------------------- documents --
/** The document on its own, in light colours, as an A4 PDF (rendered in an invisible window). */
async function renderPdf(o) {
  const off = new BrowserWindow({ show: false, width: 900, height: 1200 });
  try {
    const q = new URLSearchParams({ base: o.base, ldp: o.ldp, variant: o.variant || '', ref: o.ref, theme: 'light', lang: 'en_GB' });
    await off.loadURL(`sb://app/shared/renderer/doc.html?${q}`);
    const ready = off.webContents.executeJavaScript(`new Promise(resolve => {
      const pics = () => Promise.all([...document.images].map(i => i.complete ? 0 : new Promise(x => { i.onload = i.onerror = x; })));
      const check = () => document.querySelector('.sb-status') ? setTimeout(check, 200) : pics().then(resolve);
      check();
    })`);
    const timeout = new Promise((_, reject) => setTimeout(() => reject(new Error('The document took too long to load.')), 60000));
    await Promise.race([ready, timeout]);
    return await off.webContents.printToPDF({ printBackground: true, pageSize: 'A4' });
  } finally {
    off.destroy();
  }
}
const safeName = (o) => String(o.title || o.ref).replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 100) || 'document';

ipcMain.handle('doc:pdf', async (e, o) => {
  const res = await dialog.showSaveDialog(BrowserWindow.fromWebContents(e.sender), {
    title: 'Save as PDF', defaultPath: path.join(app.getPath('documents'), `${safeName(o)}.pdf`),
    filters: [{ name: 'PDF', extensions: ['pdf'] }],
  });
  if (res.canceled || !res.filePath) return null;
  fs.writeFileSync(res.filePath, await renderPdf(o));
  shell.showItemInFolder(res.filePath);
  return res.filePath;
});

// Printing straight from the page gives Windows' dialog with no preview (and the screen's dark
// colours). Instead show the exact A4 pages in a preview window, printed from its own toolbar.
ipcMain.handle('doc:print', async (e, o) => {
  const pdf = await renderPdf(o);
  const dir = path.join(app.getPath('temp'), 'ServiceBook-print');
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${safeName(o)}-${Date.now()}.pdf`);
  fs.writeFileSync(file, pdf);
  const parent = BrowserWindow.fromWebContents(e.sender);
  const preview = new BrowserWindow({
    parent, width: 980, height: Math.min(1100, parent ? parent.getBounds().height : 1000),
    title: `Print preview – ${o.title || o.ref}`, autoHideMenuBar: true, backgroundColor: '#525659',
    icon: path.join(__dirname, 'build', 'icon.png'),
    webPreferences: { plugins: true, contextIsolation: true, sandbox: true },
  });
  preview.on('page-title-updated', (ev) => ev.preventDefault());
  preview.on('closed', () => fs.rmSync(file, { force: true }));
  await preview.loadURL(require('url').pathToFileURL(file).href);
  return true;
});

// ------------------------------------------------------------ offline packs --
const broadcast = (channel, value) => BrowserWindow.getAllWindows().forEach((w) => w.webContents.send(channel, value));
ipcMain.handle('packs:state', () => packs.state());
ipcMain.handle('wm:state', () => workshop.state());
ipcMain.handle('wm:download', (_e, root, title) => { workshop.download(root, title); return true; });
ipcMain.handle('wm:cancel', (_e, root) => workshop.cancel(root));
ipcMain.handle('wm:delete', (_e, root) => workshop.remove(root));
ipcMain.handle('packs:download', (_e, repo, estimate) => packs.download(repo, estimate));
ipcMain.handle('packs:cancel', (_e, repo) => packs.cancel(repo));
ipcMain.handle('packs:delete', (_e, repo) => packs.delete(repo));
ipcMain.handle('packs:folder', () => shell.openPath(packsDir()));

// ------------------------------------------------------------------- backup --
ipcMain.handle('backup:save', async (e, json, name) => {
  const res = await dialog.showSaveDialog(BrowserWindow.fromWebContents(e.sender), {
    title: 'Back up ServiceBook', defaultPath: path.join(app.getPath('documents'), name),
    filters: [{ name: 'ServiceBook backup', extensions: ['json'] }],
  });
  if (res.canceled || !res.filePath) return null;
  fs.writeFileSync(res.filePath, JSON.stringify(json, null, 2));
  return res.filePath;
});
ipcMain.handle('backup:open', async (e) => {
  const res = await dialog.showOpenDialog(BrowserWindow.fromWebContents(e.sender), {
    title: 'Restore from backup', properties: ['openFile'],
    filters: [{ name: 'ServiceBook backup', extensions: ['json'] }, { name: 'All files', extensions: ['*'] }],
  });
  if (res.canceled || !res.filePaths.length) return null;
  try { return JSON.parse(fs.readFileSync(res.filePaths[0], 'utf8')); } catch { throw new Error('That isn’t a ServiceBook backup.'); }
});

// ------------------------------------------------------------ notifications --
ipcMain.handle('notify', (e, title, body) => {
  if (!Notification.isSupported()) return false;
  const win = BrowserWindow.fromWebContents(e.sender);
  const n = new Notification({ title, body, icon: path.join(__dirname, 'build', 'icon.png') });
  n.on('click', () => { if (win && !win.isDestroyed()) { if (win.isMinimized()) win.restore(); win.focus(); } });
  n.show();
  return true;
});

ipcMain.handle('open:external', (_e, url) => {
  if (/^https:\/\//.test(url)) shell.openExternal(url);
});

// ------------------------------------------------------------------ updates --
let updater = null;
let updateState = { state: 'idle' };
function sendUpdate(win, s) {
  updateState = s;
  if (win && !win.isDestroyed()) win.webContents.send('update:state', s);
}
function setupUpdates(win) {
  if (!app.isPackaged) { updateState = { state: 'dev' }; return; }
  try {
    updater = require('electron-updater').autoUpdater;
  } catch (e) {
    return;
  }
  updater.autoDownload = true;
  updater.autoInstallOnAppQuit = true;
  updater.on('checking-for-update', () => sendUpdate(win, { state: 'checking' }));
  updater.on('update-not-available', () => sendUpdate(win, { state: 'none' }));
  updater.on('update-available', (i) => sendUpdate(win, { state: 'downloading', version: i.version, percent: 0 }));
  updater.on('download-progress', (p) => sendUpdate(win, { state: 'downloading', version: updateState.version, percent: Math.round(p.percent) }));
  updater.on('update-downloaded', (i) => sendUpdate(win, { state: 'ready', version: i.version, notes: typeof i.releaseNotes === 'string' ? i.releaseNotes : '' }));
  updater.on('error', (e) => sendUpdate(win, { state: 'error', message: String((e && e.message) || e).split('\n')[0] }));
  setTimeout(() => updater.checkForUpdates().catch(() => {}), 5000);
}
ipcMain.handle('update:state', () => updateState);
ipcMain.handle('update:check', () => {
  if (!updater) return updateState;
  updater.checkForUpdates().catch(() => {});
  return { state: 'checking' };
});
ipcMain.handle('update:install', () => { if (updater) updater.quitAndInstall(); });
ipcMain.handle('app:info', () => ({ version: app.getVersion(), packaged: app.isPackaged, userData: userDir() }));

// ------------------------------------------------------------------- window --
// ServiceBook can start with Windows, hidden in the system tray, so service reminders arrive
// even when it hasn't been opened. Closing the window then hides it to the tray; Quit is in
// the tray menu. Both are controlled by one setting ("Start with Windows"), on by default.
const HIDDEN_ARG = '--hidden';
const startedHidden = process.argv.includes(HIDDEN_ARG) || process.env.SB_START_HIDDEN === '1';
const bgFile = () => path.join(userDir(), 'background.json');
function background() {
  try { return JSON.parse(fs.readFileSync(bgFile(), 'utf8')).enabled !== false; } catch { return true; }
}
function setBackground(enabled) {
  fs.mkdirSync(userDir(), { recursive: true });
  fs.writeFileSync(bgFile(), JSON.stringify({ enabled }));
  applyLoginItem(enabled);
  if (enabled) createTray(); else if (tray) { tray.destroy(); tray = null; }
  return enabled;
}
function applyLoginItem(enabled) {
  // Only the installed program registers itself (not a copy run from source).
  if (process.platform !== 'win32' || !app.isPackaged) return;
  app.setLoginItemSettings({ openAtLogin: enabled, path: process.execPath, args: [HIDDEN_ARG] });
}
ipcMain.handle('background:get', () => background());
ipcMain.handle('background:set', (_e, enabled) => setBackground(!!enabled));

let mainWindow = null;
let tray = null;
let quitting = false;
let toldAboutTray = false;

function showWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) mainWindow = createWindow(true);
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

function createTray() {
  if (tray) return;
  const { Tray, nativeImage } = require('electron');
  const img = nativeImage.createFromPath(path.join(__dirname, 'build', 'icon.png')).resize({ width: 16, height: 16 });
  tray = new Tray(img);
  tray.setToolTip('ServiceBook');
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open ServiceBook', click: showWindow },
    { type: 'separator' },
    { label: 'Quit ServiceBook', click: () => { quitting = true; app.quit(); } },
  ]));
  tray.on('click', showWindow);
}

function createWindow(show) {
  const win = new BrowserWindow({
    width: 1400, height: 900, minWidth: 820, minHeight: 560,
    title: 'ServiceBook',
    show,
    backgroundColor: '#f6f7f9',
    icon: path.join(__dirname, 'build', 'icon.png'),
    autoHideMenuBar: true,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true },
  });
  // Links to the web open in the browser, not inside the app.
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('sb://app/')) e.preventDefault(); });
  // With "Start with Windows" on, closing only hides the window so reminders keep coming.
  win.on('close', (e) => {
    if (quitting || !background()) return;
    e.preventDefault();
    win.hide();
    if (!toldAboutTray && Notification.isSupported()) {
      toldAboutTray = true;
      new Notification({ title: 'ServiceBook is still running', body: 'It’s in the system tray, so service reminders still arrive. Right-click its icon to quit.', icon: path.join(__dirname, 'build', 'icon.png') }).show();
    }
  });
  win.loadURL('sb://app/index.html');
  setupUpdates(win);
  return win;
}

// One copy at a time: starting it again just brings the window back.
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', showWindow);
  app.on('before-quit', () => { quitting = true; });

  app.whenReady().then(() => {
    packs = new Packs(packsDir(), (s) => broadcast('packs:state', s));
    workshop = new Workshop(path.join(userDir(), 'wm'),
      `ServiceBook/${app.getVersion()} (Windows; +https://github.com/wardy-uk1/Citroen-ServiceBook)`, (s) => broadcast('wm:state', s));
    if (process.platform === 'win32') app.setAppUserModelId('dev.vantara.servicebook'); // for notifications
    protocol.handle('sb', serve);
    Menu.setApplicationMenu(null);
    const bg = background();
    applyLoginItem(bg); // keeps the Windows start-up entry in step (and pointing at the current version)
    if (bg) createTray();
    mainWindow = createWindow(!(startedHidden && bg));
    app.on('activate', showWindow);
  });

  app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
}
