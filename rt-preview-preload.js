'use strict';

const { contextBridge, ipcRenderer } = require('electron');

// Exposed ONLY to the trusted local ThreeRT preview window (rt-preview.html).
contextBridge.exposeInMainWorld('racsoRt', Object.freeze({
  getState: () => ipcRenderer.invoke('rt-preview:get-state'),
  save: () => ipcRenderer.invoke('rt-preview:save'),
  rerender: () => ipcRenderer.invoke('rt-preview:rerender'),
  openClient: () => ipcRenderer.invoke('rt-preview:open-client'),
  toggleFullScreen: () => ipcRenderer.send('rt-preview:toggle-fullscreen'),
  close: () => ipcRenderer.send('rt-preview:close'),
  onStateChange: (listener) => {
    if (typeof listener !== 'function') return () => {};
    const wrapped = (_event, state) => listener(state);
    ipcRenderer.on('rt-preview:state', wrapped);
    return () => ipcRenderer.removeListener('rt-preview:state', wrapped);
  },
}));
