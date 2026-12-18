'use strict';

(() => {
  const api = window.racso;
  if (!api) return;

  const dropzone = document.getElementById('dropzone');
  const urlForm = document.getElementById('url-form');
  const urlInput = document.getElementById('url-input');
  const errorBanner = document.getElementById('error-banner');
  const recentsSection = document.getElementById('recents');
  const recentsList = document.getElementById('recents-list');
  const clearRecentsBtn = document.getElementById('btn-clear-recents');
  const dragOverlay = document.getElementById('drag-overlay');

  const btnDisplay = document.getElementById('btn-display');
  const displayBadge = document.getElementById('display-badge');
  const btnTop = document.getElementById('btn-top');
  const btnFullscreen = document.getElementById('btn-fullscreen');
  const btnMinimize = document.getElementById('btn-minimize');
  const btnClose = document.getElementById('btn-close');

  let errorTimer = null;
  let dragDepth = 0;

  function showError(message) {
    if (!message) {
      hideError();
      return;
    }
    errorBanner.textContent = message;
    errorBanner.classList.add('visible');
    if (errorTimer) clearTimeout(errorTimer);
    errorTimer = setTimeout(hideError, 5200);
  }

  function hideError() {
    if (errorTimer) {
      clearTimeout(errorTimer);
      errorTimer = null;
    }
    errorBanner.classList.remove('visible');
    errorBanner.textContent = '';
  }

  function renderRecents(recents) {
    recentsList.textContent = '';
    if (!Array.isArray(recents) || recents.length === 0) {
      recentsSection.classList.remove('visible');
      return;
    }

    recentsSection.classList.add('visible');

    for (const item of recents) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'recent-item';
      btn.title = item.target;

      const badge = document.createElement('span');
      badge.className = item.type === 'url' ? 'recent-badge web' : 'recent-badge';
      badge.textContent = item.type === 'url' ? 'WEB' : 'HTML';

      const meta = document.createElement('span');
      meta.className = 'recent-meta';

      const title = document.createElement('span');
      title.className = 'recent-title';
      title.textContent = item.title || item.target;

      const sub = document.createElement('span');
      sub.className = 'recent-sub';
      sub.textContent = item.subtitle || item.target;

      meta.appendChild(title);
      meta.appendChild(sub);
      btn.appendChild(badge);
      btn.appendChild(meta);

      btn.addEventListener('click', async () => {
        hideError();
        const res =
          item.type === 'url'
            ? await api.openUrl(item.target)
            : await api.openFile(item.target);
        if (res && !res.ok && res.error) {
          showError(res.error);
        }
      });

      recentsList.appendChild(btn);
    }
  }

  function applyState(state) {
    if (!state) return;

    btnTop.classList.toggle('active', Boolean(state.alwaysOnTop));
    btnFullscreen.classList.toggle('active', Boolean(state.fullScreen));

    const displays = Array.isArray(state.displays) ? state.displays : [];
    const hasMulti = displays.length > 1;
    btnDisplay.disabled = !hasMulti;
    if (hasMulti) {
      displayBadge.textContent = `${(state.currentDisplayIndex || 0) + 1}/${displays.length}`;
      btnDisplay.title = `切换显示器（当前 ${displayBadge.textContent}）`;
    } else {
      displayBadge.textContent = '';
      btnDisplay.title = '当前仅连接 1 台显示器';
    }

    renderRecents(state.recents || []);
  }

  dropzone.addEventListener('click', async () => {
    hideError();
    const res = await api.pickFile();
    if (res && !res.ok && !res.canceled && res.error) {
      showError(res.error);
    }
  });

  urlForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    hideError();
    const res = await api.openUrl(urlInput.value);
    if (res && !res.ok && res.error) {
      showError(res.error);
    }
  });

  urlInput.addEventListener('input', () => {
    if (errorBanner.classList.contains('visible')) {
      hideError();
    }
  });

  clearRecentsBtn.addEventListener('click', () => {
    api.clearRecents();
  });

  btnDisplay.addEventListener('click', () => {
    api.switchDisplay('menu');
  });

  btnTop.addEventListener('click', () => {
    api.toggleAlwaysOnTop();
  });

  btnFullscreen.addEventListener('click', () => {
    api.toggleFullScreen();
  });

  btnMinimize.addEventListener('click', () => {
    api.minimizeWindow();
  });

  btnClose.addEventListener('click', () => {
    api.closeWindow();
  });

  // Full-window drag & drop for local .html/.htm files
  function hasFiles(event) {
    const types = event.dataTransfer && event.dataTransfer.types;
    return Boolean(types && Array.prototype.indexOf.call(types, 'Files') !== -1);
  }

  window.addEventListener('dragenter', (event) => {
    if (!hasFiles(event)) return;
    event.preventDefault();
    dragDepth += 1;
    dragOverlay.classList.add('visible');
  });

  window.addEventListener('dragover', (event) => {
    if (!hasFiles(event)) return;
    event.preventDefault();
    if (event.dataTransfer) {
      event.dataTransfer.dropEffect = 'copy';
    }
  });

  window.addEventListener('dragleave', (event) => {
    if (!hasFiles(event)) return;
    dragDepth = Math.max(0, dragDepth - 1);
    if (dragDepth === 0) {
      dragOverlay.classList.remove('visible');
    }
  });

  window.addEventListener('drop', async (event) => {
    event.preventDefault();
    dragDepth = 0;
    dragOverlay.classList.remove('visible');
    hideError();

    const files = event.dataTransfer && event.dataTransfer.files;
    if (!files || files.length === 0) return;

    let candidatePath = '';
    for (let i = 0; i < files.length; i += 1) {
      const p = api.getPathForFile(files[i]);
      if (p && /\.html?$/i.test(p)) {
        candidatePath = p;
        break;
      }
    }

    if (!candidatePath) {
      showError('仅支持拖放 .html 或 .htm 格式的本地文件。');
      return;
    }

    const res = await api.openFile(candidatePath);
    if (res && !res.ok && res.error) {
      showError(res.error);
    }
  });

  api.onStateChange(applyState);
  api.onError((msg) => showError(msg));
  api.onWelcomeFocusUrl(() => {
    urlInput.focus();
    urlInput.select();
  });

  api.getState().then(applyState);
})();
