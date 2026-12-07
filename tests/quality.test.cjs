const { test } = require('node:test');
const assert = require('node:assert/strict');
const { selectQuality } = require('../app/quality.cjs');

const targetId = '7708004713992434027';
test('selects highest resolution then bitrate from target snake_case detail without recommended video leakage', () => {
  const detail = { aweme_detail: { aweme_id: targetId, video: { bit_rate: [
    { bit_rate: 4000000, play_addr: { width: 720, height: 1280, url_list: ['https://media.example/720.mp4'] } },
    { bit_rate: 2000000, play_addr: { width: 1080, height: 1920, url_list: ['https://media.example/1080-low.mp4'] } },
    { bit_rate: 5000000, play_addr: { width: 1080, height: 1920, url_list: ['https://media.example/1080-high.mp4'] } }
  ] } }, recommended: [{ aweme_id: '7708565670058129913', video: { bit_rate: [{ bit_rate: 9000000, play_addr: { width: 2160, height: 3840, url_list: ['https://media.example/wrong.mp4'] } }] } }] };
  assert.deepEqual(selectQuality([detail], targetId), { url: 'https://media.example/1080-high.mp4', width: 1080, height: 1920, bitrate: 5000000 });
});

test('reads camelCase videoDetail bitrate variants and their src-address dimensions', () => {
  const payload = { videoDetail: { awemeId: targetId, video: { bitRateList: [
    { bitRate: 9000000, playAddr: [{ src: 'https://media.example/720.mp4', width: 720, height: 1280 }] },
    { bitRate: 6000000, playAddr: [{ src: 'https://media.example/1080.mp4?signature=Keep%2BThis', width: 1080, height: 1920 }] }
  ] } } };
  assert.deepEqual(selectQuality([payload], targetId), { url: 'https://media.example/1080.mp4?signature=Keep%2BThis', width: 1080, height: 1920, bitrate: 6000000 });
});

test('ignores insecure media and unrelated metadata, without inventing dimensions', () => {
  assert.equal(selectQuality([{ aweme_id: '7708565670058129913', video: { play_addr: { url_list: ['https://media.example/wrong'] } } }], targetId), null);
  const detail = { aweme_detail: { aweme_id: targetId, video: { bit_rate: [
    { bit_rate: 9000000, play_addr: { width: 2160, height: 3840, url_list: ['http://media.example/insecure', 'blob:example', 'https://media.example/list.m3u8'] } },
    { bit_rate: 1000000, play_addr: { url_list: ['https://media.example/unknown-size'] } }
  ] } } };
  assert.deepEqual(selectQuality([detail], targetId), { url: 'https://media.example/unknown-size', width: 0, height: 0, bitrate: 1000000 });
});

test('reads encoded RENDER_DATA, router assignment and pace JSON without evaluating scripts', () => {
  const detail = { aweme_detail: { aweme_id: targetId, video: { width: 1080, height: 1920, play_addr: { url_list: ['https://media.example/target'] } } } };
  for (const text of [encodeURIComponent(JSON.stringify(detail)), 'window._ROUTER_DATA = ' + JSON.stringify(detail) + ';', 'self.__pace_f.push(' + JSON.stringify([1, JSON.stringify(detail)]) + ');', 'self.__pace_f.push(' + JSON.stringify([1, '2:' + JSON.stringify(detail) + '\n']) + ');']) {
    assert.equal(selectQuality([text], targetId)?.url, 'https://media.example/target');
  }
  assert.equal(selectQuality(['globalThis.qualityTestExecuted = true;'], targetId), null);
  assert.equal(globalThis.qualityTestExecuted, undefined);
});

test('bounds nested and oversized data instead of traversing indefinitely', () => {
  const cyclic = {}; cyclic.self = cyclic;
  assert.equal(selectQuality([cyclic, 'x'.repeat(4 * 1024 * 1024 + 1)], targetId), null);
});
