'use strict';

(() => {
  const api = window.racso;
  if (!api) return;

  const hudWrap = document.getElementById('hud-wrap');
  const dragRegion = document.getElementById('drag-region');
  const statusDot = document.getElementById('status-dot');
  const titleText = document.getElementById('title-text');
  const urlForm = document.getElementById('url-form');
  const urlInput = document.getElementById('url-input');

  const btnClose = document.getElementById('btn-close');
  const btnHome = document.getElementById('btn-home');
  const btnOpen = document.getElementById('btn-open');
  const btnUrl = document.getElementById('btn-url');
  const btnReload = document.getElementById('btn-reload');
  const btnDisplay = document.getElementById('btn-display');
  const displayBadge = document.getElementById('display-badge');
  const btnTop = document.getElementById('btn-top');
  const btnFullscreen = document.getElementById('btn-fullscreen');

  let lastState = null;
  let urlBarOpen = false;
  let dragging = false;
  let transientErrorTimer = null;

  function setUrlBarOpen(open, prefill = true) {
    urlBarOpen = Boolean(open);
    urlForm.classList.toggle('open', urlBarOpen);
    dragRegion.classList.toggle('hidden', urlBarOpen);
    btnUrl.classList.toggle('active', urlBarOpen);
    api.setHudUrlBarState(urlBarOpen);

    if (urlBarOpen) {
      if (prefill && lastState && lastState.target && lastState.target.type === 'url') {
        urlInput.value = lastState.target.target;
      } else if (prefill) {
        urlInput.value = '';
      }
      requestAnimationFrame(() => {
        urlInput.focus();
        urlInput.select();
      });
    }
  }

  function showTransientError(message) {
    if (!message) return;
    if (transientErrorTimer) clearTimeout(transientErrorTimer);

    if (urlBarOpen) {
      setUrlBarOpen(false, false);
    }

    titleText.className = 'error-inline';
    titleText.textContent = message;

    transientErrorTimer = setTimeout(() => {
      transientErrorTimer = null;
      titleText.className = 'title-text';
      updateTitleFromState();
    }, 3600);
  }

  function updateTitleFromState() {
    if (transientErrorTimer) return;
    const target = lastState && lastState.target;
    if (!target) {
      titleText.textContent = 'Racso Player';
      statusDot.classList.remove('loading');
      return;
    }
    titleText.textContent = target.title || target.subtitle || 'Racso Player';
    statusDot.classList.toggle('loading', Boolean(target.loading));
  }

  function applyState(state) {
    if (!state) return;
    lastState = state;
    document.getElementById('btn-edit').disabled = state.target?.type !== 'file';
    updateTitleFromState();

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
  }

  // Frameless window dragging via main-process cursor tracking + pointer capture
  dragRegion.addEventListener('pointerdown', (event) => {
    if (event.button !== 0 || event.detail >= 2) return;
    dragging = true;
    dragRegion.classList.add('dragging');
    try {
      dragRegion.setPointerCapture(event.pointerId);
    } catch {
      // ignore
    }
    api.startWindowDrag();
  });

  function finishDrag(event) {
    if (!dragging) return;
    dragging = false;
    dragRegion.classList.remove('dragging');
    if (event && event.pointerId !== undefined) {
      try {
        dragRegion.releasePointerCapture(event.pointerId);
      } catch {
        // ignore
      }
    }
    api.endWindowDrag();
  }

  dragRegion.addEventListener('pointerup', finishDrag);
  dragRegion.addEventListener('pointercancel', finishDrag);
  window.addEventListener('blur', () => finishDrag());

  dragRegion.addEventListener('dblclick', () => {
    api.toggleMaximize();
  });

  // Control buttons
  btnClose.addEventListener('click', () => api.closeWindow());
  btnHome.addEventListener('click', () => {
    setUrlBarOpen(false, false);
    api.goHome();
  });
  document.getElementById('btn-edit').onclick = () => api.editHtml();
  btnOpen.addEventListener('click', () => api.pickFile());
  btnUrl.addEventListener('click', () => setUrlBarOpen(!urlBarOpen));
  btnReload.addEventListener('click', () => api.reloadContent());
  btnDisplay.addEventListener('click', () => api.switchDisplay('menu'));
  btnTop.addEventListener('click', () => api.toggleAlwaysOnTop());
  btnFullscreen.addEventListener('click', () => api.toggleFullScreen());

  urlForm.addEventListener('submit', async (event) => {
    event.preventDefault();
    const res = await api.openUrl(urlInput.value);
    if (res && res.ok) {
      setUrlBarOpen(false, false);
    } else if (res && res.error) {
      showTransientError(res.error);
    }
  });

  urlInput.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      setUrlBarOpen(false, false);
    }
  });

  // Allow dropping a local .html/.htm file onto the HUD strip as well
  window.addEventListener('dragover', (event) => {
    const types = event.dataTransfer && event.dataTransfer.types;
    if (types && Array.prototype.indexOf.call(types, 'Files') !== -1) {
      event.preventDefault();
    }
  });

  window.addEventListener('drop', async (event) => {
    const files = event.dataTransfer && event.dataTransfer.files;
    if (!files || files.length === 0) return;
    event.preventDefault();
    for (let i = 0; i < files.length; i += 1) {
      const p = api.getPathForFile(files[i]);
      if (p && /\.html?$/i.test(p)) {
        const res = await api.openFile(p);
        if (res && !res.ok && res.error) {
          showTransientError(res.error);
        }
        return;
      }
    }
    showTransientError('仅支持 .html 或 .htm 本地文件。');
  });

  api.onHudVisibility((payload) => {
    const visible = Boolean(payload && payload.visible);
    if (visible) {
      requestAnimationFrame(() => {
        hudWrap.classList.add('visible');
      });
      if (payload && payload.openUrlBar) {
        setUrlBarOpen(true);
      }
    } else {
      hudWrap.classList.remove('visible');
      if (urlBarOpen) {
        setUrlBarOpen(false, false);
      }
    }
  });

  api.onHudUrlBar((open) => {
    setUrlBarOpen(Boolean(open));
  });

  api.onStateChange(applyState);
  api.onError(showTransientError);

  api.getState().then(applyState);
})();
