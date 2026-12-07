const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createHistory } = require('../app/history.cjs');

function temporaryDirectory() { return fs.mkdtempSync(path.join(os.tmpdir(), 'douyin-history-')); }

test('completed downloads survive a restart and are listed newest first', () => {
  const directory = temporaryDirectory();
  try {
    const file = path.join(directory, 'history.json');
    const first = createHistory({ file });
    first.add({ file: 'C:/videos/a.mp4', name: 'a.mp4', bytes: 64, videoId: '7708004713992434027', quality: '1080 × 1920' });
    first.add({ file: 'C:/videos/b.mp4', name: 'b.mp4', bytes: 128 });
    const reopened = createHistory({ file });
    assert.deepEqual(reopened.load().map(entry => entry.name), ['b.mp4', 'a.mp4']);
    assert.equal(reopened.load()[1].videoId, '7708004713992434027');
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the same saved file is recorded once and moved to the front', () => {
  const directory = temporaryDirectory();
  try {
    const history = createHistory({ file: path.join(directory, 'history.json') });
    history.add({ file: 'C:/videos/a.mp4', name: 'a.mp4' });
    history.add({ file: 'C:/videos/b.mp4', name: 'b.mp4' });
    history.add({ file: 'C:/videos/a.mp4', name: 'a.mp4' });
    assert.deepEqual(history.load().map(entry => entry.name), ['a.mp4', 'b.mp4']);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('history is capped so the file cannot grow without bound', () => {
  const directory = temporaryDirectory();
  try {
    const history = createHistory({ file: path.join(directory, 'history.json'), limit: 3 });
    for (let index = 0; index < 5; index++) history.add({ file: 'C:/videos/' + index + '.mp4', name: index + '.mp4' });
    assert.deepEqual(history.load().map(entry => entry.name), ['4.mp4', '3.mp4', '2.mp4']);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('missing or damaged history never breaks the app or loses the next entry', () => {
  const directory = temporaryDirectory();
  try {
    const file = path.join(directory, 'history.json');
    fs.writeFileSync(file, '{ not json');
    const history = createHistory({ file });
    assert.deepEqual(history.load(), []);
    history.add({ file: 'C:/videos/new.mp4', name: 'new.mp4' });
    assert.deepEqual(createHistory({ file }).load().map(entry => entry.name), ['new.mp4']);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('an unwritable history location is reported but never throws into the download flow', () => {
  const directory = temporaryDirectory();
  try {
    const history = createHistory({ file: directory });
    assert.deepEqual(history.add({ file: 'C:/videos/a.mp4', name: 'a.mp4' }).map(entry => entry.name), ['a.mp4']);
    assert.deepEqual(history.load(), []);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});
