'use strict';

const { contextBridge, ipcRenderer, webUtils } = require('electron');

function resolveFilePath(file) {
  if (!file) return '';
  if (webUtils && typeof webUtils.getPathForFile === 'function') {
    try {
      return webUtils.getPathForFile(file) || '';
    } catch {
      return '';
    }
  }
  return typeof file.path === 'string' ? file.path : '';
}

function subscribe(channel, listener) {
  if (typeof listener !== 'function') return () => {};
  const wrapped = (_event, payload) => listener(payload);
  ipcRenderer.on(channel, wrapped);
  return () => {
    ipcRenderer.removeListener(channel, wrapped);
  };
}

// Exposed ONLY to trusted local UI documents (welcome.html & hud.html).
// Never attached to external web pages or played HTML content.
contextBridge.exposeInMainWorld('racso', Object.freeze({
  getState: () => ipcRenderer.invoke('app:get-state'),
  editHtml: () => ipcRenderer.invoke('editor:current'),
  pickFile: () => ipcRenderer.invoke('file:pick'),
  openFile: (filePath) => ipcRenderer.invoke('file:open', filePath),
  openUrl: (rawUrl) => ipcRenderer.invoke('url:open', rawUrl),
  clearRecents: () => ipcRenderer.invoke('recents:clear'),

  getPathForFile: (file) => resolveFilePath(file),

  toggleAlwaysOnTop: () => ipcRenderer.invoke('window:toggle-top'),
  toggleFullScreen: () => ipcRenderer.invoke('window:toggle-fullscreen'),
  switchDisplay: (displayId) => ipcRenderer.invoke('window:switch-display', displayId),

  closeWindow: () => ipcRenderer.send('window:close'),
  minimizeWindow: () => ipcRenderer.send('window:minimize'),
  toggleMaximize: () => ipcRenderer.send('window:maximize-toggle'),
  goHome: () => ipcRenderer.send('window:home'),
  reloadContent: () => ipcRenderer.send('window:reload'),

  startWindowDrag: () => ipcRenderer.send('window:drag-start'),
  endWindowDrag: () => ipcRenderer.send('window:drag-end'),
  setHudUrlBarState: (open) => ipcRenderer.send('hud:url-bar-state', Boolean(open)),

  onStateChange: (cb) => subscribe('app:state', cb),
  onError: (cb) => subscribe('app:error', cb),
  onHudVisibility: (cb) => subscribe('hud:visibility', cb),
  onHudUrlBar: (cb) => subscribe('hud:url-bar', cb),
  onWelcomeFocusUrl: (cb) => subscribe('welcome:focus-url', cb),
}));
