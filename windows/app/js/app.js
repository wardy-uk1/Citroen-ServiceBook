// ServiceBook for Windows – screens and navigation.
import { Catalog, Library, VinDecoder, Keys, dataBase } from './lib.js';
import { Garage, Settings } from './store.js';
import { h, clear, icon, iconButton, spinner, message, toast, dialog, mb } from './ui.js';
import { SearchIndex } from './search.js';

const host = window.sbHost;
const S = {}; // app-wide singletons: catalog, library, vin, garage, settings, info, packs

// Offline packs: { installed: {repo: bytes}, jobs: {repo: {bytes,total,phase}}, errors: {repo: msg} }
const packWatchers = new Set();
const onPacks = (fn) => { packWatchers.add(fn); view.addEventListener('detach', () => packWatchers.delete(fn), { once: true }); };
const isOffline = (m) => !!(S.packs.installed[m.repo]);
function startDownload(m) {
  host.packs.download(m.repo, m.bytes);
  toast(`Downloading ${m.name} (about ${mb(m.bytes)}). You can keep using ServiceBook.`);
}
/** "Download for offline" / progress / "Available offline" button for one model. */
function packButton(m) {
  const el = h('span.pack-btn');
  const draw = () => {
    const job = S.packs.jobs[m.repo];
    if (job) {
      const pct = job.total ? Math.min(99, Math.round((job.bytes / job.total) * 100)) : 0;
      clear(el, h('button.btn.small', { type: 'button', title: 'Cancel download', onclick: () => host.packs.cancel(m.repo) },
        job.phase === 'unpacking' ? 'Unpacking…' : `Downloading ${pct}%`, ' ✕'));
    } else if (isOffline(m)) {
      clear(el, h('span.badge.ok', icon('check'), 'Available offline'));
    } else {
      clear(el, h('button.btn.small', { type: 'button', onclick: () => startDownload(m) }, icon('download'), `Download for offline (${mb(m.bytes)})`));
    }
  };
  draw();
  onPacks(draw);
  return el;
}

// -------------------------------------------------------------------- router --
// #/                     home
// #/vin/<VIN>            decode a VIN and pick the version
// #/model/<ldp>          pick a version by engine/body/gearbox
// #/car/<ldp>/<key>?fct=<leaf>&doc=<ref>   the car's systems, documents and the open document
const view = document.getElementById('view');
const bar = document.getElementById('bar');
let current = null; // { name, ldp, key, screen } – the car screen updates in place

