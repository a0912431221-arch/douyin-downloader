const fs = require('node:fs');
const path = require('node:path');

// Small, synchronous store: entries are a few dozen bytes of text each, and the
// download flow must never fail because bookkeeping did.
function createHistory({ file, limit = 200 } = {}) {
  if (!file) throw new Error('下载历史需要文件路径。');
  const bound = Number.isFinite(limit) && limit > 0 ? Math.floor(limit) : 200;

  function load() {
    try {
      const data = JSON.parse(fs.readFileSync(file, 'utf8'));
      const entries = Array.isArray(data) ? data : data && data.entries;
      return Array.isArray(entries) ? entries.filter(entry => entry && typeof entry.file === 'string').slice(0, bound) : [];
    } catch { return []; }
  }

  function add(entry) {
    if (!entry || typeof entry.file !== 'string' || !entry.file) return load();
    const clean = {
      file: entry.file,
      name: String(entry.name || path.basename(entry.file)),
      bytes: Number(entry.bytes) || 0,
      videoId: entry.videoId || null,
      quality: entry.quality || null,
      at: Number(entry.at) || Date.now()
    };
    const next = [clean, ...load().filter(value => value.file !== clean.file)].slice(0, bound);
    const temporary = file + '.tmp';
    try {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(temporary, JSON.stringify({ version: 1, entries: next }));
      fs.renameSync(temporary, file);
    } catch {
      try { fs.rmSync(temporary, { force: true }); } catch {}
    }
    return next;
  }

  return { load, add };
}

module.exports = { createHistory };
