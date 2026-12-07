const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('__douyinMetadataObserver', {
  report: text => { if (typeof text === 'string' && text.length <= 4 * 1024 * 1024) ipcRenderer.send('preview-metadata', text); }
});

try {
  const installed = contextBridge.executeInMainWorld({ func: function installMetadataObserver() {
    const MAX_BYTES = 4 * 1024 * 1024;
    try {
      const page = new URL(location.href);
      if (page.protocol !== 'https:' || !['www.douyin.com', 'douyin.com', 'www.iesdouyin.com', 'iesdouyin.com'].includes(page.hostname)) return false;
    } catch { return false; }
    let reported = 0, total = 0, reading = 0;
    function allowed(value) {
      try {
        const url = new URL(value, location.href);
        return url.protocol === 'https:' && ['www.douyin.com', 'douyin.com', 'www.iesdouyin.com', 'iesdouyin.com'].includes(url.hostname)
          && /^\/aweme\/v\d+\/web\/aweme\/detail\/?$/.test(url.pathname);
      } catch { return false; }
    }
    function report(text) {
      if (typeof text !== 'string' || text.length > MAX_BYTES || reported >= 24 || total + text.length > 8 * 1024 * 1024) return;
      try { JSON.parse(text); } catch { return; }
      reported++; total += text.length;
      try { globalThis.__douyinMetadataObserver.report(text); } catch {}
    }
    async function read(response) {
      if (reading >= 2 || reported >= 24 || !response.ok || !/json/i.test(response.headers.get('content-type') || '') || Number(response.headers.get('content-length') || 0) > MAX_BYTES) return;
      let reader, timer;
      reading++;
      try {
        reader = response.clone().body?.getReader();
        if (!reader) return;
        let expired = false, bytes = 0, text = '';
        timer = setTimeout(() => { expired = true; reader.cancel().catch(() => {}); }, 4000);
        const decoder = new TextDecoder();
        while (!expired) {
          const chunk = await reader.read();
          if (expired) return;
          if (chunk.done) { text += decoder.decode(); report(text); return; }
          bytes += chunk.value.byteLength;
          if (bytes > MAX_BYTES) { reader.cancel().catch(() => {}); return; }
          text += decoder.decode(chunk.value, { stream: true });
        }
      } catch {} finally { clearTimeout(timer); reading--; }
    }
    const originalFetch = globalThis.fetch;
    if (typeof originalFetch === 'function') globalThis.fetch = function(...args) {
      const pending = Reflect.apply(originalFetch, this, args);
      return Promise.resolve(pending).then(response => {
        const requested = typeof args[0] === 'string' || args[0] instanceof URL ? String(args[0]) : args[0]?.url;
        if (allowed(response.url || requested)) void read(response);
        return response;
      });
    };
    if (typeof XMLHttpRequest !== 'undefined') {
      const originalOpen = XMLHttpRequest.prototype.open, originalSend = XMLHttpRequest.prototype.send;
      const requests = new WeakMap();
      XMLHttpRequest.prototype.open = function(method, url, ...args) { requests.set(this, String(url)); return Reflect.apply(originalOpen, this, [method, url, ...args]); };
      XMLHttpRequest.prototype.send = function(...args) {
        this.addEventListener('load', () => {
          try {
            if (!allowed(this.responseURL || requests.get(this)) || this.status < 200 || this.status >= 300 || !/json/i.test(this.getResponseHeader('content-type') || '')) return;
            const text = this.responseType === 'json' ? JSON.stringify(this.response) : this.responseText;
            report(text);
          } catch {}
        }, { once: true });
        return Reflect.apply(originalSend, this, args);
      };
    }
    return true;
  } });
  Promise.resolve(installed).then(value => ipcRenderer.send('preview-observer-state', value === true ? 'ready' : 'unavailable')).catch(() => ipcRenderer.send('preview-observer-state', 'unavailable'));
} catch {
  ipcRenderer.send('preview-observer-state', 'unavailable');
}