function parseHash() {
  const raw = location.hash.replace(/^#\/?/, '');
  const [pathPart, query = ''] = raw.split('?');
  const parts = pathPart.split('/').filter(Boolean).map(decodeURIComponent);
  return { parts, q: new URLSearchParams(query) };
}
export function go(path, replace = false) {
  const url = `#/${path}`;
  if (replace) history.replaceState(null, '', url); else location.hash = url;
  if (replace) route();
}
const back = () => (history.length > 1 ? history.back() : go(''));

function route() {
  const { parts, q } = parseHash();
  const [name = '', a, b] = parts;
  if (name === 'car' && current && current.name === 'car' && current.ldp === a && current.key === b) {
    current.screen.update(q);
    return;
  }
  view.dispatchEvent(new Event('detach')); // let the old screen clean up
  current = null;
  window.scrollTo(0, 0);
  if (name === 'vin') return vinScreen(a || '');
  if (name === 'model') return modelScreen(a);
  if (name === 'downloads') return downloadsScreen();
  if (name === 'car') {
    current = { name: 'car', ldp: a, key: b, screen: carScreen(a, Keys.fromFile(b)) };
    current.screen.update(q);
    return;
  }
  return homeScreen();
}

/** The top bar: back button, title, subtitle and actions. */
function setBar({ title, subtitle, backTo = true, actions = [] }) {
  clear(bar,
    backTo ? iconButton('back', 'Back', () => (typeof backTo === 'function' ? backTo() : back())) : h('span.logo', icon('car')),
    h('div.titles', h('h1', title), subtitle ? h('div.subtitle', subtitle) : null),
    h('div.actions', actions, menuButton()));
  document.title = title === 'ServiceBook' ? 'ServiceBook' : `${title} – ServiceBook`;
}

function menuButton() {
  const wrap = h('div.menu-wrap');
  const btn = iconButton('more', 'More', () => {
    if (wrap.querySelector('.menu')) return closeMenu();
    const item = (label, fn) => h('button.menu-item', { type: 'button', onclick: () => { closeMenu(); fn(); } }, label);
    const menu = h('div.menu', { role: 'menu' },
      item('Check for updates', checkUpdates),
      item('About ServiceBook', about));
    wrap.appendChild(menu);
    setTimeout(() => document.addEventListener('click', closeMenu, { once: true }), 0);
  });
  const closeMenu = () => { const m = wrap.querySelector('.menu'); if (m) m.remove(); };
  wrap.appendChild(btn);
  return wrap;
}

async function about() {
  await dialog({
    title: 'ServiceBook',
    body: h('div',
      h('p', `Version ${S.info.version}`),
      h('p', 'Citroën workshop documentation in English: repair procedures, parts diagrams and labour times, with VIN search.'),
      h('p.small', 'Unofficial and non-commercial. The documentation belongs to Citroën / Stellantis and is read from the community backup.')),
  });
}

// ------------------------------------------------------------------- updates --
const banner = document.getElementById('banner');
let manualCheck = false;
function showUpdate(s) {
  if (s.state === 'ready') {
    clear(banner,
      h('span', `ServiceBook ${s.version} is ready to install.`),
      h('button.btn.primary', { type: 'button', onclick: () => host.update.install() }, 'Restart and update'),
      h('button.btn', { type: 'button', onclick: () => clear(banner) }, 'Later'));
  } else if (s.state === 'downloading' && manualCheck) {
    clear(banner, h('span', `Downloading ServiceBook ${s.version || ''}… ${s.percent || 0}%`));
  } else if (manualCheck && s.state === 'none') {
    manualCheck = false; clear(banner); toast(`You’re up to date (version ${S.info.version}).`);
  } else if (manualCheck && s.state === 'error') {
    manualCheck = false; clear(banner); toast(`Couldn’t check for updates: ${s.message}`);
  }
}
async function checkUpdates() {
  const s = await host.update.state();
  if (s.state === 'dev') return toast('Updates are checked in the installed app.');
  if (s.state === 'ready') return showUpdate(s);
  manualCheck = true;
  toast('Checking for updates…', 2000);
  await host.update.check();
}

// ---------------------------------------------------------------------- home --
function homeScreen() {
  setBar({ title: 'ServiceBook', subtitle: 'Citroën workshop documentation', backTo: false,
    actions: [h('button.btn.small', { type: 'button', onclick: () => go('downloads') }, icon('download'), 'Offline downloads')] });
  const vinInput = h('input.field.vin-input', {
    type: 'text', placeholder: 'e.g. VF73A9HC8EJ825012', maxlength: 24, spellcheck: 'false', autocomplete: 'off',
    'aria-label': 'VIN', value: S.settings.get('lastVin', ''),
    oninput: (e) => { e.target.value = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 17); },
    onkeydown: (e) => { if (e.key === 'Enter') find(); },
  });
  const find = () => {
    const v = vinInput.value.trim();
    if (!v) return vinInput.focus();
    S.settings.set('lastVin', v);
    go(`vin/${encodeURIComponent(v)}`);
  };

  const garage = h('section.garage');
  const drawGarage = () => {
    const cars = S.garage.cars;
    clear(garage, cars.length ? [h('h2', 'My garage'), h('div.car-grid', cars.map(carCard))] : null);
  };
  drawGarage();
  const unsub = S.garage.subscribe(drawGarage);
  view.addEventListener('detach', unsub, { once: true });

  clear(view, h('div.page',
    h('section.hero',
      h('h2', 'Find your car by VIN'),
      h('p.muted', 'It’s on your V5C logbook, at the bottom of the windscreen and on the driver’s door pillar.'),
      h('div.vin-row', vinInput, h('button.btn.primary', { type: 'button', onclick: find }, 'Find my car'))),
    garage,
    S.catalog.groups.map((g) => h('section',
      h('h2', g.name),
      h('div.model-grid', g.models.map((m) => h('button.model', { type: 'button', onclick: () => go(`model/${m.ldp}`) },
        h('span.model-name', m.name),
        h('span.model-meta', isOffline(m) ? h('span.offline', icon('check'), 'Offline') : null, `${m.documents.toLocaleString()} documents`)))))),
  ));
  setTimeout(() => vinInput.focus(), 0);
}

