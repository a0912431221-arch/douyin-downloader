const { test } = require('node:test');
const assert = require('node:assert/strict');
const { createQueue } = require('../app/queue.cjs');

const links = ['https://v.douyin.com/AAA/', 'https://v.douyin.com/BBB/', 'https://v.douyin.com/CCC/'];

test('runs queued links one at a time and keeps going after one fails', async () => {
  const queue = createQueue();
  const started = [];
  assert.deepEqual(queue.enqueue(links), { added: 3, duplicates: 0 });
  await queue.run(async item => {
    started.push(item.url);
    assert.equal(queue.snapshot().counts.running, 1);
    if (item.url.includes('BBB')) throw new Error('视频服务器未返回完整文件');
    return { file: 'C:/out/' + item.id + '.mp4', bytes: 64 };
  });
  assert.deepEqual(started, links);
  assert.deepEqual(queue.snapshot().items.map(item => item.state), ['done', 'failed', 'done']);
  assert.equal(queue.snapshot().items[1].error, '视频服务器未返回完整文件');
  assert.equal(queue.snapshot().counts.pending, 0);
  assert.equal(queue.snapshot().busy, false);
});

test('canceling stops the running item, aborts its signal and cancels everything still pending', async () => {
  const queue = createQueue();
  queue.enqueue(links);
  let aborted = 0, started = 0;
  const done = queue.run((item, { signal }) => new Promise((resolve, reject) => {
    started++;
    signal.addEventListener('abort', () => { aborted++; reject(signal.reason || new Error('已取消。')); }, { once: true });
  }));
  await new Promise(resolve => setImmediate(resolve));
  queue.cancel();
  await done;
  assert.equal(started, 1);
  assert.equal(aborted, 1);
  assert.deepEqual(queue.snapshot().items.map(item => item.state), ['canceled', 'canceled', 'canceled']);
  assert.equal(queue.snapshot().busy, false);
});

test('a failed item can be retried without re-pasting and is displayed again as pending', async () => {
  const queue = createQueue();
  queue.enqueue(links.slice(0, 1));
  const attempts = [];
  await queue.run(async item => {
    attempts.push(item.url);
    if (attempts.length === 1) throw new Error('网络中断');
    return { file: 'C:/out/retry.mp4' };
  });
  const [item] = queue.snapshot().items;
  assert.equal(item.state, 'failed');
  assert.equal(queue.retry(item.id), true);
  assert.equal(queue.snapshot().items[0].state, 'pending');
  await queue.run(async value => { attempts.push(value.url); return { file: 'C:/out/retry.mp4' }; });
  assert.deepEqual(attempts, [links[0], links[0]]);
  assert.equal(queue.snapshot().items[0].state, 'done');
  assert.equal(queue.retry('missing'), false);
});

test('duplicate links and links already queued are not added twice, and pending items can be removed', async () => {
  const queue = createQueue();
  assert.deepEqual(queue.enqueue(['https://v.douyin.com/AAA/', 'https://www.douyin.com/video/7708004713992434027']), { added: 2, duplicates: 0 });
  assert.deepEqual(queue.enqueue(['https://v.douyin.com/AAA/', 'https://www.douyin.com/video/7708004713992434027?modal_id=7708004713992434027']), { added: 0, duplicates: 2 });
  const pending = queue.snapshot().items.find(item => item.url.includes('AAA'));
  assert.equal(queue.remove(pending.id), true);
  assert.equal(queue.snapshot().items.length, 1);
  assert.equal(queue.snapshot().items[0].url.includes('7708004713992434027'), true);
  assert.equal(queue.remove('missing'), false);
});

test('watchers see the queue change from pending to running to finished', async () => {
  const seen = [];
  const queue = createQueue({ onChange: snapshot => seen.push(snapshot.counts.running + '/' + snapshot.counts.done) });
  queue.enqueue(links.slice(0, 1));
  await queue.run(async () => ({ file: 'C:/out/one.mp4' }));
  assert.deepEqual(seen, ['0/0', '1/0', '0/1', '0/1']);
});
