'use strict';

const { ipcRenderer, webUtils } = require('electron');

// Isolated zero-privilege preload for played content:
// - Exposes NOTHING onto window (no contextBridge globals).
// - Preserves page's own drag-and-drop when the page calls preventDefault().
// - Only forwards trusted OS-level .html/.htm file drops to main process.

function getDroppedPath(file) {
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

function hasFileTransfer(event) {
  if (!event || !event.isTrusted || !event.dataTransfer) return false;
  const types = event.dataTransfer.types;
  return Boolean(types && Array.prototype.indexOf.call(types, 'Files') !== -1);
}

window.addEventListener(
  'dragover',
  (event) => {
    if (event.defaultPrevented) return;
    if (!hasFileTransfer(event)) return;
    event.preventDefault();
  },
  false
);

window.addEventListener(
  'drop',
  (event) => {
    if (event.defaultPrevented) return;
    if (!hasFileTransfer(event)) return;

    const files = event.dataTransfer.files;
    if (!files || files.length === 0) return;

    for (let i = 0; i < files.length; i += 1) {
      const filePath = getDroppedPath(files[i]);
      if (filePath && /\.html?$/i.test(filePath)) {
        event.preventDefault();
        ipcRenderer.send('content:file-drop', filePath);
        return;
      }
    }
  },
  false
);