function carCard(car) {
  const open = () => go(`car/${car.ldp}/${Keys.toFile(car.variantKey)}`);
  return h('div.car-card', { tabindex: 0, role: 'button', onclick: open, onkeydown: (e) => { if (e.key === 'Enter') open(); } },
    h('div.car-icon', icon('car')),
    h('div.car-text',
      h('div.car-name', car.name),
      h('div.car-sub', [car.variantLabel, car.year].filter(Boolean).join(' · ')),
      h('div.car-vin', car.vin)),
    h('div.car-actions', { onclick: (e) => e.stopPropagation() },
      iconButton('edit', 'Rename', async () => {
        const name = await dialog({ title: 'Rename car', input: { value: car.name, label: 'Name' }, buttons: [{ label: 'Cancel', value: null }, { label: 'Save', value: true, primary: true }] });
        if (name && name.trim()) S.garage.rename(car.vin, name.trim());
      }),
      iconButton('trash', 'Remove from My garage', async () => {
        const ok = await dialog({ title: `Remove ${car.name}?`, body: 'It’s only removed from My garage – you can add it again with its VIN.', buttons: [{ label: 'Cancel', value: false }, { label: 'Remove', value: true, primary: true }] });
        if (ok) S.garage.remove(car.vin);
      })));
}

