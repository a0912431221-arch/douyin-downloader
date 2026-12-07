const el = id => document.getElementById(id);
const api = window.downloader;
const STATE_TEXT = { pending: '等待中', running: '下载中', done: '已完成', failed: '失败', canceled: '已取消' };

function label(item) {
  const match = String(item.url || '').match(/\/video\/(\d{10,30})/);
  if (match) return '视频 ' + match[1];
  try { return new URL(item.url).pathname.replace(/\/$/, '') || item.url; } catch { return item.url || ''; }
}

function renderQueue(snapshot) {
  const list = el('queue');
  if (!list) return;
  list.replaceChildren();
  const items = (snapshot && snapshot.items) || [];
  list.hidden = items.length === 0;
  for (const item of items) {
    const row = document.createElement('li');
    row.className = 'queue-item ' + item.state;
    const state = document.createElement('span');
    state.className = 'state';
    state.textContent = STATE_TEXT[item.state] || item.state;
    const name = document.createElement('span');
    name.className = 'label';
    name.textContent = (item.result && item.result.file ? item.result.file.split(/[\\/]/).pop() + ' · ' : '') + label(item) + (item.error ? ' · ' + item.error : '');
    row.append(state, name);
    if (item.state === 'failed' || item.state === 'canceled') {
      const retry = document.createElement('button');
      retry.className = 'sub tiny';
      retry.textContent = '重试';
      retry.onclick = () => api.retry(item.id);
      row.append(retry);
    } else if (item.state === 'pending') {
      const remove = document.createElement('button');
      remove.className = 'sub tiny';
      remove.textContent = '移除';
      remove.onclick = () => api.remove(item.id);
      row.append(remove);
    } else if (item.state === 'done' && item.result && item.result.file) {
      const open = document.createElement('button');
      open.className = 'sub tiny';
      open.textContent = '打开位置';
      open.onclick = () => api.openSaved(item.result.file);
      row.append(open);
    }
    list.append(row);
  }
}

function renderHistory(entries) {
  const list = el('history');
  if (!list || !Array.isArray(entries)) return;
  list.replaceChildren();
  list.hidden = entries.length === 0;
  for (const entry of entries.slice(0, 8)) {
    const row = document.createElement('li');
    const name = document.createElement('span');
    name.className = 'label';
    name.textContent = entry.name + (entry.quality ? ' · ' + entry.quality : '');
    const open = document.createElement('button');
    open.className = 'sub tiny';
    open.textContent = '打开位置';
    open.onclick = () => api.openSaved(entry.file);
    row.append(name, open);
    list.append(row);
  }
}

function status(data) {
  if (data.message) el('status').textContent = data.message;
  if (data.folder) el('folder').textContent = '保存位置：' + data.folder;
  if ('progress' in data) { if (data.progress === null) el('progress').removeAttribute('value'); else el('progress').value = data.progress; }
  if (data.quality) el('quality-status').textContent = data.quality;
  if ('busy' in data) { el('start').disabled = data.busy; el('choose').disabled = data.busy; el('quality').disabled = data.busy; el('cancel').disabled = !data.busy; }
  if (data.queue) renderQueue(data.queue);
  if (data.history) renderHistory(data.history);
}
function action(fn) { return async () => { try { await fn(); } catch (error) { status({ message: '操作失败：' + error.message }); } }; }
el('paste').onclick = action(async () => { el('share').value = await api.paste(); });
el('choose').onclick = action(async () => status({ folder: await api.choose() }));
el('start').onclick = action(async () => {
  el('quality-status').textContent = '';
  const result = await api.start(el('share').value, el('quality').value);
  if (result.error) status({ message: result.error });
  if (result.message) status({ message: result.message });
  if (result.queue) status({ queue: result.queue });
});
el('cancel').onclick = action(() => api.cancel());
el('open').onclick = action(() => api.open());
el('preview').onclick = action(() => api.preview());
api.onStatus(status);
action(async () => renderHistory(await api.history()))();
