const fs = require('node:fs');
const path = require('node:path');
const { Readable, Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');

const MAX_BATCH = 20;
function douyinUrl(link) {
  let url;
  try { url = new URL(link.replace(/[，。；！）)]+$/g, '')); } catch { return null; }
  if (url.protocol !== 'https:' || !['v.douyin.com', 'www.douyin.com', 'douyin.com', 'www.iesdouyin.com', 'iesdouyin.com'].includes(url.hostname) || url.username || url.password || (url.port && url.port !== '443')) return null;
  return url;
}
function videoIdOf(url) {
  const id = url.searchParams.get('modal_id') || url.pathname.match(/^\/(?:share\/)?video\/(\d{10,30})(?:\/|$)/)?.[1];
  return id && /^\d{10,30}$/.test(id) ? id : null;
}
function shareUrls(text) {
  if (typeof text !== 'string' || text.length > 20000) throw new Error('请粘贴抖音分享内容。');
  const links = text.match(/https?:\/\/[^\s<>"“”]+/g) || [];
  const urls = [], seen = new Set();
  for (const link of links) {
    const url = douyinUrl(link);
    if (!url) continue;
    const key = videoIdOf(url) || url.href;
    if (seen.has(key)) continue;
    seen.add(key);
    urls.push(url.href);
    if (urls.length >= MAX_BATCH) break;
  }
  if (!urls.length) throw new Error('没有找到抖音链接，请复制抖音里的“分享 → 复制链接”。');
  return urls;
}
function shareUrl(text) {
  return shareUrls(text)[0];
}

function fileName(title) {
  return (String(title || '抖音视频').replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').replace(/[. ]+$/g, '').slice(0, 70) || '抖音视频') + '-' + Date.now() + '.mp4';
}

function videoTarget(value) {
  const id = videoIdOf(new URL(shareUrl(value)));
  if (id) return { id, url: 'https://www.douyin.com/video/' + id };
  return null;
}

async function resolveVideo(text, request, { signal } = {}) {
  let url = shareUrl(text);
  for (let hop = 0; hop < 6; hop++) {
    signal?.throwIfAborted();
    const direct = videoTarget(url);
    if (direct) return direct;
    const response = await request(url, { method: 'HEAD', redirect: 'manual', signal });
    signal?.throwIfAborted();
    const location = response.headers.get('location');
    if ([301, 302, 303, 307, 308].includes(response.status) && location) {
      url = shareUrl(new URL(location, url).href);
      continue;
    }
    throw new Error('未找到单条视频。请复制公开视频的分享链接，暂不支持图集、直播或主页。');
  }
  throw new Error('分享链接跳转次数过多，请重新复制链接。');
}

async function resolveShare(text, { request = globalThis.fetch, fallback, signal, timeoutMs = 8000, onStage = () => {} } = {}) {
  const url = shareUrl(text);
  signal?.throwIfAborted();
  if (!Number.isFinite(timeoutMs) || timeoutMs <= 0) throw new Error('Invalid resolver timeout.');
  const notify = detail => { try { onStage(detail); } catch {} };
  const transports = [{ transport: 'primary', request }, ...(fallback ? [{ transport: 'fallback', request: fallback }] : [])];
  let lastError;
  for (const transport of transports) {
    signal?.throwIfAborted();
    notify({ phase: 'started', transport: transport.transport });
    try {
      const target = await new Promise((resolve, reject) => {
        const controller = new AbortController();
        let settled = false, timer;
        const finish = (error, value) => {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          signal?.removeEventListener('abort', cancel);
          if (error) { controller.abort(error); reject(error); }
          else resolve(value);
        };
        const cancel = () => finish(signal.reason || new DOMException('已取消链接解析。', 'AbortError'));
        signal?.addEventListener('abort', cancel, { once: true });
        timer = setTimeout(() => finish(Object.assign(new Error('链接解析超时，请检查网络后重试。'), { code: 'ETIMEDOUT' })), timeoutMs);
        if (signal?.aborted) { cancel(); return; }
        // Explicit settlement bounds transports that do not honor AbortSignal.
        resolveVideo(url, transport.request, { signal: controller.signal }).then(value => finish(null, value), error => finish(error));
      });
      signal?.throwIfAborted();
      notify({ phase: 'resolved', transport: transport.transport });
      return target;
    } catch (error) {
      notify({ phase: 'failed', transport: transport.transport, reason: error.code === 'ETIMEDOUT' ? 'timeout' : signal?.aborted ? 'canceled' : 'request' });
      signal?.throwIfAborted();
      lastError = error;
    }
  }
  throw lastError;
}

async function saveVideo(response, destination, { signal, progress = () => {} } = {}) {
  if (!response.ok || response.status === 206) throw new Error('视频服务器未返回完整文件，请重新解析后重试。');
  if (!/^video\//i.test(response.headers.get('content-type') || '')) throw new Error('服务器返回的不是视频文件。');
  if (!response.body) throw new Error('视频内容为空。');
  const temporary = destination + '.part';
  const total = Number(response.headers.get('content-length')) || 0;
  let received = 0;
  const count = new Transform({ transform(chunk, encoding, done) { received += chunk.length; progress(received, total); done(null, chunk); } });
  const output = await fs.promises.open(temporary, 'wx');
  try {
    await pipeline(Readable.fromWeb(response.body), count, output.createWriteStream(), { signal });
    if (received < 32 || (total && received !== total)) throw new Error('视频下载不完整，请重试。');
    const handle = await fs.promises.open(temporary, 'r');
    const header = Buffer.alloc(32);
    try { await handle.read(header, 0, 32, 0); } finally { await handle.close(); }
    if (header.toString('ascii', 4, 8) !== 'ftyp') throw new Error('获取的内容不是完整 MP4 视频。');
    await fs.promises.rename(temporary, destination);
    return { path: destination, bytes: received };
  } catch (error) {
    await fs.promises.rm(temporary, { force: true });
    throw error;
  }
}
module.exports = { shareUrl, shareUrls, videoTarget, resolveVideo, resolveShare, fileName, saveVideo };