// ----------------------------------------------------------------------- VIN --
async function vinScreen(raw) {
  const r = S.vin.decode(raw);
  setBar({ title: 'Your car', subtitle: r.vin, backTo: () => go('') });
  const page = h('div.page.narrow');
  clear(view, page);
  if (r.error) {
    clear(page, message(r.error, h('button.btn', { type: 'button', onclick: () => go('') }, 'Try again')));
    return;
  }
  const chips = h('div.chips', h('span.chip', 'Citroën'), r.year ? h('span.chip', `Model year ${r.year}`) : null);
  const body = h('div');
  clear(page, chips, body);

  const pickModel = (ldp) => variantChooser(ldp);
  const choices = r.models.map((l) => S.catalog.byLdp(l)).filter(Boolean);
  if (choices.length === 1) return pickModel(choices[0].ldp);
  if (choices.length > 1) {
    clear(body, h('h2', 'Which one is it?'), h('div.choice-list', choices.map((m) => h('button.choice', { type: 'button', onclick: () => pickModel(m.ldp) }, m.name, icon('arrow')))));
  } else {
    clear(body,
      h('p', `We couldn’t tell the model from this VIN (code “${r.modelCode}”). Pick it:`),
      h('div.model-grid', S.catalog.models.map((m) => h('button.model', { type: 'button', onclick: () => pickModel(m.ldp) }, h('span.model-name', m.name)))));
  }

  async function variantChooser(ldp) {
    clear(body, spinner());
    let info;
    try { info = await S.library.model(ldp); } catch (e) { clear(body, message(e.message)); return; }
    const eng = info.engineSelector;
    const matched = eng ? S.vin.matchEngines(r.engineTokens, eng.values) : [];
    const variants = info.variants.filter((v) => !eng || !matched.length || matched.includes(v.selections[eng.id]));
    const hints = S.vin.bodyHints[ldp] || {};
    const allValues = info.selectors.flatMap((s) => s.values);
    let save = true;
    chips.append(h('span.chip', info.model.name));
    if (matched.length === 1) chips.append(h('span.chip', eng.values.find((v) => v.code === matched[0]).label));

    const open = (v) => {
      if (save) {
        const existing = S.garage.byVin(r.vin);
        S.garage.put({ vin: r.vin, name: existing ? existing.name : info.model.name, ldp, variantKey: v.key, variantLabel: v.label, year: r.year });
      }
      go(`car/${ldp}/${Keys.toFile(v.key)}`);
    };
    clear(body,
      eng && !matched.length ? h('p', `Engine code “${r.engineCode}” isn’t in our list yet, so pick your version:`)
        : variants.length > 1 ? h('p', 'Nearly there – the VIN doesn’t say which of these it is:') : null,
      h('label.check', h('input', { type: 'checkbox', checked: true, onchange: (e) => { save = e.target.checked; } }), 'Save to My garage'),
      h('div.choice-list', variants.map((v) => {
        const label = Object.entries(v.selections)
          .filter(([k]) => !matched.length || k !== (eng && eng.id))
          .map(([, code]) => hints[code] || (allValues.find((x) => x.code === code) || {}).label || code)
          .join(' · ') || v.label;
        return h('button.choice', { type: 'button', onclick: () => open(v) },
          h('span', h('span.choice-title', label), matched.length ? h('span.choice-sub', v.label) : null), icon('arrow'));
      })));
    if (variants.length === 1 && !(eng && !matched.length)) {
      // Only one version fits – still show it, so the user sees what was found and can untick "save".
      body.querySelector('.choice').focus();
    }
  }
}

// --------------------------------------------------------------------- model --
async function modelScreen(ldp) {
  const model = S.catalog.byLdp(ldp);
  setBar({ title: model ? model.name : ldp, subtitle: 'Choose your version', actions: model ? [packButton(model)] : [] });
  const page = h('div.page.narrow');
  clear(view, h('div.page', spinner()));
  let info;
  try { info = await S.library.model(ldp); } catch (e) { clear(view, message(e.message)); return; }
  // Nothing to choose (one version, e.g. the AX): go straight to the car.
  if (info.variants.length === 1 && !info.selectors.some((s) => s.values.length > 1)) {
    go(`car/${ldp}/${Keys.toFile(info.variants[0].key)}`, true);
    return;
  }
  const picks = {};
  const list = h('div.choice-list');
  const count = h('div.count');
  const filters = h('div.filters');
  const draw = () => {
    const shown = info.variants.filter((v) => Object.entries(picks).every(([s, c]) => v.selections[s] === c));
    count.textContent = `${shown.length} version${shown.length === 1 ? '' : 's'}`;
    clear(filters, info.selectors.map((s) => h('div.filter',
      h('div.filter-title', s.title),
      h('div.chips', s.values.map((v) => h(`button.chip.toggle${picks[s.id] === v.code ? '.on' : ''}`, {
        type: 'button', 'aria-pressed': String(picks[s.id] === v.code),
        onclick: () => { if (picks[s.id] === v.code) delete picks[s.id]; else picks[s.id] = v.code; draw(); },
      }, v.label))))));
    clear(list, shown.map((v) => h('button.choice', { type: 'button', onclick: () => go(`car/${ldp}/${Keys.toFile(v.key)}`) }, h('span.choice-title', v.label), icon('arrow'))));
  };
  draw();
  clear(view, clear(page, filters, count, list));
}

