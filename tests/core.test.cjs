const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { shareUrl, shareUrls, videoTarget, resolveVideo, resolveShare, saveVideo } = require('../app/core.cjs');

const shortLink = 'https://v.douyin.com/MTDzuLeelE0/';
const redirectTo = id => new Response(null, { status: 302, headers: { location: 'https://www.douyin.com/video/' + id } });

test('share resolution uses the primary transport without invoking fallback on success', async () => {
  let fallbackCalls = 0;
  const result = await resolveShare(shortLink, {
    request: async () => redirectTo('7708004713992434027'),
    fallback: async () => { fallbackCalls++; throw new Error('Fallback must not run'); }
  });
  assert.equal(result.id, '7708004713992434027');
  assert.equal(fallbackCalls, 0);
});

test('share resolution falls back when the first transport ignores its timeout abort', async () => {
  let primarySignal, fallbackCalls = 0;
  const result = await resolveShare(shortLink, {
    request: (_url, options) => { primarySignal = options.signal; return new Promise(() => {}); },
    fallback: async () => { fallbackCalls++; return redirectTo('7708004713992434027'); },
    timeoutMs: 15
  });
  assert.equal(result.id, '7708004713992434027');
  assert.equal(primarySignal.aborted, true);
  assert.equal(fallbackCalls, 1);
});

test('share resolution rejects after bounded attempts even when both transports hang', async () => {
  const hung = () => new Promise(() => {});
  await assert.rejects(resolveShare(shortLink, { request: hung, fallback: hung, timeoutMs: 15 }), error => error.code === 'ETIMEDOUT');
});

test('share resolution cancellation promptly settles without starting the fallback', async () => {
  const controller = new AbortController();
  let fallbackCalls = 0;
  const pending = resolveShare(shortLink, {
    request: () => new Promise(() => {}),
    fallback: async () => { fallbackCalls++; return redirectTo('7708004713992434027'); },
    signal: controller.signal,
    timeoutMs: 1000
  });
  controller.abort();
  await assert.rejects(pending, error => error.name === 'AbortError');
  assert.equal(fallbackCalls, 0);
});

