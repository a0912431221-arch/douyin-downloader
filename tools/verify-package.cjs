// Compares the packaged app.asar with the current app/ source so a release never
// ships stale code. Usage: node tools/verify-package.cjs <win-unpacked dir>
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const root = path.resolve(__dirname, '..');
const unpacked = path.resolve(process.argv[2] || path.join(root, 'dist/fix-0.1.4/win-unpacked'));
const asarPath = path.join(unpacked, 'resources/app.asar');
const asar = require(path.join(root, '../desktop/node_modules/@electron/asar'));

function hash(buffer) { return crypto.createHash('sha256').update(buffer).digest('hex'); }
function fail(message) { console.error(JSON.stringify({ match: false, error: message }, null, 2)); process.exit(1); }

if (!fs.existsSync(asarPath)) fail('missing ' + asarPath);
const entries = asar.listPackage(asarPath).map(name => name.replace(/\\/g, '/')).filter(name => name.startsWith('/app/'));
const report = { asar: asarPath, files: [], mismatches: [], missing: [] };
for (const entry of entries) {
  const relative = entry.replace(/^\//, '');
  const source = path.join(root, relative);
  if (!fs.existsSync(source)) { report.missing.push(relative); continue; }
  const packaged = asar.extractFile(asarPath, relative);
  const current = fs.readFileSync(source);
  const match = hash(packaged) === hash(current);
  report.files.push({ file: relative, bytes: current.length, match });
  if (!match) report.mismatches.push(relative);
}
const sourceFiles = fs.readdirSync(path.join(root, 'app')).filter(name => /\.(cjs|js|html|css)$/.test(name)).map(name => 'app/' + name);
const unpackaged = sourceFiles.filter(name => !report.files.some(entry => entry.file === name));
const manifest = JSON.parse(asar.extractFile(asarPath, 'package.json').toString('utf8'));
const result = {
  match: report.mismatches.length === 0 && report.missing.length === 0 && unpackaged.length === 0,
  version: manifest.version,
  files: report.files.length,
  mismatches: report.mismatches,
  missing: report.missing,
  notPackaged: unpackaged,
  unpacked
};
console.log(JSON.stringify(result, null, 2));
process.exit(result.match ? 0 : 1);