// ----------------------------------------------------------------------- car --
/** Three panes: systems tree | documents in the chosen system | the open document. */
function carScreen(ldp, key) {
  const model = S.catalog.byLdp(ldp);
  const car = S.garage.cars.find((c) => c.ldp === ldp && c.variantKey === key);
  const keyFile = Keys.toFile(key);
  const tree = h('nav.pane.tree', { 'aria-label': 'Systems' }, spinner());
  const docs = h('section.pane.docs', { 'aria-label': 'Documents' }, message('Pick a system on the left to see its documents.'));
  const docTitle = h('div.doc-title', '');
  const docTools = h('div.doc-tools');
  const frame = h('iframe.doc-frame', { title: 'Document', src: 'shared/renderer/doc.html' });
  const placeholder = message('Pick a document to read it here.');
  const reader = h('section.pane.reader', { 'aria-label': 'Document' }, h('div.doc-head', docTitle, docTools), placeholder, frame);
  frame.style.display = 'none';
  clear(view, h('div.car-layout', tree, docs, reader));

  let data = null;
  let state = { fct: null, doc: null };
  let frameReady = false;
  let pendingShow = null;
  let loadedDoc = null;

  const nav = (patch) => {
    const next = { ...state, ...patch };
    const q = new URLSearchParams();
    if (next.fct) q.set('fct', next.fct);
    if (next.doc) q.set('doc', next.doc);
    const qs = q.toString();
    go(`car/${ldp}/${keyFile}${qs ? `?${qs}` : ''}`);
  };

  // Messages from the document page (shared/renderer/host.js).
  const onMessage = (e) => {
    if (e.source !== frame.contentWindow || !e.data || !e.data.sb) return;
    const m = e.data.sb;
    if (m.type === 'ready') { frameReady = true; if (pendingShow) { frame.contentWindow.SB.show(pendingShow); pendingShow = null; } }
    else if (m.type === 'loaded') { loadedDoc = { ref: m.ref, title: m.title, nature: m.nature }; drawDocHead(); }
    else if (m.type === 'openDoc' && m.ref) nav({ doc: m.ref });
    else if (m.type === 'error') { loadedDoc = { ref: m.ref, title: 'Not available' }; drawDocHead(); }
  };
  window.addEventListener('message', onMessage);
  view.addEventListener('detach', () => window.removeEventListener('message', onMessage), { once: true });

  const dark = () => matchMedia('(prefers-color-scheme: dark)').matches;
  function showDoc(ref) {
    const o = { base: dataBase(model.repo), ldp, variant: key, ref, lang: 'en_GB', theme: dark() ? 'dark' : 'light' };
    placeholder.style.display = 'none';
    frame.style.display = '';
    loadedDoc = null;
    drawDocHead();
    if (frameReady && frame.contentWindow.SB) frame.contentWindow.SB.show(o); else pendingShow = o;
  }

  function drawDocHead() {
    const ref = state.doc;
    clear(docTitle, ref ? h('div', h('div.doc-name', loadedDoc ? loadedDoc.title : 'Loading…'), loadedDoc && loadedDoc.nature ? h('div.doc-nature', loadedDoc.nature) : null) : null);
    clear(docTools, ref ? [
      iconButton('print', 'Print', () => frame.contentWindow.print()),
      iconButton('pdf', 'Save as PDF', async () => {
        toast('Making the PDF…', 2500);
        try {
          const f = await host.savePdf({ base: dataBase(model.repo), ldp, variant: key, ref, title: loadedDoc && loadedDoc.title });
          if (f) toast('PDF saved.');
        } catch (e) { toast(`Couldn’t save the PDF: ${e.message}`); }
      }),
    ] : null);
  }

  // ---- systems tree
  const hasDocs = (d) => (data.leaves[d.id] || []).length > 0 || d.children.some(hasDocs);
  const leavesUnder = (d) => d.children.flatMap((c) => (c.children.length ? leavesUnder(c) : [c])).filter((x) => (data.leaves[x.id] || []).length);
  const expanded = new Map(); // group → open/closed chosen by the user
  const packEl = packButton(model);
  function drawTree() {
    const items = [];
    data.domains.filter(hasDocs).forEach((top, ti) => {
      items.push(h('div.tree-top', top.label));
      top.children.filter(hasDocs).forEach((mid, mi) => {
        const k = `${ti}/${mi}`;
        const leafHere = (data.leaves[mid.id] || []).length > 0 && !mid.children.length;
        const isOpen = expanded.has(k) ? expanded.get(k) : (!leafHere && leavesUnder(mid).some((l) => l.id === state.fct));
        if (leafHere) {
          items.push(h(`button.tree-item${state.fct === mid.id ? '.on' : ''}`, { type: 'button', onclick: () => nav({ fct: mid.id, doc: null }) }, mid.label));
        } else {
          items.push(h('button.tree-item.group', {
            type: 'button', 'aria-expanded': String(isOpen),
            onclick: () => { expanded.set(k, !isOpen); drawTree(); },
          }, icon(isOpen ? 'chevronDown' : 'chevronRight'), mid.label));
          if (isOpen) {
            leavesUnder(mid).forEach((leaf) => items.push(h(`button.tree-item.leaf${state.fct === leaf.id ? '.on' : ''}`, {
              type: 'button', onclick: () => nav({ fct: leaf.id, doc: null }),
            }, leaf.label, h('span.tree-count', countLine(data.leaves[leaf.id])))));
          }
        }
      });
    });
    const scroll = tree.scrollTop;
    clear(tree, h('div.tree-head',
      h('button.btn.small', { type: 'button', onclick: () => go(`model/${ldp}`) }, 'Change version'),
      packEl,
    ), items);
    tree.scrollTop = scroll;
  }
  const countLine = (types) => (types || []).map((t) => `${t.label} ${t.refs.length}`).join(' · ');

  // ---- search (this car's documents only)
  const searchBox = h('input.field.search-input', {
    type: 'search', placeholder: 'Search this car – e.g. timing belt, glow plug', 'aria-label': 'Search this car',
    oninput: () => { clearTimeout(searchTimer); searchTimer = setTimeout(runSearch, 200); },
    onkeydown: (e) => { if (e.key === 'Escape') { searchBox.value = ''; runSearch(); } },
  });
  const docsBody = h('div.docs-body');
  clear(docs, h('div.search-bar', icon('search'), searchBox), docsBody);
  let searchTimer = null;
  let indexP = null;
  let allowed = null;
  let searching = false;
  async function runSearch() {
    const q = searchBox.value.trim();
    if (!q) { searching = false; drawDocs(); return; }
    searching = true;
    if (!indexP) {
      indexP = fetch(S.library.url(ldp, `search/en_GB/${ldp}.json`)).then((r) => {
        if (!r.ok) throw new Error(r.status === 503 ? 'Search needs an internet connection, or download this model for offline use.' : `Search isn’t available (${r.status}).`);
        return r.json();
      }).then((j) => new SearchIndex(j));
      indexP.catch(() => { indexP = null; });
    }
    if (!allowed) { allowed = new Set(); Object.values(data.leaves).forEach((types) => types.forEach((t) => t.refs.forEach((r) => allowed.add(r)))); }
    clear(docsBody, spinner('Searching…'));
    let hits;
    try { hits = (await indexP).search(q, allowed, 150); } catch (e) { clear(docsBody, message(e.message)); return; }
    if (searchBox.value.trim() !== q) return; // typing moved on
    if (!hits.length) { clear(docsBody, message(`Nothing found for “${q}”.`)); return; }
    const dict = await S.library.dict(ldp);
    const order = [...new Set(hits.map((x) => x.typDoc))]; // section with the best match first
    clear(docsBody, order.map((typ) => {
      const group = hits.filter((x) => x.typDoc === typ);
      return [
        h('div.result-head', `${S.library.typeLabel(dict, typ)} (${group.length})`),
        group.map((x) => h(`button.doc-item${state.doc === x.ref ? '.on' : ''}`, { type: 'button', 'data-ref': x.ref, onclick: () => nav({ doc: x.ref }) },
          h('span.doc-item-title', x.title), h('span.doc-item-ref', x.ref))),
      ];
    }));
  }

  // ---- document list (tabs per type)
  let tab = 0;
  let docsFor = null;
  async function drawDocs() {
    if (searching) return;
    const types = state.fct ? data.leaves[state.fct] || [] : [];
    if (!state.fct) { clear(docsBody, message('Pick a system on the left, or search above.')); docsFor = null; return; }
    if (!types.length) { clear(docsBody, message('No documents here.')); return; }
    if (docsFor !== state.fct) { tab = 0; docsFor = state.fct; }
    const t = types[Math.min(tab, types.length - 1)];
    const list = h('div.doc-list', spinner());
    clear(docsBody,
      h('div.tabs', { role: 'tablist' }, types.map((x, i) => h(`button.tab${x === t ? '.on' : ''}`, {
        type: 'button', role: 'tab', 'aria-selected': String(x === t), onclick: () => { tab = i; drawDocs(); },
      }, `${x.label} (${x.refs.length})`))),
      list);
    const sums = await S.library.summaries(ldp, t.refs);
    if (docsFor !== state.fct || types[Math.min(tab, types.length - 1)] !== t) return;
    clear(list, sums.map((d) => h(`button.doc-item${state.doc === d.ref ? '.on' : ''}`, { type: 'button', 'data-ref': d.ref, onclick: () => nav({ doc: d.ref }) },
      h('span.doc-item-title', d.title),
      d.nature ? h('span.doc-item-sub', d.nature) : null,
      h('span.doc-item-ref', d.refDisplay))));
  }
  const markDoc = () => docs.querySelectorAll('.doc-item').forEach((b) => b.classList.toggle('on', b.dataset.ref === state.doc));

  setBar({ title: car ? car.name : model ? model.name : ldp, subtitle: '…' });
  const ready = S.library.variant(ldp, key).then((d) => {
    data = d;
    setBar({
      title: car ? car.name : model.name,
      subtitle: [car && car.name !== model.name ? model.name : null, d.label].filter(Boolean).join(' · '),
      backTo: () => go(''),
    });
    drawTree();
    drawDocs();
  }).catch((e) => { clear(tree, message(e.message)); clear(docsBody); });

  return {
    async update(q) {
      await ready;
      if (!data) return;
      const next = { fct: q.get('fct'), doc: q.get('doc') };
      const fctChanged = next.fct !== state.fct;
      const docChanged = next.doc !== state.doc;
      state = next;
      if (fctChanged) {
        drawTree();
        if (searching && state.fct) { searchBox.value = ''; searching = false; }
        drawDocs();
      } else markDoc();
      if (docChanged) {
        if (state.doc) showDoc(state.doc);
        else { frame.style.display = 'none'; placeholder.style.display = ''; loadedDoc = null; drawDocHead(); }
      }
    },
  };
}

