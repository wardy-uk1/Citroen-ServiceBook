// The small, fixed set of things the app page may ask the main process to do.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('sbHost', {
  info: () => ipcRenderer.invoke('app:info'),
  store: {
    get: (name) => ipcRenderer.invoke('store:get', name),
    set: (name, value) => ipcRenderer.invoke('store:set', name, value),
  },
  savePdf: (o) => ipcRenderer.invoke('doc:pdf', o),
  printDoc: (o) => ipcRenderer.invoke('doc:print', o),
  packs: {
    state: () => ipcRenderer.invoke('packs:state'),
    download: (repo, estimate) => ipcRenderer.invoke('packs:download', repo, estimate),
    cancel: (repo) => ipcRenderer.invoke('packs:cancel', repo),
    remove: (repo) => ipcRenderer.invoke('packs:delete', repo),
    openFolder: () => ipcRenderer.invoke('packs:folder'),
    onState: (fn) => ipcRenderer.on('packs:state', (_e, s) => fn(s)),
  },
  wm: {
    state: () => ipcRenderer.invoke('wm:state'),
    download: (root, title) => ipcRenderer.invoke('wm:download', root, title),
    cancel: (root) => ipcRenderer.invoke('wm:cancel', root),
    remove: (root) => ipcRenderer.invoke('wm:delete', root),
    onState: (fn) => ipcRenderer.on('wm:state', (_e, s) => fn(s)),
  },
  openExternal: (url) => ipcRenderer.invoke('open:external', url),
  backup: {
    save: (json, name) => ipcRenderer.invoke('backup:save', json, name),
    open: () => ipcRenderer.invoke('backup:open'),
  },
  notify: (title, body) => ipcRenderer.invoke('notify', title, body),
  background: {
    get: () => ipcRenderer.invoke('background:get'),
    set: (enabled) => ipcRenderer.invoke('background:set', enabled),
  },
  update: {
    state: () => ipcRenderer.invoke('update:state'),
    check: () => ipcRenderer.invoke('update:check'),
    install: () => ipcRenderer.invoke('update:install'),
    onState: (fn) => ipcRenderer.on('update:state', (_e, s) => fn(s)),
  },
});
