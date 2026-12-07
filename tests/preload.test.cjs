const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const detail = 'https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=7708004713992434027';

function loadPreload({ href = 'https://www.douyin.com/video/7708004713992434027', body = '{"aweme_detail":{"aweme_id":"7708004713992434027"}}' } = {}) {
  const sent = [];
  const fetch = async () => new Response(body, { headers: { 'content-type': 'application/json' } });
  class XHR extends EventTarget {
    open(_method, url) { this.responseURL = new URL(url, href).href; }
    getResponseHeader() { return 'application/json'; }
    send() { this.status = 200; this.responseText = body; this.dispatchEvent(new Event('load')); }
  }
  const page = vm.createContext({ location: { href }, fetch, XMLHttpRequest: XHR, URL, TextDecoder, setTimeout, clearTimeout });
  const electron = {
    contextBridge: {
      exposeInMainWorld(name, value) { page[name] = value; },
      executeInMainWorld({ func }) { return vm.runInContext('(' + func.toString() + ')()', page); }
    },
    ipcRenderer: { send: (channel, value) => sent.push({ channel, value }) }
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../app/preview-preload.cjs'), 'utf8'), { require: name => { assert.equal(name, 'electron'); return electron; } });
  return { page, sent, fetch };
}

test('sandbox preview hook reports allowed fetch JSON without consuming or changing the page response', async () => {
  const fixture = loadPreload();
  const response = await fixture.page.fetch(detail);
  assert.equal((await response.json()).aweme_detail.aweme_id, '7708004713992434027');
  await new Promise(resolve => setTimeout(resolve, 10));
  const reports = fixture.sent.filter(item => item.channel === 'preview-metadata');
  assert.equal(reports.length, 1);
  assert.equal(JSON.parse(reports[0].value).aweme_detail.aweme_id, '7708004713992434027');
});

test('sandbox preview hook observes allowed XHR but ignores feed, external and malformed responses', async () => {
  const fixture = loadPreload();
  for (const url of ['https://attacker.test/aweme/v1/web/aweme/detail/', 'https://www.douyin.com/aweme/v1/web/aweme/feed/', detail]) {
    const xhr = new fixture.page.XMLHttpRequest(); xhr.open('GET', url); xhr.send();
  }
  assert.equal(fixture.sent.filter(item => item.channel === 'preview-metadata').length, 1);
  const malformed = loadPreload({ body: 'invalid JSON' });
  const response = await malformed.page.fetch(detail); await response.text();
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.equal(malformed.sent.filter(item => item.channel === 'preview-metadata').length, 0);
});

test('preview hooks remain disabled for about:blank and oversized reports are rejected', async () => {
  const blank = loadPreload({ href: 'about:blank' });
  assert.equal(blank.page.fetch, blank.fetch);
  const fixture = loadPreload();
  fixture.page.__douyinMetadataObserver.report('x'.repeat(4 * 1024 * 1024 + 1));
  assert.equal(fixture.sent.filter(item => item.channel === 'preview-metadata').length, 0);
});