// ----------------------------------------------------------------- downloads --
function downloadsScreen() {
  setBar({ title: 'Offline downloads', subtitle: 'Keep whole models on this PC, to use with no internet', actions: [
    h('button.btn.small', { type: 'button', onclick: () => host.packs.openFolder() }, icon('folder'), 'Open folder'),
  ] });
  const list = h('div.dl-list');
  const summary = h('p.muted');
  const draw = () => {
    const inst = S.packs.installed;
    const used = Object.values(inst).reduce((a, b) => a + b, 0);
    summary.textContent = Object.keys(inst).length
      ? `${Object.keys(inst).length} model${Object.keys(inst).length === 1 ? '' : 's'} downloaded, using ${mb(used)}.`
      : 'Nothing downloaded yet. A downloaded model works with no internet, and keeps working even if the online backup disappears.';
    const mine = new Set(S.garage.cars.map((c) => c.ldp));
    const models = [...S.catalog.models].sort((a, b) =>
      (isOffline(b) - isOffline(a)) || (!!S.packs.jobs[b.repo] - !!S.packs.jobs[a.repo]) || (mine.has(b.ldp) - mine.has(a.ldp)) || a.name.localeCompare(b.name));
    clear(list, models.map((m) => {
      const job = S.packs.jobs[m.repo];
      const err = S.packs.errors[m.repo];
      const pct = job && job.total ? Math.min(100, (job.bytes / job.total) * 100) : 0;
      return h('div.dl-row',
        h('div.dl-text',
          h('div.dl-name', m.name, mine.has(m.ldp) ? h('span.chip.small', 'In My garage') : null),
          h('div.dl-sub', isOffline(m) ? `Downloaded · ${mb(inst[m.repo])}` : job ? (job.phase === 'unpacking' ? 'Unpacking…' : `${mb(job.bytes)} of about ${mb(job.total)}`) : `About ${mb(m.bytes)} · ${m.documents.toLocaleString()} documents`),
          err ? h('div.dl-error', `Download failed: ${err}`) : null,
          job ? h('div.progress', h('div.progress-bar', { style: { width: `${job.phase === 'unpacking' ? 100 : pct}%` } })) : null),
        h('div.dl-actions',
          job ? h('button.btn', { type: 'button', onclick: () => host.packs.cancel(m.repo) }, 'Cancel')
            : isOffline(m) ? [
              h('button.btn', { type: 'button', onclick: () => startDownload(m), title: 'Download again to get the latest copy' }, 'Update'),
              h('button.btn', { type: 'button', onclick: async () => {
                const ok = await dialog({ title: `Delete ${m.name}?`, body: `This frees ${mb(inst[m.repo])}. You can still read it online, or download it again.`, buttons: [{ label: 'Cancel', value: false }, { label: 'Delete', value: true, primary: true }] });
                if (ok) host.packs.remove(m.repo);
              } }, 'Delete')]
              : h('button.btn.primary', { type: 'button', onclick: () => startDownload(m) }, 'Download')));
    }));
  };
  draw();
  onPacks(draw);
  clear(view, h('div.page.narrow', summary, list));
}

