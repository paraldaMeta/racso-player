'use strict';

(() => {
  const api = window.racsoRt;
  if (!api) return;

  const viewport = document.getElementById('viewport');
  const img = document.getElementById('preview-img');
  const statusPanel = document.getElementById('status-panel');
  const spinner = document.getElementById('spinner');
  const statusTitle = document.getElementById('status-title');
  const statusDetail = document.getElementById('status-detail');

  const hoverZone = document.getElementById('hover-zone');
  const metaTitle = document.getElementById('meta-title');
  const metaSub = document.getElementById('meta-sub');
  const toast = document.getElementById('toast');

  const btnClose = document.getElementById('btn-close');
  const btnSave = document.getElementById('btn-save');
  const btnClient = document.getElementById('btn-client');
  const btnRerender = document.getElementById('btn-rerender');
  const btnFullscreen = document.getElementById('btn-fullscreen');

  let zoom = 1;
  let hideBarTimer = null;
  let toastTimer = null;
  let currentStatus = 'idle';

  function showToast(text) {
    if (!text) return;
    toast.textContent = text;
    toast.classList.add('visible');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => toast.classList.remove('visible'), 2200);
  }

  function setBarVisible(visible, autoHide = true) {
    if (hideBarTimer) {
      clearTimeout(hideBarTimer);
      hideBarTimer = null;
    }
    hoverZone.classList.toggle('visible', visible);
    if (visible && autoHide && currentStatus === 'ready') {
      hideBarTimer = setTimeout(() => {
        if (!hoverZone.matches(':hover')) {
          hoverZone.classList.remove('visible');
        }
      }, 1500);
    }
  }

  function applyZoom() {
    img.style.transform = zoom === 1 ? '' : `scale(${zoom.toFixed(2)})`;
  }

  function applyState(state) {
    if (!state) return;
    currentStatus = state.status || 'idle';

    metaTitle.textContent = state.projectName
      ? `${state.projectName} · ThreeRT 光追`
      : 'ThreeRT 光追预览';

    const sec = state.elapsedMs ? `${(state.elapsedMs / 1000).toFixed(1)}s` : '';
    const dims = state.width && state.height ? `${state.width}×${state.height}` : '';
    metaSub.textContent = [dims, state.samples ? `累积 ${state.samples} 帧` : '硬件光追', sec].filter(Boolean).join(' · ');

    const isRendering = currentStatus === 'rendering';
    const isReady = currentStatus === 'ready' && Boolean(state.imageUrl);

    btnSave.disabled = !isReady;
    btnRerender.disabled = isRendering || !state.projectDir;
    btnClient.disabled = isRendering || !state.projectDir || Boolean(state.clientBusy);
    btnClient.textContent = state.clientBusy ? '启动中…' : 'ThreeRT 交互';
    btnFullscreen.textContent = state.fullScreen ? '退出全屏' : '全屏';

    if (isReady) {
      zoom = 1;
      applyZoom();
      img.src = state.imageUrl;
      img.classList.add('visible');
      statusPanel.classList.add('hidden');
      setBarVisible(true, true);
      return;
    }

    img.classList.remove('visible');
    statusPanel.classList.remove('hidden');
    setBarVisible(true, false);

    if (isRendering) {
      spinner.classList.remove('hidden');
      statusTitle.textContent = `正在路径追踪渲染 ${state.projectName || ''}`;
      statusDetail.classList.remove('error');
      statusDetail.textContent = state.message || '请稍候，ThreeRT 正在执行硬件路径追踪…';
    } else if (currentStatus === 'error') {
      spinner.classList.add('hidden');
      statusTitle.textContent = 'ThreeRT 渲染失败';
      statusDetail.classList.add('error');
      statusDetail.textContent = state.message || '未知错误';
    } else {
      spinner.classList.add('hidden');
      statusTitle.textContent = '等待选择 ThreeRT 项目';
      statusDetail.classList.remove('error');
      statusDetail.textContent = '请通过主菜单「光追 (ThreeRT)」选择含 game.ts 的受信任项目目录。';
    }
  }

  window.addEventListener('mousemove', (event) => {
    if (event.clientY <= 18) {
      setBarVisible(true, true);
    }
  });

  viewport.addEventListener(
    'wheel',
    (event) => {
      if (currentStatus !== 'ready') return;
      event.preventDefault();
      const factor = event.deltaY < 0 ? 1.12 : 0.89;
      zoom = Math.max(0.5, Math.min(4, zoom * factor));
      applyZoom();
    },
    { passive: false }
  );

  img.addEventListener('dblclick', () => {
    zoom = zoom === 1 ? 1.8 : 1;
    applyZoom();
  });

  btnClose.addEventListener('click', () => api.close());
  btnFullscreen.addEventListener('click', () => api.toggleFullScreen());
  btnRerender.addEventListener('click', () => api.rerender());

  btnSave.addEventListener('click', async () => {
    const res = await api.save();
    if (res && res.ok) {
      showToast(`已保存：${res.savedPath}`);
    } else if (res && !res.canceled && res.error) {
      showToast(res.error);
    }
  });

  btnClient.addEventListener('click', async () => {
    const res = await api.openClient();
    if (res && res.ok) {
      showToast('已在 ThreeRT 客户端打开并开启硬件光追');
    }
  });

  api.onStateChange(applyState);
  api.getState().then(applyState);
})();
