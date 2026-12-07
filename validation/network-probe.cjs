const { app, BrowserWindow } = require('electron');
const fs = require('node:fs');
const path = require('node:path');
const report = { started: new Date().toISOString(), url: 'https://v.douyin.com/V4tUf6FJHhs/', result: 'pending' };
app.whenReady().then(async () => {
  const win = new BrowserWindow({ show: false, webPreferences: { sandbox: true, contextIsolation: true, nodeIntegration: false } });
  const finish = async () => {
    try { report.finalUrl = win.webContents.getURL(); report.title = win.getTitle(); report.page = await win.webContents.executeJavaScript('document.body.innerText.slice(0, 1500)'); report.media = await win.webContents.executeJavaScript("[...document.querySelectorAll('video')].map(v => ({src:v.currentSrc || v.src, width:v.clientWidth, height:v.clientHeight}))"); } catch (error) { report.error = error.message; }
    report.result = report.media?.some(v => /^https:/.test(v.src)) ? 'media-url-found' : 'no-downloadable-video';
    fs.writeFileSync(path.join(__dirname, 'network-result.json'), JSON.stringify(report, null, 2));
    win.destroy(); app.quit();
  };
  win.webContents.on('did-fail-load', (_, code, desc, url, main) => { if (main) report.loadError = { code, desc, url }; });
  win.loadURL(report.url).catch(error => { report.error = error.message; });
  setTimeout(finish, 30000);
});
