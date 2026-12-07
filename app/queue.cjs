const { videoTarget } = require('./core.cjs');

// Shared key for de-duplication: a recognizable target id wins over the raw link,
// so the same video pasted as a short link and as a canonical URL is queued once.
function keyOf(url) {
  try { return videoTarget(url)?.id || url; } catch { return url; }
}

function createQueue({ onChange = () => {} } = {}) {
  const items = [];
  let sequence = 0;
  let running = null;
  let runningPromise = null;
  let stopRequested = false;

  const emptyCounts = () => ({ pending: 0, running: 0, done: 0, failed: 0, canceled: 0 });
  const snapshot = () => {
    const counts = emptyCounts();
    for (const item of items) counts[item.state] = (counts[item.state] || 0) + 1;
    return { items: items.map(item => ({ ...item })), counts, busy: Boolean(running) };
  };
  const changed = () => { onChange(snapshot()); };

  function enqueue(urls) {
    const list = Array.isArray(urls) ? urls : [urls];
    const known = new Set(items.filter(item => ['pending', 'running'].includes(item.state)).map(item => item.key));
    let added = 0, duplicates = 0;
    for (const url of list) {
      if (typeof url !== 'string' || !url) continue;
      const key = keyOf(url);
      if (known.has(key)) { duplicates++; continue; }
      known.add(key);
      items.push({ id: 'q' + (++sequence), url, key, state: 'pending', error: null, result: null });
      added++;
    }
    if (added) changed();
    return { added, duplicates };
  }

  function retry(id) {
    const item = items.find(value => value.id === id);
    if (!item || !['failed', 'canceled'].includes(item.state)) return false;
    item.state = 'pending';
    item.error = null;
    item.result = null;
    changed();
    return true;
  }

  function remove(id) {
    const index = items.findIndex(value => value.id === id);
    if (index < 0 || items[index].state === 'running') return false;
    items.splice(index, 1);
    changed();
    return true;
  }

  function cancel() {
    stopRequested = true;
    let canceled = 0;
    if (running) {
      running.controller.abort(new Error('已取消。'));
      if (running.item.state === 'running') { running.item.state = 'canceled'; running.item.error = '已取消'; canceled++; }
    }
    for (const item of items) {
      if (item.state === 'pending') { item.state = 'canceled'; item.error = '已取消'; canceled++; }
    }
    if (canceled) changed();
    return canceled;
  }

  async function run(handler) {
    if (runningPromise) return runningPromise;
    if (!items.some(item => item.state === 'pending')) return;
    stopRequested = false;
    runningPromise = (async () => {
      try {
        for (;;) {
          const item = stopRequested ? null : items.find(value => value.state === 'pending');
          if (!item) break;
          const controller = new AbortController();
          running = { item, controller };
          item.state = 'running';
          item.error = null;
          changed();
          try {
            const result = await handler(item, { signal: controller.signal });
            item.state = 'done';
            item.result = result || null;
          } catch (error) {
            if (controller.signal.aborted || error?.name === 'AbortError') { item.state = 'canceled'; item.error = '已取消'; }
            else { item.state = 'failed'; item.error = error?.message || String(error); }
          }
          running = null;
          changed();
        }
      } finally {
        running = null;
        runningPromise = null;
        changed();
      }
    })();
    return runningPromise;
  }

  return { enqueue, run, retry, remove, cancel, snapshot, items: () => snapshot().items, get busy() { return Boolean(running); } };
}

module.exports = { createQueue };
