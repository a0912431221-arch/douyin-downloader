// Validates only the production save path using an already obtained real MP4.
// This is deliberately not described as a fresh Douyin extraction or GUI E2E.
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { saveVideo } = require('../app/core.cjs');
const original = path.join(__dirname, 'douyin-7708004713992434027.mp4');
const replayed = path.join(__dirname, 'replayed-save.mp4');
const hash = file => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const server = http.createServer((request, response) => {
  response.writeHead(200, { 'content-type': 'video/mp4', 'content-length': fs.statSync(original).size });
  fs.createReadStream(original).pipe(response);
});
server.listen(0, '127.0.0.1', async () => {
  try {
    const response = await fetch('http://127.0.0.1:' + server.address().port + '/video');
    const result = await saveVideo(response, replayed);
    const expected = hash(original), actual = hash(replayed);
    if (actual !== expected) throw new Error('Saved MP4 bytes differ from source');
    fs.writeFileSync(path.join(__dirname, 'replay-save-result.json'), JSON.stringify({ checkedAt: new Date().toISOString(), scope: 'production saveVideo with local HTTP replay of real Douyin MP4; not fresh extraction or GUI E2E', bytes: result.bytes, originalSha256: expected, savedSha256: actual, matched: true }, null, 2));
    fs.unlinkSync(replayed);
    console.log('Production save path replay PASS:', result.bytes, 'bytes;', actual);
  } catch (error) { console.error(error); process.exitCode = 1; }
  finally { server.close(); }
});
