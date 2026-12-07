const MAX_TEXT = 4 * 1024 * 1024;

function parseData(text) {
  if (typeof text !== 'string' || text.length > MAX_TEXT) return [];
  const results = [];
  const parse = value => { try { results.push(JSON.parse(value)); return true; } catch { return false; } };
  const trimmed = text.trim();
  if (parse(trimmed)) return results;
  try { if (trimmed.includes('%') && parse(decodeURIComponent(trimmed))) return results; } catch {}
  const assignment = trimmed.match(/^(?:window\.)?_ROUTER_DATA\s*=\s*([\s\S]*?)\s*;?$/);
  if (assignment && parse(assignment[1])) return results;
  for (const line of trimmed.split('\n').slice(0, 256)) {
    const chunk = line.match(/^[a-zA-Z0-9]+:(\[.*|\{.*)$/);
    if (chunk) parse(chunk[1]);
    if (results.length >= 32) return results;
  }
  if (results.length) return results;
  // Read JSON arguments only; page JavaScript is never evaluated.
  const markers = /(?:__pace_f\.push|JSON\.parse)\s*\(/g;
  let match;
  while (results.length < 32 && (match = markers.exec(trimmed))) {
    const start = markers.lastIndex;
    let depth = 0, quoted = false, escaped = false;
    for (let i = start; i < trimmed.length; i++) {
      const char = trimmed[i];
      if (quoted) {
        if (escaped) escaped = false;
        else if (char === '\\') escaped = true;
        else if (char === '"') quoted = false;
      } else if (char === '"') quoted = true;
      else if (char === '[' || char === '{') depth++;
      else if (char === ']' || char === '}') depth--;
      else if (char === ')' && depth === 0) { parse(trimmed.slice(start, i)); markers.lastIndex = i + 1; break; }
    }
  }
  return results;
}

function selectQuality(payloads, targetId) {
  if (!/^\d{10,30}$/.test(String(targetId))) return null;
  const candidates = [];
  const seen = new WeakSet();
  let visited = 0;
  const positive = value => { const number = Number(value); return Number.isFinite(number) && number > 0 ? number : 0; };
  function addAddress(address, owner) {
    if (!address || candidates.length >= 300) return;
    const sources = typeof address === 'string' ? [address] : Array.isArray(address) ? address : address.url_list || address.urlList || [address];
    if (!Array.isArray(sources)) return;
    for (const source of sources.slice(0, 20)) {
      const value = typeof source === 'string' ? source : source?.src || source?.url;
      if (typeof value !== 'string' || value.length > 20000) continue;
      let url;
      try { url = new URL(value); } catch { continue; }
      if (url.protocol !== 'https:' || url.username || url.password || /\.(?:m3u8|mpd)(?:$|\?)/i.test(url.href)) continue;
      const width = positive(source?.width || address.width || owner.width);
      const height = positive(source?.height || address.height || owner.height);
      candidates.push({ url: value, width, height, bitrate: positive(owner.bit_rate || owner.bitRate || owner.bitrate) });
    }
  }
  function collect(video) {
    if (!video || typeof video !== 'object') return;
    addAddress(video.play_addr || video.playAddr, video);
    const rates = video.bit_rate || video.bitRateList || video.bitRate;
    if (Array.isArray(rates)) for (const rate of rates.slice(0, 100)) {
      if (rate && typeof rate === 'object') addAddress(rate.play_addr || rate.playAddr, rate);
    }
  }
  function walk(value, depth) {
    if (++visited > 40000 || depth > 32 || value == null) return;
    if (typeof value === 'string') { for (const decoded of parseData(value)) walk(decoded, depth + 1); return; }
    if (typeof value !== 'object' || seen.has(value)) return;
    seen.add(value);
    const id = value.aweme_id ?? value.awemeId ?? value.item_id ?? value.itemId ?? value.id;
    if (String(id) === String(targetId)) collect(value.video || value.videoInfo || value);
    for (const child of Object.values(value)) walk(child, depth + 1);
  }
  for (const payload of payloads.slice(0, 32)) walk(payload, 0);
  candidates.sort((left, right) => (right.width * right.height - left.width * left.height) || right.bitrate - left.bitrate);
  return candidates[0] || null;
}

module.exports = { selectQuality };
