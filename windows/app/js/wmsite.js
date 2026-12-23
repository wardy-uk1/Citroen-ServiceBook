// Lists read from workshop-manuals.com pages (through sb://app/wm/, which uses a downloaded
// manual when there is one): the makes, a make's model lines, a model's manuals.
const page = async (p) => {
  const r = await fetch(`wm${p}`);
  if (!r.ok) throw new Error(r.status === 503 ? 'You’re offline. Downloaded manuals still work.' : `The site answered ${r.status}`);
  return new DOMParser().parseFromString(await r.text(), 'text/html');
};
const text = (el) => (el ? el.textContent.replace(/\s+/g, ' ').trim() : '');
const sitePath = (href) => (href || '').replace(/^https:\/\/workshop-manuals\.com/, '');

/** Every make: { slug, name, origin }. */
export async function makes() {
  const doc = await page('/');
  const seen = new Set();
  return [...doc.querySelectorAll('li[data-origin] > a[href]')].map((a) => {
    const m = /^\/([a-z0-9_-]+)\/$/.exec(sitePath(a.getAttribute('href')));
    return m && { slug: m[1], name: text(a.querySelector('b')) || m[1], origin: a.parentElement.getAttribute('data-origin') || '' };
  }).filter((x) => x && !seen.has(x.slug) && seen.add(x.slug));
}

function manualRows(root) {
  const seen = new Set();
  return [...root.querySelectorAll('table.mt tbody tr')].map((tr) => {
    const a = tr.querySelector('td a[href*="/fullindex/"]');
    if (!a) return null;
    const make = text(tr.querySelector('.mt__make'));
    return { title: [make, text(a)].filter(Boolean).join(' '), path: sitePath(a.getAttribute('href')), year: text(tr.querySelector('.mt__y')) };
  }).filter((x) => x && !seen.has(x.path) && seen.add(x.path));
}

/** A make's model lines, in page order: { name, path, facts, count, manuals | null }. */
export async function make(slug) {
  const doc = await page(`/${slug}/`);
  return [...doc.querySelectorAll('section.mline, a.lcard')].map((el) => {
    if (el.matches('section.mline')) {
      const a = el.querySelector('.mline__h a');
      if (!a) return null;
      const manuals = manualRows(el);
      return { name: text(a), path: sitePath(a.getAttribute('href')), facts: '', count: manuals.length, manuals };
    }
    const href = sitePath(el.getAttribute('href'));
    const name = text(el.querySelector('.lcard__name'));
    const facts = text(el.querySelector('.lcard__facts'));
    const go = text(el.querySelector('.lcard__go')).replace(/→\s*$/, '').trim();
    if (href.includes('/fullindex/')) return { name, path: href, facts, count: 1, manuals: [{ title: go || name, path: href, year: '' }] };
    const n = /(\d+) manuals?/.exec(go);
    return { name, path: href, facts, count: n ? Number(n[1]) : 1, manuals: null };
  }).filter(Boolean);
}

/** Manuals on a model page or a site search. */
export async function manuals(p) {
  return manualRows(await page(p));
}