// --------------------------------------------------------------------- start --
async function start() {
  try {
    const [catalog, vin, garage, settings, info, packs] = await Promise.all([
      Catalog.load(), VinDecoder.load(), new Garage().load(), new Settings().load(), host.info(), host.packs.state(),
    ]);
    Object.assign(S, { catalog, vin, garage, settings, info, packs, library: new Library(catalog) });
  } catch (e) {
    clear(view, message(`ServiceBook couldn’t start: ${e.message}`));
    return;
  }
  let lastInstalled = JSON.stringify(Object.keys(S.packs.installed).sort());
  host.packs.onState((st) => {
    const prevErrors = S.packs.errors || {};
    S.packs = st;
    packWatchers.forEach((fn) => fn(st));
    const nowInstalled = JSON.stringify(Object.keys(st.installed).sort());
    if (nowInstalled !== lastInstalled) {
      const added = Object.keys(st.installed).filter((r) => !JSON.parse(lastInstalled).includes(r));
      lastInstalled = nowInstalled;
      added.forEach((r) => { const m = S.catalog.models.find((x) => x.repo === r); if (m) toast(`${m.name} is downloaded and works offline.`); });
    }
    Object.entries(st.errors).forEach(([r, e]) => { if (prevErrors[r] !== e) { const m = S.catalog.models.find((x) => x.repo === r); toast(`Download of ${m ? m.name : r} failed: ${e}`); } });
  });
  host.update.onState(showUpdate);
  host.update.state().then(showUpdate);
  window.addEventListener('hashchange', route);
  route();
}

start();

export { S };
