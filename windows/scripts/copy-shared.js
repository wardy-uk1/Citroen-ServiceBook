// Copies the parts shared with the other apps into app/shared, so there is one source of truth:
// the document renderer, the VIN rules and the model catalogue.
const fs = require('fs');
const path = require('path');

const repo = path.resolve(__dirname, '..', '..');
const out = path.resolve(__dirname, '..', 'app', 'shared');
fs.rmSync(out, { recursive: true, force: true });

const copy = (from, to) => {
  fs.mkdirSync(path.dirname(path.join(out, to)), { recursive: true });
  fs.cpSync(path.join(repo, from), path.join(out, to), { recursive: true });
};
copy('shared/renderer', 'renderer');
copy('shared/wm', 'wm');
copy('shared/vin/rules.json', 'vin/rules.json');
copy('data/vehicles.json', 'catalog/vehicles.json');
copy('data/manifest.json', 'catalog/manifest.json');
copy('data/dict/en_GB.json', 'catalog/en_GB.json');
console.log('Shared assets copied to', path.relative(process.cwd(), out));
