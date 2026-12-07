const { app, BrowserWindow, ipcMain, dialog, clipboard, shell, session } = require('electron');
const path = require('node:path');
const fs = require('node:fs');
const { shareUrls, videoTarget, resolveShare, fileName, saveVideo } = require('./core.cjs');
const { selectQuality } = require('./quality.cjs');
const { createPreview } = require('./preview.cjs');
const { createQueue } = require('./queue.cjs');
const { createHistory } = require('./history.cjs');
const diagnosticDirectory = process.env.DOUYIN_DIAGNOSTIC_DIR || path.join(app.getPath('temp'), 'DouyinDownloader-diagnostics');
const diagnosticFile = path.join(diagnosticDirectory, 'startup.jsonl');
function diagnostic(event, detail = {}) {
  try { fs.mkdirSync(diagnosticDirectory, { recursive: true }); fs.appendFileSync(diagnosticFile, JSON.stringify({ time: new Date().toISOString(), event, ...detail }) + '\n'); } catch {}
}
diagnostic('main-start', { version: app.getVersion(), packaged: app.isPackaged, electron: process.versions.electron, platform: process.platform });
app.on('child-process-gone', (_, detail) => diagnostic('child-process-gone', { type: detail.type, reason: detail.reason, exitCode: detail.exitCode }));
app.on('render-process-gone', (_, contents, detail) => diagnostic('render-process-gone', { reason: detail.reason, exitCode: detail.exitCode }));
let mainWindow, previewWindow, previewController, active, folder, lastFile, queue, history, loop, queueQuality = 'highest';
const send = data => { if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('status', data); };
function clearPreview() {
  if (previewController) { try { previewController.destroy(); } catch {} }
  previewController = null; previewWindow = null;
}
function settle(task, state, detail = {}) {
  if (task.settled) return;
  task.settled = true;
  clearTimeout(task.timer);
  clearInterval(task.poll);
  task.signal?.removeEventListener('abort', task.onAbort);
  try { task.abort.abort(new Error('任务已结束。')); } catch {}
  if (active === task) active = null;
  task.finish({ state, ...detail });
}
function stop(message = '已取消。') {
  const task = active;
  if (!task) return;
  task.abort.abort();
  settle(task, task.signal?.aborted ? 'canceled' : 'failed', { message });
  send({ busy: Boolean(queue && queue.snapshot().counts.pending), message, queue: queue?.snapshot() });
}
function safeNavigation(url) {
  try { const u = new URL(url); return u.protocol === 'https:' && (u.hostname === 'douyin.com' || u.hostname.endsWith('.douyin.com') || u.hostname === 'iesdouyin.com' || u.hostname.endsWith('.iesdouyin.com') || u.hostname.endsWith('.bytedance.com')); } catch { return false; }
}
function readPreview(contents, script, signal) {
  return new Promise((resolve, reject) => {
    let settled = false, timer;
    const finish = (error, value) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      signal.removeEventListener('abort', cancel);
      if (error) reject(error); else resolve(value);
    };
    const cancel = () => finish(signal.reason || new Error('已取消。'));
    signal.addEventListener('abort', cancel, { once: true });
    timer = setTimeout(() => finish(Object.assign(new Error('后台页面读取超时。'), { code: 'PREVIEW_READ_TIMEOUT' })), 4000);
    if (signal.aborted) { cancel(); return; }
    Promise.resolve().then(() => contents.executeJavaScript(script)).then(value => finish(null, value), error => finish(error));
  });
}
async function capture(url, task) {
  if (active !== task || task.downloading || !/^https:\/\//i.test(url)) return;
  task.downloading = true;
  clearTimeout(task.timer);
  clearInterval(task.poll);
  task.timer = setTimeout(() => stop('下载超时，请检查网络后重试。'), 180000);
  send({ message: `队列 ${task.position}：已识别视频，正在下载…`, progress: 0, quality: task.qualityDescription });
  try {
    await fs.promises.mkdir(folder, { recursive: true });
    const title = task.previewWindow && !task.previewWindow.isDestroyed() ? task.previewWindow.getTitle().replace(/[-_ ]*抖音.*$/, '') : '';
    const destination = path.join(folder, fileName(title));
    const response = await task.session.fetch(url, { signal: task.abort.signal, headers: { Referer: 'https://www.douyin.com/' } });
    const result = await saveVideo(response, destination, { signal: task.abort.signal, progress: (received, total) => {
      if (active === task) send({ message: `正在下载 ${(received / 1048576).toFixed(1)} MB${total ? ' / ' + (total / 1048576).toFixed(1) + ' MB' : ''}`, progress: total ? Math.round(received * 100 / total) : null });
    } });
    if (active !== task || task.settled) return;
    lastFile = result.path;
    diagnostic('download-complete', { bytes: result.bytes, width: task.selectedWidth || 0, height: task.selectedHeight || 0, mode: task.quality });
    const entries = history.add({ file: result.path, name: path.basename(result.path), bytes: result.bytes, videoId: task.targetId, quality: task.qualityDescription });
    send({ progress: 100, message: '下载完成：' + path.basename(result.path), file: result.path, quality: task.qualityDescription, history: entries });
    settle(task, 'done', { result: { file: result.path, bytes: result.bytes, quality: task.qualityDescription } });
  } catch (error) {
    if (task.settled) return;
    if (task.abort.signal.aborted) settle(task, 'canceled', { message: '已取消。' });
    else { send({ message: '下载失败：' + error.message }); settle(task, 'failed', { message: '下载失败：' + error.message }); }
  }
}
function startAcquisition(task, item, target) {
  task.targetId = target.id;
  diagnostic('preview-opening', { videoId: target.id });
  try {
    clearPreview();
    previewController = createPreview(BrowserWindow, task.session);
    previewWindow = previewController.window;
    task.previewWindow = previewWindow;
    if (task.previewRequested) previewController.show();
    const currentPreview = previewWindow;
    currentPreview.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    currentPreview.webContents.on('will-navigate', (event, address) => { if (!safeNavigation(address)) event.preventDefault(); });
    currentPreview.webContents.on('will-redirect', (event, address) => { if (!safeNavigation(address)) event.preventDefault(); });
    currentPreview.on('closed', () => { if (active === task && !task.downloading) stop('预览窗口已结束，任务已取消。'); });
    task.startedAt = Date.now();
    task.timer = setTimeout(() => {
      if (active !== task || task.downloading || task.settled) return;
      diagnostic('acquisition-no-candidates', { mode: task.quality, pageLoaded: task.pageLoaded === true, hasCandidate: Boolean(task.best) });
      const message = task.quality === 'highest' ? '20 秒内未获取到带分辨率的画质档位。请手动打开预览完成验证后重试，或选择“当前播放画质”兼容模式。' : '20 秒内未识别到可下载视频。请手动打开预览完成验证并播放后重试。';
      send({ message });
      settle(task, 'failed', { message });
    }, 20000);
    send({ busy: true, message: `队列 ${task.position}：链接已解析，正在后台打开视频并读取画质；如需验证请手动打开预览。`, folder, progress: null });
    currentPreview.webContents.on('did-finish-load', () => {
      if (active !== task || task.downloading || task.settled) return;
      task.pageLoaded = true;
      diagnostic('preview-page-loaded', { mode: task.quality });
      send({ message: task.quality === 'highest' ? '后台页面已加载，正在读取最高画质档位；如需验证请手动打开预览。' : '后台页面已加载，正在识别当前播放视频。' });
    });
    const consider = payload => {
      if (active !== task || task.downloading || task.settled) return;
      const candidate = selectQuality([payload], task.targetId);
      if (!candidate || !candidate.width || !candidate.height) return;
      const previous = task.best;
      if (!previous || candidate.width * candidate.height > previous.width * previous.height || (candidate.width * candidate.height === previous.width * previous.height && candidate.bitrate > previous.bitrate)) {
        task.best = candidate;
        task.bestAt = Date.now();
        diagnostic('quality-candidate', { width: candidate.width, height: candidate.height, bitrate: candidate.bitrate });
      }
    };
    task.consider = consider;
    task.poll = setInterval(async () => {
      if (active !== task || task.downloading || task.settled || task.polling || currentPreview.isDestroyed()) return;
      task.polling = true;
      try {
        const currentTarget = videoTarget(currentPreview.webContents.getURL());
        if (!currentTarget) return;
        if (currentTarget.id !== task.targetId) { stop('预览已切换到其他视频，任务已停止。请粘贴目标视频链接重新下载。'); return; }
        const snapshot = await readPreview(currentPreview.webContents, `(() => {
          const videos = [...document.querySelectorAll('video')].filter(v => { const r = v.getBoundingClientRect(); return r.width > 100 && r.height > 100 && r.bottom > 0 && r.right > 0 && r.top < innerHeight && r.left < innerWidth; }).sort((a,b) => b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight);
          const video = videos[0];
          if (video) { video.muted = true; video.play().catch(() => {}); }
          const scripts = []; let bytes = 0;
          for (const script of document.querySelectorAll('script')) {
            if (scripts.length >= 16) break;
            const text = script.textContent || '';
            if (text.length > 4 * 1024 * 1024 || bytes + text.length > 4 * 1024 * 1024) continue;
            if (script.id === 'RENDER_DATA' || script.id === '_ROUTER_DATA' || text.includes('__pace_f.push') || text.includes('_ROUTER_DATA =')) { scripts.push(text); bytes += text.length; }
          }
          return { scripts, src: video ? video.currentSrc || video.src || '' : '', width: video ? video.videoWidth : 0, height: video ? video.videoHeight : 0 };
        })()`, task.abort.signal);
        if (active !== task || task.settled || currentPreview.isDestroyed() || videoTarget(currentPreview.webContents.getURL())?.id !== task.targetId) return;
        if (task.quality === 'highest') {
          for (const payload of snapshot.scripts) consider(payload);
          if (task.best && Date.now() - task.bestAt >= 1500 && Date.now() - task.startedAt >= 3500) {
            const best = task.best;
            task.selectedWidth = best.width;
            task.selectedHeight = best.height;
            task.qualityDescription = '已识别尺寸档位中最高：' + best.width + ' × ' + best.height + (best.bitrate ? ' · ' + (best.bitrate / 1000000).toFixed(2) + ' Mbps' : '');
            capture(best.url, task);
          }
        } else if (/^https:\/\//i.test(snapshot.src)) {
          task.selectedWidth = snapshot.width || 0;
          task.selectedHeight = snapshot.height || 0;
          task.qualityDescription = '当前播放画质' + (snapshot.width && snapshot.height ? '：' + snapshot.width + ' × ' + snapshot.height : '（分辨率未知）');
          capture(snapshot.src, task);
        }
      } catch (error) {
        if (active === task && !task.downloading && !task.settled) diagnostic('preview-read-failed', { reason: error.code === 'PREVIEW_READ_TIMEOUT' ? 'timeout' : 'page-unavailable' });
      } finally { task.polling = false; }
    }, 1500);
    diagnostic('preview-navigation-start', { mode: task.quality });
    currentPreview.loadURL(target.url).catch(error => {
      if (active !== task || task.downloading || task.settled) return;
      diagnostic('preview-navigation-failed', { reason: 'load-failed' });
      send({ message: '页面打开失败：' + error.message });
      settle(task, 'failed', { message: '页面打开失败：' + error.message });
    });
  } catch (error) {
    diagnostic('preview-opening-failed', { reason: 'window-initialization' });
    send({ message: '预览窗口打开失败：' + error.message });
    settle(task, 'failed', { message: '预览窗口打开失败：' + error.message });
  }
}
function runItem(item, quality, signal) {
  return new Promise(resolve => {
    const ses = session.fromPartition('persist:douyin-preview');
    ses.setPermissionRequestHandler((contents, permission, callback) => callback(false));
    ses.setPermissionCheckHandler(() => false);
    const task = {
      session: ses, abort: new AbortController(), downloading: false, quality, signal,
      qualityDescription: quality === 'highest' ? '正在识别平台提供的画质档位…' : '当前播放画质（兼容模式）',
      itemId: item.id, position: queue.items().findIndex(value => value.id === item.id) + 1,
      settled: false, finish: resolve
    };
    active = task;
    task.onAbort = () => { if (!task.settled) { task.abort.abort(signal.reason); settle(task, 'canceled', { message: '已取消。' }); clearPreview(); } };
    signal.addEventListener('abort', task.onAbort, { once: true });
    send({ busy: true, message: `正在解析分享链接…（队列第 ${task.position} 条）`, folder, progress: null, quality: task.qualityDescription });
    resolveShare(item.url, {
      fallback: (address, options) => ses.fetch(address, options),
      signal: task.abort.signal,
      onStage: stage => diagnostic('share-resolution', stage)
    }).then(target => {
      if (task.settled) return;
      diagnostic('share-resolved', { videoId: target.id });
      clearTimeout(task.timer);
      startAcquisition(task, item, target);
    }).catch(error => {
      if (task.settled) return;
      diagnostic('share-resolution-failed', { reason: error?.code || 'request' });
      send({ message: '链接解析失败：' + error.message });
      settle(task, 'failed', { message: '链接解析失败：' + error.message });
    });
  });
}
async function runQueue(quality) {
  queueQuality = quality;
  for (;;) {
    await queue.run(async (item, { signal }) => {
      const outcome = await runItem(item, quality, signal);
      if (outcome.state === 'done') return outcome.result;
      const error = new Error(outcome.message || '下载失败。');
      if (outcome.state === 'canceled') error.name = 'AbortError';
      throw error;
    }).catch(() => {});
    // A retry can land just as the loop drains; pick it up instead of leaving it pending.
    if (queue.snapshot().counts.pending === 0) break;
  }
  if (active) stop('已取消。');
  clearPreview();
  diagnostic('queue-finished');
}
app.whenReady().then(() => {
  diagnostic('app-ready');
  folder = path.join(app.getPath('videos'), '抖音下载');
  history = createHistory({ file: path.join(app.getPath('userData'), 'download-history.json') });
  queue = createQueue({ onChange: snapshot => send({ busy: snapshot.busy, queue: snapshot }) });
  mainWindow = new BrowserWindow({ width: 880, height: 760, minWidth: 700, minHeight: 620, title: '抖音视频下载', autoHideMenuBar: true, webPreferences: { preload: path.join(__dirname, 'preload.cjs'), contextIsolation: true, sandbox: true, nodeIntegration: false } });
  mainWindow.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  mainWindow.webContents.on('will-navigate', event => event.preventDefault());
  mainWindow.loadFile(path.join(__dirname, 'index.html'));
  mainWindow.webContents.on('did-finish-load', () => {
    diagnostic('main-window-loaded');
    send({ queue: queue.snapshot(), history: history.load(), folder });
    if (process.argv.includes('--smoke-test')) {
      const preferences = mainWindow.webContents.getLastWebPreferences();
      fs.writeFileSync(path.join(diagnosticDirectory, 'smoke-result.json'), JSON.stringify({ loaded: true, packaged: app.isPackaged, electron: process.versions.electron, security: { sandbox: preferences.sandbox, contextIsolation: preferences.contextIsolation, nodeIntegration: preferences.nodeIntegration } }, null, 2));
      setTimeout(() => app.quit(), 1000);
    }
  });
  mainWindow.webContents.on('did-fail-load', (_, code, description) => diagnostic('main-window-load-failed', { code, description }));
  function trusted(event) { if (event.sender !== mainWindow.webContents || event.senderFrame !== mainWindow.webContents.mainFrame) throw new Error('不允许的请求。'); }
  function trustedPreview(event) {
    try {
      return active && !active.downloading && active.quality === 'highest' && previewWindow && !previewWindow.isDestroyed()
        && event.sender === previewWindow.webContents && event.senderFrame === previewWindow.webContents.mainFrame
        && videoTarget(previewWindow.webContents.getURL())?.id === active.targetId;
    } catch { return false; }
  }
  ipcMain.on('preview-metadata', (event, text) => {
    if (!trustedPreview(event) || typeof text !== 'string' || text.length > 4 * 1024 * 1024) return;
    try {
      const data = JSON.parse(text);
      diagnostic('preview-metadata-received', { bytes: Buffer.byteLength(text, 'utf8') });
      active.consider?.(data);
    } catch {}
  });
  ipcMain.on('preview-observer-state', (event, state) => {
    if (trustedPreview(event) && ['ready', 'unavailable'].includes(state)) diagnostic('metadata-observer-' + state, { transport: 'page-observer' });
  });
  ipcMain.handle('paste', event => { trusted(event); return clipboard.readText(); });
  ipcMain.handle('choose', async event => {
    trusted(event); if (queue && queue.snapshot().busy) return folder;
    const result = await dialog.showOpenDialog(mainWindow, { title: '选择视频保存文件夹', defaultPath: folder, properties: ['openDirectory', 'createDirectory'] });
    if (!result.canceled) folder = result.filePaths[0];
    return folder;
  });
  ipcMain.handle('open', async event => { trusted(event); if (lastFile && fs.existsSync(lastFile)) shell.showItemInFolder(lastFile); else { await fs.promises.mkdir(folder, { recursive: true }); await shell.openPath(folder); } });
  ipcMain.handle('open-saved', async (event, file) => { trusted(event); if (typeof file === 'string' && fs.existsSync(file)) shell.showItemInFolder(file); });
  ipcMain.handle('history', event => { trusted(event); return history.load(); });
  ipcMain.handle('cancel', event => {
    trusted(event);
    const canceled = queue.cancel();
    if (active) stop('已取消。');
    send({ busy: false, message: canceled ? `已取消，另有 ${canceled} 条待下载链接被取消。` : '已取消。', queue: queue.snapshot() });
  });
  ipcMain.handle('retry', async (event, id) => {
    trusted(event);
    if (!queue.retry(id)) return { error: '只能重试失败或已取消的项目。' };
    send({ message: '已重新加入队列。', queue: queue.snapshot() });
    if (!loop) loop = runQueue(queueQuality).finally(() => { loop = null; });
    return { retried: true, queue: queue.snapshot() };
  });
  ipcMain.handle('remove', (event, id) => { trusted(event); const removed = queue.remove(id); send({ queue: queue.snapshot() }); return removed; });
  ipcMain.handle('preview', event => { trusted(event); if (previewController && !previewController.window.isDestroyed()) previewController.show(); else if (active) active.previewRequested = true; });
  ipcMain.handle('start', async (event, text, quality = 'highest') => {
    trusted(event);
    if (!['highest', 'current'].includes(quality)) return { error: '不支持的画质模式。' };
    let urls;
    try { urls = shareUrls(text); } catch (error) { return { error: error.message }; }
    const added = queue.enqueue(urls);
    if (!added.added) return { started: Boolean(queue.busy), message: '这些链接已经在队列里了。', queue: queue.snapshot() };
    if (!loop) loop = runQueue(quality).finally(() => { loop = null; });
    return { started: true, queued: added.added, duplicates: added.duplicates, folder, queue: queue.snapshot() };
  });
  mainWindow.on('closed', () => { queue?.cancel(); clearPreview(); app.quit(); });
});
app.on('before-quit', () => { active?.abort.abort(); clearPreview(); });
app.on('window-all-closed', () => app.quit());