test('late results from a timed-out transport cannot replace the fallback video', async () => {
  let completePrimary;
  const stages = [];
  const result = await resolveShare(shortLink, {
    request: () => new Promise(resolve => { completePrimary = resolve; }),
    fallback: async () => redirectTo('7708004713992434027'),
    onStage: stage => stages.push(stage),
    timeoutMs: 15
  });
  completePrimary(redirectTo('7708565670058129913'));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(result.id, '7708004713992434027');
  assert.equal(stages.filter(stage => stage.phase === 'resolved').length, 1);
  assert.equal(stages.find(stage => stage.phase === 'resolved').transport, 'fallback');
});
test('the currently opened video modal overrides the background video URL', () => {
  assert.deepEqual(videoTarget('https://www.douyin.com/video/7708004713992434027?modal_id=7708565670058129913'), { id: '7708565670058129913', url: 'https://www.douyin.com/video/7708565670058129913' });
});
test('resolves the complete short share to a canonical PC video URL and stable target ID', async () => {
  const routes = new Map([
    ['https://v.douyin.com/MTDzuLeelE0/', new Response(null, { status: 302, headers: { location: 'https://www.iesdouyin.com/share/video/7708004713992434027/?region=CN' } })],
    ['https://www.iesdouyin.com/share/video/7708004713992434027/?region=CN', new Response(null, { status: 200 })]
  ]);
  const calls = [];
  const result = await resolveVideo('复制打开抖音 https://v.douyin.com/MTDzuLeelE0/ 看作品', async url => { calls.push(url); return routes.get(url); });
  assert.deepEqual(result, { id: '7708004713992434027', url: 'https://www.douyin.com/video/7708004713992434027' });
  assert.equal(calls[0], 'https://v.douyin.com/MTDzuLeelE0/');
});
test('shortlink resolution rejects external redirects and unsupported pages', async () => {
  await assert.rejects(resolveVideo('https://v.douyin.com/test/', async () => new Response(null, { status: 302, headers: { location: 'https://attacker.test/video/7708004713992434027' } })), /没有找到抖音链接/);
  await assert.rejects(resolveVideo('https://www.douyin.com/user/example', async () => new Response(null, { status: 200 })), /未找到单条视频/);
});
test('collects every distinct Douyin link from one paste in order, capping a batch', () => {
  const text = '第一条 https://v.douyin.com/AAA/ 复制打开\n第二条 https://www.douyin.com/video/7708004713992434027\n重复 https://v.douyin.com/AAA/';
  assert.deepEqual(shareUrls(text).map(url => new URL(url).pathname), ['/AAA/', '/video/7708004713992434027']);
  const many = Array.from({ length: 25 }, (_, index) => `https://v.douyin.com/L${index}/`).join('\n');
  assert.equal(shareUrls(many).length, 20);
  assert.throws(() => shareUrls('https://v.douyin.com.evil.test/a'), /没有找到抖音链接/);
  assert.equal(shareUrl(text), 'https://v.douyin.com/AAA/');
});
test('recognizes a Douyin link inside full share text and rejects lookalike domains', () => {
  assert.equal(shareUrl('4.82 复制打开抖音 https://v.douyin.com/V4tUf6FJHhs/ 07/14'), 'https://v.douyin.com/V4tUf6FJHhs/');
  for (const input of ['https://v.douyin.com.evil.test/a', 'https://evil.test/douyin.com', 'file:///etc/passwd', '', 'https://name:secret@v.douyin.com/a']) assert.throws(() => shareUrl(input), /没有找到抖音链接/);
});
test('saves complete MP4 bytes and removes the temporary file', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'douyin-core-'));
  try {
    const body = Buffer.alloc(64); body.write('ftyp', 4); const target = path.join(dir, 'video.mp4');
    const result = await saveVideo(new Response(body, { headers: { 'content-type': 'video/mp4', 'content-length': '64' } }), target);
    assert.equal(result.bytes, 64); assert.deepEqual(await fs.readFile(target), body); assert.deepEqual(await fs.readdir(dir), ['video.mp4']);
  } finally { await fs.rm(dir, { recursive: true, force: true }); }
});
test('rejects an HTML error response and a partial-range response with clear messages', async () => {
  await assert.rejects(saveVideo(new Response('not video', { headers: { 'content-type': 'text/html' } }), 'unused.mp4'), /不是视频文件/);
  await assert.rejects(saveVideo(new Response('partial', { status: 206, headers: { 'content-type': 'video/mp4' } }), 'unused.mp4'), /未返回完整文件/);
});
test('failed or canceled downloads leave no finished or temporary file', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'douyin-core-'));
  try {
    const target = path.join(dir, 'video.mp4');
    await assert.rejects(saveVideo(new Response(Buffer.alloc(64), { headers: { 'content-type': 'video/mp4' } }), target), /不是完整 MP4/);
    assert.deepEqual(await fs.readdir(dir), []);
    const controller = new AbortController(); controller.abort();
    await assert.rejects(saveVideo(new Response(Buffer.alloc(64), { headers: { 'content-type': 'video/mp4' } }), target, { signal: controller.signal }));
    assert.deepEqual(await fs.readdir(dir), []);
  } finally { await fs.rm(dir, { recursive: true, force: true }); }
});
test('a preexisting temporary file is never deleted or overwritten', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'douyin-core-'));
  try {
    const target = path.join(dir, 'video.mp4');
    await fs.writeFile(target + '.part', 'existing');
    await assert.rejects(saveVideo(new Response(Buffer.alloc(64), { headers: { 'content-type': 'video/mp4' } }), target));
    assert.equal(await fs.readFile(target + '.part', 'utf8'), 'existing');
  } finally { await fs.rm(dir, { recursive: true, force: true }); }
});
