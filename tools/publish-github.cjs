// One-shot GitHub publish: create the repository if needed, push the current
// branch and tag, then attach the release assets.
//
// Usage: GITHUB_TOKEN=ghp_xxx node tools/publish-github.mjs [--dry-run]
//        [--repo owner/name] [--tag v0.1.4] [--name "抖音下载器 0.1.4"]
//        [--body validation/RELEASE-0.1.4.md]
//        [--asset dist/douyin-downloader-windows-x64-0.1.4.zip --asset dist/douyin-downloader-android-0.1.0.apk]
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const args = process.argv.slice(2);
const flag = name => args.includes(name);
const value = (name, fallback) => {
  const index = args.indexOf(name);
  return index >= 0 && args[index + 1] ? args[index + 1] : fallback;
};
const dryRun = flag('--dry-run');
const token = process.env.GITHUB_TOKEN || '';
const repo = value('--repo', 'a0912431221-arch/douyin-downloader');
const tag = value('--tag', 'v0.1.4');
const name = value('--name', '抖音下载器 0.1.4（Windows）/ 0.1.0（Android）');
const bodyFile = value('--body', 'validation/RELEASE-0.1.4.md');
const assets = [];
for (let index = 0; index < args.length; index++) if (args[index] === '--asset' && args[index + 1]) assets.push(args[index + 1]);
if (!assets.length) assets.push('dist/douyin-downloader-windows-x64-0.1.4.zip', 'dist/douyin-downloader-android-0.1.0.apk');

const root = path.resolve(__dirname, '..');
const [owner, repository] = repo.split('/');
const api = 'https://api.github.com';
const plan = [];
plan.push(`repository: ${repo}`);
plan.push(`branch: ${exec('git', ['branch', '--show-current']).trim()}`);
plan.push(`tag: ${tag}`);
for (const asset of assets) plan.push(`asset: ${asset} (${fs.existsSync(path.resolve(root, asset)) ? fs.statSync(path.resolve(root, asset)).size : 'MISSING'} bytes)`);
if (dryRun) {
  console.log(JSON.stringify({ dryRun: true, plan }, null, 2));
  process.exit(0);
}
if (!token) {
  console.error(JSON.stringify({ error: 'GITHUB_TOKEN is required (classic PAT with repo scope).' }, null, 2));
  process.exit(2);
}

function exec(command, argv, options = {}) {
  return execFileSync(command, argv, { cwd: root, encoding: 'utf8', stdio: options.stdio || ['ignore', 'pipe', 'pipe'], env: { ...process.env, ...(options.env || {}) } });
}

async function call(method, url, body, extraHeaders = {}) {
  const response = await fetch(url, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: 'application/vnd.github+json',
      'User-Agent': 'douyin-downloader-publish',
      'X-GitHub-Api-Version': '2022-11-28',
      ...extraHeaders
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = { raw: text }; }
  return { ok: response.ok, status: response.status, data };
}

async function main() {
  const steps = [];
  const existing = await call('GET', `${api}/repos/${owner}/${repository}`);
  if (existing.status === 404) {
    const created = await call('POST', `${api}/user/repos`, {
      name: repository,
      private: false,
      description: '抖音视频下载器：Windows（Electron）与 Android（原生 Java），支持最高可用画质、批量队列与下载历史',
      has_issues: true,
      has_wiki: false
    });
    if (!created.ok) throw new Error('create repository failed: ' + created.status + ' ' + JSON.stringify(created.data));
    steps.push('repository created');
  } else if (!existing.ok) {
    throw new Error('repository lookup failed: ' + existing.status + ' ' + JSON.stringify(existing.data));
  } else {
    steps.push('repository exists');
  }

  const branch = exec('git', ['branch', '--show-current']).trim();
  const remote = `https://x-access-token:${token}@github.com/${owner}/${repository}.git`;
  try { exec('git', ['remote', 'get-url', 'origin']); exec('git', ['remote', 'set-url', 'origin', remote]); }
  catch { exec('git', ['remote', 'add', 'origin', remote]); }
  exec('git', ['push', '--quiet', 'origin', `${branch}:refs/heads/${branch}`]);
  steps.push(`pushed ${branch}`);

  try { exec('git', ['rev-parse', '--verify', 'refs/tags/' + tag]); }
  catch { exec('git', ['tag', '-a', tag, '-m', name]); }
  exec('git', ['push', '--quiet', 'origin', `refs/tags/${tag}`]);
  steps.push(`pushed tag ${tag}`);

  const body = fs.existsSync(path.join(root, bodyFile)) ? fs.readFileSync(path.join(root, bodyFile), 'utf8') : '';
  let release = await call('GET', `${api}/repos/${owner}/${repository}/releases/tags/${tag}`);
  if (release.status === 404) {
    release = await call('POST', `${api}/repos/${owner}/${repository}/releases`, {
      tag_name: tag,
      name,
      body,
      draft: false,
      prerelease: false
    });
    if (!release.ok) throw new Error('create release failed: ' + release.status + ' ' + JSON.stringify(release.data));
    steps.push('release created');
  } else if (!release.ok) {
    throw new Error('release lookup failed: ' + release.status);
  } else {
    steps.push('release exists');
  }

  const uploadUrl = String(release.data.upload_url).replace('{?name,label}', '');
  for (const asset of assets) {
    const file = path.resolve(root, asset);
    if (!fs.existsSync(file)) throw new Error('missing asset: ' + asset);
    const existingAssets = release.data.assets || [];
    const fileName = path.basename(file);
    const already = existingAssets.find(entry => entry.name === fileName);
    if (already) { steps.push(`asset exists: ${fileName}`); continue; }
    const response = await fetch(`${uploadUrl}?name=${encodeURIComponent(fileName)}`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/octet-stream',
        'Content-Length': String(fs.statSync(file).size),
        'User-Agent': 'douyin-downloader-publish'
      },
      body: fs.readFileSync(file)
    });
    if (!response.ok) throw new Error(`upload ${fileName} failed: ${response.status} ${await response.text()}`);
    steps.push(`uploaded ${fileName}`);
  }

  const page = `https://github.com/${owner}/${repository}`;
  exec('git', ['remote', 'set-url', 'origin', `${page}.git`]);
  console.log(JSON.stringify({ ok: true, repo: page, release: `${page}/releases/tag/${tag}`, steps }, null, 2));
}

main().catch(error => {
  try { execFileSync('git', ['remote', 'set-url', 'origin', `https://github.com/${owner}/${repository}.git`], { cwd: root }); } catch {}
  console.error(JSON.stringify({ ok: false, error: error.message }, null, 2));
  process.exit(1);
});
