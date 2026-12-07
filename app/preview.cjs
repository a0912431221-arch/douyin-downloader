const path = require('node:path');

function createPreview(BrowserWindow, session) {
  let disposing = false;
  const window = new BrowserWindow({
    width: 1050, height: 800, show: false,
    title: '抖音预览：如需验证，请在此窗口完成后播放视频', autoHideMenuBar: true,
    webPreferences: { session, preload: path.join(__dirname, 'preview-preload.cjs'), contextIsolation: true, sandbox: true, nodeIntegration: false, backgroundThrottling: false, autoplayPolicy: 'no-user-gesture-required' }
  });
  window.webContents.setAudioMuted(true);
  window.on('close', event => {
    if (!disposing) { event.preventDefault(); window.hide(); }
  });
  return {
    window,
    show() { if (!window.isDestroyed()) { window.show(); window.focus(); } },
    destroy() { disposing = true; if (!window.isDestroyed()) window.close(); }
  };
}
module.exports = { createPreview };
