/*
 * Citroën ServiceBook – VIN search
 *
 * Decodes a Citroën VIN offline (no data leaves the browser), works out the
 * model, model year and engine, then sends you straight to the matching
 * documentation variant. Anything the VIN can't tell us (for example 5-seat vs
 * 7-seat body) is offered as a one-tap choice.
 *
 * To support more cars, add entries to MODEL_CODES and ENGINE_CODES below.
 */
(function () {
  'use strict';

  var DATA_HOST = 'https://citroen-documentation-modern-backup.github.io/';
  var STORE_KEY = 'sb.vin';

  // ---------------------------------------------------------------------------
  // VIN characters 4–5 → model (dataset code). Several codes = let the user pick.
  // "from"/"to" are model years, used to split generations sharing a code.
  // ---------------------------------------------------------------------------
  var MODEL_CODES = [
    { re: /^3[ADE]/, models: ['1CH5'] },               // C4 Picasso / Grand C4 Picasso (B78), 2013–2018
    { re: /^U[AD]/, models: ['1C58'] },                // C4 Picasso / Grand C4 Picasso (mk1), 2006–2013
    { re: /^NC/, models: ['1CB7'] },                   // C4 (B7), 2010–2018
    { re: /^SA/, models: ['1CYA'] },                   // DS3
    { re: /^SC/, models: ['1CA3'] },                   // C3 II
    { re: /^SH/, models: ['1CWA'] },                   // C3 Picasso
    { re: /^R[DW]/, models: ['1CX7'] },                // C5 (X7)
    { re: /^FC/, models: ['1CA8'] },                   // C3 (mk1)
    { re: /^DC/, models: ['1CX4', '1CX3'], split: 2004 }, // C5 / C5 II
    { re: /^GC/, models: ['2CM4'] },                   // Berlingo (van)
    { re: /^CH/, models: ['1C6N'] },                   // Xsara Picasso
    { re: /^7/, models: ['1CB9', '2CB9'] }             // Berlingo (B9) car / van
  ];

  // ---------------------------------------------------------------------------
  // VIN characters 6–8 (PSA engine type code) → words to look for in the
  // documentation's engine list. First match wins.
  // ---------------------------------------------------------------------------
  var ENGINE_CODES = {
    '9HC': ['DV6C'], '9HR': ['DV6C'], '9HD': ['DV6C'], '9HL': ['DV6C'],
    '9HX': ['DV6ATED4', '1.6 HDI 90'], '9HV': ['DV6ATED4', '1.6 HDI 90'],
    '9HY': ['DV6TED4', '1.6 HDI 110'], '9HZ': ['DV6TED4', '1.6 HDI 110'],
    '9HP': ['DV6DTED', '1.6 HDI 92'], '9HJ': ['DV6DTED', '1.6 HDI 92'],
    '9HF': ['DV6ETED', '1.6 HDI 75'],
    'BHZ': ['DV6FC', 'BLUEHDI 120', 'HDI 115 FAP'], 'BHY': ['DV6FD', 'BLUEHDI 100', 'HDI 95 FAP'],
    'BHX': ['DV6FE'],
    '8HX': ['DV4TD', '1.4 HDI'], '8HZ': ['DV4TD', '1.4 HDI'], '8HR': ['DV4C'],
    'RHR': ['DW10BTED4', '2.0 HDI 136'], 'RHJ': ['DW10BTED4', '2.0 HDI 136'], 'RHF': ['DW10BTED4'],
    'RHY': ['DW10TD', '2.0 HDI 90'], 'RHZ': ['DW10ATED', '2.0 HDI 110'], 'RHS': ['DW10ATED'],
    'AHX': ['DW10CTED4', '2.0 HDI 150', '2.0 HDI 163'], 'AHW': ['DW10CTED4'],
    'AHN': ['DW10FD', 'BLUEHDI 150'], 'AHR': ['DW10FD', 'BLUEHDI 150'], 'AHS': ['DW10FD', 'BLUEHDI 150'],
    'AHH': ['DW10FC', 'BLUEHDI 180'], 'EHY': ['DW10FC'], 'EHZ': ['DW10FC'],
    'YHZ': ['DV5RC', 'BLUEHDI 130'], 'YHY': ['DV5RD', 'BLUEHDI 100'],
    '5FV': ['EP6CDT', 'THP 16V 156', 'THP 156'], '5FX': ['EP6DT', 'THP 150'], '5FT': ['EP6DT'],
    '5FY': ['EP6DTS', 'THP 200'], '5GZ': ['EP6FDT', 'THP 16V 163', 'THP 165'],
    '5FW': ['VTI 16V 120', 'VTI 120'], '5FS': ['VTI 16V 120', 'VTI 120'],
    'HMZ': ['EB2DTS', 'VTI 130', 'PURETECH 130'], 'HNZ': ['EB2DTS'], 'HNS': ['EB2DT', 'PURETECH 110'],
    'HMR': ['EB2F', 'PURETECH 82'],
    'KFV': ['TU3', '1.4I'], 'KFW': ['TU3'], 'KFT': ['TU3'], 'HFX': ['TU1', '1.1I'],
    'NFU': ['TU5JP4', '1.6 16V'], 'RFJ': ['EW10A', '2.0 16V'], 'RFN': ['EW10J4'], '6FY': ['EW7A', '1.8 16V']
  };

  // Friendlier names for some body choices the VIN can't tell apart.
  var BODY_HINTS = {
    '1CH5': { B0DAF: 'C4 Picasso – 5 seats', B0DCL: 'Grand C4 Picasso – 7 seats' }
  };

  var SELECTOR_TITLES = { SILHOUETTE: 'Body', ENGINE: 'Engine', MOTEUR: 'Engine', 'BOITE DE VITESSES': 'Gearbox' };

  // ---------------------------------------------------------------------------
  // Decoding
  // ---------------------------------------------------------------------------
  var YEAR_CHARS = 'ABCDEFGHJKLMNPRSTVWXY';

  function clean(vin) { return String(vin || '').toUpperCase().replace(/[^A-Z0-9]/g, ''); }

  function yearCandidates(c) {
    if (/[1-9]/.test(c)) return [2000 + Number(c)];
    var i = YEAR_CHARS.indexOf(c);
    return i < 0 ? [] : [2010 + i, 1980 + i];
  }

  function pickYear(c, rule) {
    var now = new Date().getFullYear() + 1;
    var ys = yearCandidates(c).filter(function (y) { return y <= now; });
    return ys.length ? ys[0] : null;
  }

  function decode(raw) {
    var vin = clean(raw);
    var out = { vin: vin, errors: [] };
    if (vin.length !== 17) { out.errors.push('A VIN is 17 characters – this one has ' + vin.length + '.'); return out; }
    if (/[IOQ]/.test(vin)) { out.errors.push('VINs never contain the letters I, O or Q – check for 1 and 0.'); return out; }
    var wmi = vin.slice(0, 3);
    out.wmi = wmi;
    out.citroen = wmi === 'VF7' || wmi === 'VR7';
    if (!out.citroen) { out.errors.push('This doesn’t look like a Citroën VIN (Citroëns start with VF7 or VR7, this starts with ' + wmi + ').'); return out; }
    var vds = vin.slice(3, 9);
    out.modelCode = vds.slice(0, 2);
    out.engineCode = vds.slice(2, 5);
    out.rule = MODEL_CODES.filter(function (r) { return r.re.test(vds); })[0] || null;
    out.year = pickYear(vin.charAt(9), out.rule);
    out.serial = vin.slice(11);
    out.models = out.rule ? out.rule.models.slice() : [];
    if (out.rule && out.rule.split && out.year) out.models = [out.year <= out.rule.split ? out.models[0] : out.models[1]];
    out.engineTokens = ENGINE_CODES[out.engineCode] || null;
    return out;
  }

  // ---------------------------------------------------------------------------
  // Data
  // ---------------------------------------------------------------------------
  var cache = {};
  function getJSON(url) {
    if (!cache[url]) cache[url] = fetch(url).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    }).catch(function (e) { delete cache[url]; throw e; });
    return cache[url];
  }

  function vehicles() { return getJSON('data/vehicles.json'); }
  function landingDict() { return getJSON('data/dict/en_GB.json').catch(function () { return {}; }); }

  function loadModel(ldp) {
    return vehicles().then(function (list) {
      var v = list.filter(function (x) { return x.ldp === ldp; })[0];
      if (!v) throw new Error('Model ' + ldp + ' is not in this library.');
      var base = DATA_HOST + v.repo + '/data/';
      return Promise.all([
        getJSON(base + 'vehicles/' + ldp + '.json'),
        getJSON(base + 'dict/en_GB.json').catch(function () { return {}; })
      ]).then(function (r) { return { info: v, model: r[0], dict: r[1] }; });
    });
  }

  function valueLabel(dict, val, fallback) {
    return (dict['114'] && dict['114'][val]) || (dict['14'] && dict['14'][val]) || fallback;
  }
  function selectorTitle(dict, sel) {
    var t = (dict['16'] && dict['16'][sel.id]) || sel.title || sel.id;
    var k = t.toUpperCase().normalize('NFD').replace(/[̀-ͯ]/g, '');
    return SELECTOR_TITLES[k] || (t.charAt(0) + t.slice(1).toLowerCase());
  }
  function norm(s) { return String(s || '').toUpperCase().replace(/\s+/g, ' '); }

  function variantHref(ldp, key) { return '#/v/' + ldp + '/' + key.replace(/=/g, '-').replace(/&/g, '_'); }

  function findEngineSelector(model, dict) {
    return model.selectors.filter(function (s) {
      var t = norm((dict['16'] && dict['16'][s.id]) || s.title);
      return t === 'ENGINE' || t === 'MOTEUR';
    })[0] || null;
  }

  function matchEngines(sel, dict, tokens) {
    if (!sel || !tokens) return [];
    for (var i = 0; i < tokens.length; i++) {
      var t = norm(tokens[i]);
      var hits = sel.values.filter(function (v) {
        return norm(v.lib).indexOf(t) >= 0 || norm(valueLabel(dict, v.val, '')).indexOf(t) >= 0;
      });
      if (hits.length) return hits.map(function (v) { return v.val; });
    }
    return [];
  }

  // ---------------------------------------------------------------------------
  // UI
  // ---------------------------------------------------------------------------
  function el(tag, attrs, kids) {
    var n = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      if (k === 'text') n.textContent = attrs[k];
      else if (k.slice(0, 2) === 'on') n.addEventListener(k.slice(2), attrs[k]);
      else n.setAttribute(k, attrs[k]);
    });
    (kids || []).forEach(function (c) { if (c) n.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return n;
  }

  function store(vin) { try { localStorage.setItem(STORE_KEY, vin); } catch (e) { /* storage unavailable */ } }
  function stored() { try { return localStorage.getItem(STORE_KEY) || ''; } catch (e) { return ''; } }

  function render(mount) {
    if (mount.dataset.vinReady) return;
    mount.dataset.vinReady = '1';
    mount.className = 'card bg-base-100 shadow md:col-span-2 vin-card';

    var input = el('input', {
      type: 'text', class: 'input grow font-mono vin-input', placeholder: 'Enter your 17-character VIN',
      maxlength: '24', autocomplete: 'off', autocapitalize: 'characters', spellcheck: 'false', 'aria-label': 'VIN'
    });
    var result = el('div', { class: 'vin-result', 'aria-live': 'polite' });
    var form = el('form', { class: 'flex flex-wrap gap-2' }, [input, el('button', { type: 'submit', class: 'btn vin-go', text: 'Find my car' })]);
    form.addEventListener('submit', function (e) { e.preventDefault(); run(input.value, result, true); });

    mount.appendChild(el('div', { class: 'card-body' }, [
      el('h2', { class: 'card-title', text: 'Search by VIN' }),
      el('p', { class: 'text-sm opacity-70', text: 'Your VIN is on your V5C logbook, at the bottom of the windscreen and on the door pillar. It is decoded on your device – nothing is sent anywhere.' }),
      form, result
    ]));

    var saved = stored();
    if (saved) { input.value = saved; run(saved, result, false); }
  }

  function chip(text) { return el('span', { class: 'badge vin-badge', text: text }); }

  function run(raw, out, save) {
    out.innerHTML = '';
    var d = decode(raw);
    if (d.errors.length) { out.appendChild(el('div', { class: 'alert alert-warning mt-2', text: d.errors[0] })); return; }
    if (save) store(d.vin);

    var facts = el('div', { class: 'flex flex-wrap gap-2 mt-2' }, [chip('Citroën'), d.year ? chip('Model year ' + d.year) : null]);
    out.appendChild(facts);

    if (!d.models.length) {
      out.appendChild(el('p', { class: 'mt-2', text: 'We couldn’t tell the model from this VIN (code “' + d.modelCode + '”). Pick it below:' }));
      vehicles().then(function (list) { out.appendChild(modelPicker(list, d)); });
      return;
    }
    if (d.models.length > 1) {
      Promise.all([vehicles(), landingDict()]).then(function (r) {
        out.appendChild(el('p', { class: 'mt-2', text: 'Which one is it?' }));
        var row = el('div', { class: 'flex flex-wrap gap-2 mt-2' });
        d.models.forEach(function (ldp) {
          var v = r[0].filter(function (x) { return x.ldp === ldp; })[0];
          var name = (r[1]['15'] && r[1]['15'][ldp]) || (v && v.label) || ldp;
          row.appendChild(el('button', { type: 'button', class: 'btn btn-sm', text: name, onclick: function () { showModel(ldp, d, out, facts); } }));
        });
        out.appendChild(row);
      });
      return;
    }
    showModel(d.models[0], d, out, facts);
  }

  function modelPicker(list, d) {
    var sel = el('select', { class: 'select mt-2', 'aria-label': 'Model' }, [el('option', { value: '', text: 'Choose your model…' })]);
    landingDict().then(function (dict) {
      list.forEach(function (v) { sel.appendChild(el('option', { value: v.ldp, text: (dict['15'] && dict['15'][v.ldp]) || v.label })); });
    });
    var holder = el('div', {}, [sel]);
    sel.addEventListener('change', function () {
      if (!sel.value) return;
      var box = holder.parentNode;
      Array.prototype.slice.call(box.querySelectorAll('.vin-model')).forEach(function (n) { n.remove(); });
      var sub = el('div', { class: 'vin-model' });
      box.appendChild(sub);
      showModel(sel.value, d, sub, null);
    });
    return holder;
  }

  function showModel(ldp, d, out, facts) {
    Array.prototype.slice.call(out.querySelectorAll('.vin-model')).forEach(function (n) { if (n !== out) n.remove(); });
    var box = out.classList.contains('vin-model') ? out : out.appendChild(el('div', { class: 'vin-model' }));
    box.innerHTML = '';
    box.appendChild(el('span', { class: 'loading loading-spinner mt-2' }));

    loadModel(ldp).then(function (m) {
      box.innerHTML = '';
      var dict = m.dict, model = m.model;
      var modelName = (dict['15'] && dict['15'][ldp]) || model.label;
      var engSel = findEngineSelector(model, dict);
      var engines = matchEngines(engSel, dict, d.engineTokens);

      var head = el('div', { class: 'flex flex-wrap gap-2 mt-2' }, [chip(modelName)]);
      if (engines.length === 1) head.appendChild(chip(valueLabel(dict, engines[0], '')));
      box.appendChild(head);

      var variants = model.variants.filter(function (v) {
        return !engSel || !engines.length || engines.indexOf(v.selections[engSel.id]) >= 0;
      });

      if (!engines.length && engSel) {
        box.appendChild(el('p', { class: 'text-sm opacity-70 mt-2', text: 'Engine code “' + d.engineCode + '” isn’t in our list yet, so pick your engine and body below.' }));
      }

      if (variants.length === 1) {
        box.appendChild(openButton(ldp, variants[0], dict, true));
        return;
      }

      box.appendChild(el('p', { class: 'mt-2', text: engines.length ? 'Nearly there – the VIN doesn’t say which of these it is:' : 'Choose your version:' }));
      var list = el('div', { class: 'flex flex-col gap-2 mt-2' });
      variants.forEach(function (v) { list.appendChild(openButton(ldp, v, dict, false, engSel, engines.length > 0)); });
      box.appendChild(list);
    }).catch(function (e) {
      box.innerHTML = '';
      box.appendChild(el('div', { class: 'alert alert-warning mt-2', text: 'Couldn’t load the documentation for this model (' + e.message + '). Check your connection and try again.' }));
    });
  }

  function openButton(ldp, v, dict, primary, engSel, hideEngine) {
    var hints = BODY_HINTS[ldp] || {};
    var parts = Object.keys(v.selections).filter(function (id) {
      return !(hideEngine && engSel && id === engSel.id);
    }).map(function (id) {
      var val = v.selections[id];
      return hints[val] || valueLabel(dict, val, val);
    });
    var label = (primary ? 'Open documentation · ' : '') + (parts.join(' · ') || v.label);
    return el('a', { class: 'btn ' + (primary ? 'vin-go mt-2' : 'btn-sm vin-variant'), href: variantHref(ldp, v.key), text: label });
  }

  // ---------------------------------------------------------------------------
  // Mount whenever the home page shows its #vin-mount placeholder.
  // ---------------------------------------------------------------------------
  function scan() {
    var m = document.getElementById('vin-mount');
    if (m) render(m);
  }
  new MutationObserver(scan).observe(document.documentElement, { childList: true, subtree: true });
  document.addEventListener('DOMContentLoaded', scan);
  scan();

  // Exposed for testing in the console.
  window.ServiceBookVIN = { decode: decode };
})();
