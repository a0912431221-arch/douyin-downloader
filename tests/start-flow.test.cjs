const { test } = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { createRequire } = require('node:module');
const mainPath = path.resolve(__dirname, '../app/main.cjs');

async function application({ manualClock = false } = {}) {
  const handlers = new Map(), listeners = new Map(), windows = [], statuses = [], logs = [], timers = [], intervals = [];
  const schedule = (callback, delay) => { const timer = { callback, delay }; timers.push(timer); return timer; };
  const unschedule = timer => { if (timer) timer.canceled = true; };
  class DebuggerAdapter extends EventEmitter {
    isAttached() { return this.attached === true; }
    attach() { this.attached = true; this.attachCalls = (this.attachCalls || 0) + 1; }
    detach() { this.attached = false; }
    sendCommand(method) {
      if (method === 'Network.enable') return new Promise(resolve => { this.enable = resolve; if (this.navigated) resolve(); });
      return Promise.resolve({});
    }
  }
  class WindowAdapter extends EventEmitter {
    constructor(options) {
      super(); this.options = options; this.visible = options.show !== false;
      this.webContents = new EventEmitter();
      Object.assign(this.webContents, {
        mainFrame: {}, debugger: new DebuggerAdapter(),
        setWindowOpenHandler() {}, setAudioMuted() {},
        send: (_channel, value) => statuses.push(value),
        getURL: () => this.url || 'about:blank',
        executeJavaScript: () => new Promise(() => {})
      });
      windows.push(this);
    }
    loadFile() { return Promise.resolve(); }
    loadURL(url) {
      this.url = url;
      this.webContents.debugger.navigated = true;
      this.webContents.debugger.enable?.();
      this.webContents.emit('did-finish-load');
      return Promise.resolve();
    }
    isDestroyed() { return this.destroyed === true; }
    show() { this.visible = true; }
    focus() {}
    hide() { this.visible = false; }
    close() { let prevented = false; this.emit('close', { preventDefault() { prevented = true; } }); if (!prevented) { this.destroyed = true; this.emit('closed'); } }
  }
  const app = Object.assign(new EventEmitter(), { whenReady: () => Promise.resolve(), getPath: () => __dirname, getVersion: () => 'test', quit() {} });
  const electron = { app, BrowserWindow: WindowAdapter, ipcMain: { handle: (name, handler) => handlers.set(name, handler), on: (name, handler) => listeners.set(name, handler) }, session: { fromPartition: () => ({ setPermissionRequestHandler() {}, setPermissionCheckHandler() {} }) } };
  const realRequire = createRequire(mainPath);
  vm.runInNewContext(fs.readFileSync(mainPath, 'utf8'), {
    require: name => name === 'electron' ? electron : name === 'node:fs' ? { mkdirSync() {}, appendFileSync(_path, text) { logs.push(JSON.parse(text)); } } : realRequire(name),
    __dirname: path.dirname(mainPath), process, console, AbortController,
    setTimeout: manualClock ? schedule : setTimeout, clearTimeout: manualClock ? unschedule : clearTimeout,
    setInterval: manualClock ? (callback, delay) => { const interval = { callback, delay }; intervals.push(interval); return interval; } : setInterval,
    clearInterval: manualClock ? unschedule : clearInterval
  });
  await new Promise(resolve => setImmediate(resolve));
  const event = { sender: windows[0].webContents, senderFrame: windows[0].webContents.mainFrame };
  return { handlers, listeners, windows, statuses, logs, event, timers, intervals, cleanup() { handlers.get('cancel')(event); app.emit('before-quit'); } };
}

test('one paste with several links fills a sequential queue and cancel clears the rest', async () => {
  const app = await application();
  try {
    const text = '第一条 https://www.douyin.com/video/7708004713992434027\n第二条 https://www.douyin.com/video/7708565670058129913';
    const result = await app.handlers.get('start')(app.event, text, 'highest');
    assert.equal(result.queued, 2);
    assert.equal(result.queue.items.length, 2);
    assert.equal(result.queue.items.filter(item => item.state === 'pending').length + result.queue.items.filter(item => item.state === 'running').length, 2);
    const duplicate = await app.handlers.get('start')(app.event, text, 'highest');
    assert.equal(duplicate.queued, undefined);
    assert.match(duplicate.message, /已经在队列里/);
    app.handlers.get('cancel')(app.event);
    const last = app.statuses.at(-1);
    assert.equal(last.busy, false);
    assert.equal(last.queue.items.every(item => ['canceled', 'failed'].includes(item.state)), true);
    assert.match(last.message, /已取消/);
  } finally { app.cleanup(); }
});

test('start rejects a paste without a Douyin link and unsupported quality modes', async () => {
  const app = await application();
  try {
    const missing = await app.handlers.get('start')(app.event, 'https://example.test/video', 'highest');
    assert.match(missing.error, /没有找到抖音链接/);
    const unsupported = await app.handlers.get('start')(app.event, 'https://www.douyin.com/video/7708004713992434027', 'ultra');
    assert.match(unsupported.error, /不支持的画质模式/);
    const history = await app.handlers.get('history')(app.event);
    assert.equal(Array.isArray(history), true);
  } finally { app.cleanup(); }
});

test('highest mode starts navigation and updates status without waiting for debugger initialization', async () => {
  const app = await application();
  const started = app.handlers.get('start')(app.event, 'https://www.douyin.com/video/7708004713992434027', 'highest');
  try {
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(app.windows[1]?.url, 'https://www.douyin.com/video/7708004713992434027');
    assert.match(app.statuses.at(-1).message, /后台|画质/);
    assert.equal(app.windows[1].visible, false);
    assert.equal(app.windows[1].webContents.debugger.attachCalls || 0, 0, 'background acquisition never invokes the native debugger');
    assert.equal((await started).started, true);
  } finally { app.cleanup(); await started; }
});

test('hung page reads expire and the acquisition deadline exits busy state with an actionable error', async () => {
  const app = await application({ manualClock: true });
  try {
    await app.handlers.get('start')(app.event, 'https://www.douyin.com/video/7708004713992434027', 'highest');
    const polling = app.intervals[0].callback();
    await new Promise(resolve => setImmediate(resolve));
    const readDeadline = app.timers.find(timer => timer.delay === 4000 && !timer.canceled);
    assert.ok(readDeadline, 'page script execution has a real deadline');
    readDeadline.callback();
    await polling;
    assert.equal(app.logs.some(entry => entry.event === 'preview-read-failed' && entry.reason === 'timeout'), true);
    const nextPolling = app.intervals[0].callback();
    await new Promise(resolve => setImmediate(resolve));
    const acquisitionDeadline = app.timers.find(timer => timer.delay === 20000 && !timer.canceled);
    assert.ok(acquisitionDeadline, 'whole acquisition has a deadline before initialization can stall');
    acquisitionDeadline.callback();
    await nextPolling;
    assert.equal(app.statuses.at(-1).busy, false);
    assert.ok(app.statuses.some(entry => /20 秒.*画质.*预览.*兼容模式/.test(entry.message || '')), 'the failure reason reaches the listener');
    assert.equal(app.statuses.at(-1).queue.counts.failed, 1);
    assert.equal(app.windows[1].visible, false);
    assert.equal(app.logs.some(entry => entry.event === 'acquisition-no-candidates'), true);
    assert.equal(app.logs.some(entry => entry.event === 'download-complete'), false);
  } finally { app.cleanup(); }
});
