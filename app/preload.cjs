const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('downloader', {
  paste: () => ipcRenderer.invoke('paste'),
  choose: () => ipcRenderer.invoke('choose'),
  start: (text, quality) => ipcRenderer.invoke('start', text, quality),
  cancel: () => ipcRenderer.invoke('cancel'),
  open: () => ipcRenderer.invoke('open'),
  openSaved: file => ipcRenderer.invoke('open-saved', file),
  preview: () => ipcRenderer.invoke('preview'),
  retry: id => ipcRenderer.invoke('retry', id),
  remove: id => ipcRenderer.invoke('remove', id),
  history: () => ipcRenderer.invoke('history'),
  onStatus: callback => ipcRenderer.on('status', (_, data) => callback(data))
});
