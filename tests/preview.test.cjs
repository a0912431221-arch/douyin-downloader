const { test } = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { createPreview } = require('../app/preview.cjs');

class WindowAdapter extends EventEmitter {
  constructor(options) { super(); this.options = options; this.visible = options.show !== false; this.webContents = { setAudioMuted: value => { this.muted = value; } }; }
  isDestroyed() { return this.destroyed === true; }
  show() { this.visible = true; }
  focus() { this.focused = true; }
  hide() { this.visible = false; }
  close() { let prevented = false; this.emit('close', { preventDefault: () => { prevented = true; } }); if (!prevented) { this.destroyed = true; this.emit('closed'); } }
}

test('background preview stays hidden and muted until explicitly opened; closing hides without stopping', () => {
  const preview = createPreview(WindowAdapter, {});
  assert.equal(preview.window.visible, false);
  assert.equal(preview.window.muted, true);
  assert.equal(preview.window.options.webPreferences.backgroundThrottling, false);
  assert.equal(preview.window.options.webPreferences.sandbox, true);
  preview.show();
  assert.equal(preview.window.visible, true);
  preview.window.close();
  assert.equal(preview.window.visible, false);
  assert.equal(preview.window.isDestroyed(), false);
  preview.show();
  assert.equal(preview.window.visible, true);
  preview.destroy();
  assert.equal(preview.window.isDestroyed(), true);
});
