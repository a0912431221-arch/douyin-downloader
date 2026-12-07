const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function makeElement(tag = 'div') {
  return {
    tagName: tag, children: [], className: '', textContent: '', hidden: false, disabled: false, value: '', attrs: {},
    append(...children) { this.children.push(...children); },
    replaceChildren(...children) { this.children = children; },
    removeAttribute(name) { delete this.attrs[name]; },
    setAttribute(name, value) { this.attrs[name] = value; }
  };
}

function loadRenderer() {
  const nodes = new Map();
  const calls = [];
  const element = id => { if (!nodes.has(id)) nodes.set(id, makeElement()); return nodes.get(id); };
  for (const id of ['progress']) element(id).value = '0';
  const api = {
    paste: async () => '', choose: async () => 'C:/videos', start: async () => ({ started: true }),
    cancel: async () => {}, open: async () => {}, openSaved: async file => { calls.push(['openSaved', file]); },
    preview: async () => {}, retry: async id => { calls.push(['retry', id]); }, remove: async id => { calls.push(['remove', id]); },
    history: async () => [], onStatus: callback => { api.emit = callback; }
  };
  const document = { getElementById: element, createElement: makeElement };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../app/renderer.js'), 'utf8'), { document, window: { downloader: api }, URL });
  return { element, api, calls };
}

test('queue rows show the item state, add retry for failures and open-location for finished files', async () => {
  const { element, api, calls } = loadRenderer();
  api.emit({
    busy: true, queue: {
      items: [
        { id: 'q1', url: 'https://www.douyin.com/video/7708004713992434027', state: 'running' },
        { id: 'q2', url: 'https://v.douyin.com/BBB/', state: 'failed', error: '下载失败：连接中断' },
        { id: 'q3', url: 'https://www.douyin.com/video/7708565670058129913', state: 'done', result: { file: 'C:/videos/a.mp4' } }
      ], counts: { pending: 0, running: 1, done: 1, failed: 1, canceled: 0 }, busy: true
    }
  });
  const rows = element('queue').children;
  assert.equal(rows.length, 3);
  assert.equal(element('queue').hidden, false);
  assert.equal(rows[0].className, 'queue-item running');
  assert.equal(rows[0].children[0].textContent, '下载中');
  assert.match(rows[0].children[1].textContent, /视频 7708004713992434027/);
  assert.equal(rows[1].children[1].textContent, '/BBB · 下载失败：连接中断');
  const retry = rows[1].children[2];
  assert.equal(retry.textContent, '重试');
  retry.onclick();
  assert.deepEqual(calls, [['retry', 'q2']]);
  const open = rows[2].children[2];
  assert.equal(open.textContent, '打开位置');
  open.onclick();
  assert.deepEqual(calls.at(-1), ['openSaved', 'C:/videos/a.mp4']);
  assert.equal(element('start').disabled, true);
  assert.equal(element('cancel').disabled, false);
});

test('recent downloads render from the persisted history and stay hidden when empty', async () => {
  const { element, api, calls } = loadRenderer();
  api.emit({ history: [{ name: 'a.mp4', quality: '1080 × 1920', file: 'C:/videos/a.mp4' }] });
  const rows = element('history').children;
  assert.equal(element('history').hidden, false);
  assert.equal(rows[0].children[0].textContent, 'a.mp4 · 1080 × 1920');
  rows[0].children[1].onclick();
  assert.deepEqual(calls.at(-1), ['openSaved', 'C:/videos/a.mp4']);
  api.emit({ history: [] });
  assert.equal(element('history').hidden, true);
});
