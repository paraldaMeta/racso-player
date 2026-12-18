'use strict';

const { execFile } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { app, BrowserWindow, dialog, ipcMain, nativeImage } = require('electron');

// Resolve only an explicit absolute executable or a known macOS app installation.
const THREERT_BIN = [
  process.env.THREERT_BIN,
  '/Applications/ThreeRT.app/Contents/MacOS/threert',
  path.join(os.homedir(), 'Applications/ThreeRT.app/Contents/MacOS/threert'),
].find(p => p && path.isAbsolute(p) && fs.existsSync(p)) || '/Applications/ThreeRT.app/Contents/MacOS/threert';
const MIN_HISTORY = 32;

const RENDERS_DIR = path.join(os.homedir(), '.racso-player', 'rt-renders');
const PREVIEW_HTML = path.join(__dirname, 'rt-preview.html');
const PREVIEW_PRELOAD = path.join(__dirname, 'rt-preview-preload.js');
const PREVIEW_URL = pathToFileURL(PREVIEW_HTML).href;

let previewWindow = null;
let activeRenderProc = null;
let generation = 0;
let ipcRegistered = false;
let rebuildMenuRef = null;

let previewState = {
  status: 'idle', // 'idle' | 'rendering' | 'ready' | 'error'
  projectDir: null,
  projectName: '',
  imagePath: null,
  imageUrl: null,
  width: 0,
  height: 0,
  samples: 0,
  elapsedMs: 0,
  message: '',
  clientBusy: false,
};

function ensureRendersDir() {
  const root = path.dirname(RENDERS_DIR);
  fs.mkdirSync(root, { recursive: true, mode: 0o700 });
  fs.chmodSync(root, 0o700);
  fs.mkdirSync(RENDERS_DIR, { recursive: true, mode: 0o700 });
  fs.chmodSync(RENDERS_DIR, 0o700);
}

function checkThreeRtBinary() {
  try {
    const stat = fs.statSync(THREERT_BIN);
    if (!stat.isFile()) {
      return { ok: false, error: `未找到 ThreeRT CLI 可执行文件：\n${THREERT_BIN}` };
    }
    fs.accessSync(THREERT_BIN, fs.constants.X_OK);
    return { ok: true };
  } catch {
    return { ok: false, error: `无法访问 ThreeRT CLI 0.5.3：\n${THREERT_BIN}` };
  }
}

function validateProjectDir(dirPath) {
  if (typeof dirPath !== 'string' || !dirPath.trim()) {
    return { ok: false, error: '无效的项目目录。' };
  }
  const absDir = path.resolve(dirPath.trim());
  const gameTs = path.join(absDir, 'game.ts');
  try {
    if (!fs.statSync(absDir).isDirectory()) {
      return { ok: false, error: '所选路径不是有效目录。' };
    }
    if (!fs.statSync(gameTs).isFile()) {
      return {
        ok: false,
        error:
          '所选目录中未找到 game.ts。\n\n普通 HTML/DOM 页面没有 3D 场景数据，无法凭空光追；请选择受信任的 ThreeRT 项目目录（含 game.ts）。',
      };
    }
    return { ok: true, projectDir: absDir, projectName: path.basename(absDir) };
  } catch {
    return {
      ok: false,
      error:
        '所选目录中未找到 game.ts。\n\n普通 HTML/DOM 页面没有 3D 场景数据，无法凭空光追；请选择受信任的 ThreeRT 项目目录（含 game.ts）。',
    };
  }
}

function runThreeRt(args, timeoutMs = 60000, trackAsRender = false) {
  return new Promise((resolve, reject) => {
    const child = execFile(
      THREERT_BIN,
      args,
      {
        shell: false,
        timeout: timeoutMs,
        maxBuffer: 4 * 1024 * 1024,
        windowsHide: true,
      },
      (err, stdout, stderr) => {
        if (trackAsRender && activeRenderProc === child) {
          activeRenderProc = null;
        }
        if (err) {
          if (err.killed && err.signal) {
            reject(new Error('光追渲染已取消或超时。'));
            return;
          }
          const detail = String(stderr || stdout || err.message || '执行失败').trim();
          reject(new Error(detail));
          return;
        }
        resolve({ stdout: String(stdout || ''), stderr: String(stderr || '') });
      }
    );

    if (trackAsRender) {
      activeRenderProc = child;
    }
  });
}

function cancelActiveRender() {
  generation++;
  if (!activeRenderProc) return;
  const proc = activeRenderProc;
  activeRenderProc = null;
  try {
    proc.kill('SIGTERM');
  } catch {
    // ignore
  }
}

function isPreviewSender(event) {
  return Boolean(
    event &&
      event.sender &&
      event.senderFrame &&
      previewWindow &&
      !previewWindow.isDestroyed() &&
      event.sender.id === previewWindow.webContents.id &&
      event.senderFrame.url === PREVIEW_URL
  );
}

function broadcastPreviewState() {
  if (!previewWindow || previewWindow.isDestroyed() || previewWindow.webContents.isDestroyed()) {
    return;
  }
  previewWindow.webContents.send('rt-preview:state', {
    ...previewState,
    fullScreen: previewWindow.isFullScreen(),
  });
}

function ensurePreviewWindow() {
  if (previewWindow && !previewWindow.isDestroyed()) {
    if (previewWindow.isMinimized()) previewWindow.restore();
    previewWindow.show();
    previewWindow.focus();
    return previewWindow;
  }

  previewWindow = new BrowserWindow({
    width: 1120,
    height: 700,
    minWidth: 520,
    minHeight: 360,
    frame: false,
    resizable: true,
    fullscreenable: true,
    backgroundColor: '#07090d',
    show: false,
    title: 'ThreeRT 光追预览 — Racso Player',
    webPreferences: {
      preload: PREVIEW_PRELOAD,
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
      webSecurity: true,
      allowRunningInsecureContent: false,
      webviewTag: false,
      navigateOnDragDrop: false,
      experimentalFeatures: false,
    },
  });

  const wc = previewWindow.webContents;
  wc.on('will-attach-webview', (event) => event.preventDefault());
  wc.on('will-navigate', (event, url) => {
    if (url !== PREVIEW_URL) event.preventDefault();
  });
  wc.setWindowOpenHandler(() => ({ action: 'deny' }));

  wc.on('before-input-event', (event, input) => {
    if (input.type !== 'keyDown') return;
    if (input.key === 'Escape' && !input.meta && !input.control && !input.alt && !input.shift) {
      event.preventDefault();
      if (previewWindow && !previewWindow.isDestroyed()) {
        if (previewWindow.isFullScreen()) previewWindow.setFullScreen(false);
        else previewWindow.close();
      }
      return;
    }
    if (input.meta && !input.control && !input.alt && !input.shift) {
      if (input.key.toLowerCase() === 's') {
        event.preventDefault();
        saveCurrentRender().catch(() => {});
      } else if (input.key.toLowerCase() === 'w') {
        event.preventDefault();
        if (previewWindow && !previewWindow.isDestroyed()) previewWindow.close();
      } else if (input.key === 'Enter' || input.code === 'NumpadEnter') {
        event.preventDefault();
        if (previewWindow && !previewWindow.isDestroyed()) {
          previewWindow.setFullScreen(!previewWindow.isFullScreen());
        }
      }
    }
  });

  previewWindow.loadFile(PREVIEW_HTML);

  previewWindow.once('ready-to-show', () => {
    if (!previewWindow || previewWindow.isDestroyed()) return;
    previewWindow.show();
    broadcastPreviewState();
  });

  previewWindow.on('enter-full-screen', broadcastPreviewState);
  previewWindow.on('leave-full-screen', broadcastPreviewState);

  previewWindow.on('closed', () => {
    cancelActiveRender();
    previewWindow = null;
    if (previewState.status === 'rendering') previewState.status = 'idle';
    if (rebuildMenuRef) rebuildMenuRef();
  });

  return previewWindow;
}

async function pickTrustedProject(parentWindow, title) {
  const binCheck = checkThreeRtBinary();
  if (!binCheck.ok) {
    dialog.showErrorBox('ThreeRT 光追', binCheck.error);
    return null;
  }

  const options = {
    title,
    buttonLabel: '选择项目目录',
    properties: ['openDirectory'],
  };

  const result =
    parentWindow && !parentWindow.isDestroyed()
      ? await dialog.showOpenDialog(parentWindow, options)
      : await dialog.showOpenDialog(options);

  if (result.canceled || !result.filePaths || !result.filePaths.length) {
    return null;
  }

  const checked = validateProjectDir(result.filePaths[0]);
  if (!checked.ok) {
    dialog.showErrorBox('ThreeRT 光追', checked.error);
    return null;
  }

  return checked;
}

async function renderProject(projectDir, history = MIN_HISTORY) {
  const binCheck = checkThreeRtBinary();
  if (!binCheck.ok) {
    dialog.showErrorBox('ThreeRT 光追', binCheck.error);
    return;
  }

  const checked = validateProjectDir(projectDir);
  if (!checked.ok) {
    dialog.showErrorBox('ThreeRT 光追', checked.error);
    return;
  }

  cancelActiveRender();
  ensureRendersDir();

  const stamp = new Date().toISOString().replace(/[:.]/g, '-');
  const suffix = crypto.randomBytes(3).toString('hex');
  const outPath = path.join(RENDERS_DIR, `rt-${stamp}-${suffix}.png`);

  previewState = {
    status: 'rendering',
    projectDir: checked.projectDir,
    projectName: checked.projectName,
    imagePath: null,
    imageUrl: null,
    width: 0,
    height: 0,
    samples: 0,
    elapsedMs: 0,
    message: `正在通过 ThreeRT 0.5.3 路径追踪渲染（至少累积 ${history} 帧）…`,
    clientBusy: false,
  };

  ensurePreviewWindow();
  broadcastPreviewState();
  if (rebuildMenuRef) rebuildMenuRef();

  const startedAt = Date.now();
  const attempt = generation;
  try {
    // The shipped 0.5.3 build has a hardware client, but no offline SPP renderer.
    const job = generation;
    const request = async args => {
      if (generation !== job) throw Error('已取消');
      const { stdout, stderr } = await runThreeRt(args, 90000, true);
      if (generation !== job) throw Error('已取消');
      return stdout + '\n' + stderr;
    };
    await request(['open', checked.projectDir]);
    const rt = await request(['rt', 'on']);
    const status = await request(['status']);
    if (!/hardware ray queries|hardware ray tracing/i.test(rt + status)) {
      throw Error('ThreeRT 未确认硬件光追已启动。');
    }
    if (!status.includes(checked.projectDir) && !status.includes(fs.realpathSync(checked.projectDir))) throw Error('ThreeRT 当前项目已切换，请重试。');
    const result = await request(['shot', '-o', outPath, '--history', String(history)]);
    const samples = Number(result.match(/(\d+) frames accumulated/)?.[1] || 0);
    const after = await request(['status']); if (!after.includes(checked.projectDir) && !after.includes(fs.realpathSync(checked.projectDir))) throw Error('渲染时项目已切换。');
    if (previewWindow && !previewWindow.isDestroyed()) { previewWindow.show(); previewWindow.focus(); }

    if (!fs.existsSync(outPath) || fs.statSync(outPath).size === 0) {
      throw new Error('ThreeRT 渲染完成但未生成有效 PNG 文件。');
    }

    const img = nativeImage.createFromPath(outPath);
    const size = img.isEmpty() ? { width: 0, height: 0 } : img.getSize();

    previewState = {
      ...previewState,
      status: 'ready',
      samples,
      imagePath: outPath,
      imageUrl: `${pathToFileURL(outPath).href}?t=${Date.now()}`,
      width: size.width,
      height: size.height,
      elapsedMs: Date.now() - startedAt,
      message: '',
    };
  } catch (err) {
    if (generation !== attempt) return;
    previewState = {
      ...previewState,
      status: 'error',
      elapsedMs: Date.now() - startedAt,
      message: String(err && err.message ? err.message : err),
    };
  }

  broadcastPreviewState();
  if (rebuildMenuRef) rebuildMenuRef();
}

async function openProjectInThreeRtClient(projectDir) {
  const binCheck = checkThreeRtBinary();
  if (!binCheck.ok) {
    dialog.showErrorBox('ThreeRT 光追', binCheck.error);
    return { ok: false, error: binCheck.error };
  }

  const checked = validateProjectDir(projectDir);
  if (!checked.ok) {
    dialog.showErrorBox('ThreeRT 光追', checked.error);
    return { ok: false, error: checked.error };
  }

  previewState = { ...previewState, clientBusy: true };
  broadcastPreviewState();

  try {
    await runThreeRt(['open', checked.projectDir], 60000, false);

    // Enable hardware ray tracing after opening the project (with one brief retry on cold start)
    try {
      await runThreeRt(['rt', 'on'], 30000, false);
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 1200));
      await runThreeRt(['rt', 'on'], 30000, false);
    }

    previewState = { ...previewState, clientBusy: false };
    broadcastPreviewState();
    return { ok: true };
  } catch (err) {
    const message = String(err && err.message ? err.message : err);
    previewState = { ...previewState, clientBusy: false };
    broadcastPreviewState();
    dialog.showErrorBox('ThreeRT 客户端启动失败', message);
    return { ok: false, error: message };
  }
}

async function saveCurrentRender() {
  if (!previewState.imagePath || !fs.existsSync(previewState.imagePath)) {
    return { ok: false, error: '当前没有可保存的光追图片。' };
  }

  const defaultName = `${previewState.projectName || 'threert'}-rt-${previewState.samples}frames.png`;
  const opts = {
    title: '保存 ThreeRT 光追渲染图',
    defaultPath: path.join(os.homedir(), 'Desktop', defaultName),
    filters: [{ name: 'PNG 图像', extensions: ['png'] }],
  };

  const res =
    previewWindow && !previewWindow.isDestroyed()
      ? await dialog.showSaveDialog(previewWindow, opts)
      : await dialog.showSaveDialog(opts);

  if (res.canceled || !res.filePath) {
    return { ok: false, canceled: true };
  }

  fs.copyFileSync(previewState.imagePath, res.filePath);
  return { ok: true, savedPath: res.filePath };
}

function showRayTracingNotice(parentWindow) {
  const opts = {
    type: 'info',
    title: 'ThreeRT 光追说明',
    message: '普通 HTML/DOM 仍按原样渲染，真实光追需要 3D 场景数据',
    detail:
      '• 普通网页与本地 HTML/CSS DOM 会继续在 Racso Player 中原样显示，不会被强行添加假光追滤镜。\n' +
      '• 真实路径追踪需要包含几何、材质与灯光的 ThreeRT 项目目录（含 game.ts）。\n' +
      '• 通过菜单「光追 (ThreeRT) → 渲染项目光追图…」可调用本机 ThreeRT 0.5.3 渲染真实路径追踪 PNG 并在无边窗口预览/保存。\n' +
      '• 通过「在 ThreeRT 客户端打开并开启光追…」将依次执行 open <dir> 与 rt on 进行实时硬件光追交互。\n' +
      '• 为保障安全，网页无法触发光追命令，且仅通过受信任菜单与无 shell 参数数组调用本机 ThreeRT CLI。',
    buttons: ['知道了'],
  };

  if (parentWindow && !parentWindow.isDestroyed()) {
    dialog.showMessageBox(parentWindow, opts);
  } else {
    dialog.showMessageBox(opts);
  }
}

function registerIpcHandlers() {
  if (ipcRegistered) return;
  ipcRegistered = true;

  const guardPreview = (handler) => (event, ...args) => {
    if (!isPreviewSender(event)) {
      return { ok: false, error: '未授权的调用来源。' };
    }
    return handler(event, ...args);
  };

  ipcMain.handle(
    'rt-preview:get-state',
    guardPreview(() => ({
      ...previewState,
      fullScreen: Boolean(previewWindow && !previewWindow.isDestroyed() && previewWindow.isFullScreen()),
    }))
  );

  ipcMain.handle('rt-preview:save', guardPreview(() => saveCurrentRender()));

  ipcMain.handle(
    'rt-preview:rerender',
    guardPreview(() => {
      if (!previewState.projectDir) return { ok: false, error: '未选择 ThreeRT 项目。' };
      renderProject(previewState.projectDir, MIN_HISTORY);
      return { ok: true };
    })
  );

  ipcMain.handle(
    'rt-preview:open-client',
    guardPreview(() => {
      if (!previewState.projectDir) return { ok: false, error: '未选择 ThreeRT 项目。' };
      return openProjectInThreeRtClient(previewState.projectDir);
    })
  );

  ipcMain.on('rt-preview:toggle-fullscreen', (event) => {
    if (!isPreviewSender(event)) return;
    if (previewWindow && !previewWindow.isDestroyed()) {
      previewWindow.setFullScreen(!previewWindow.isFullScreen());
    }
  });

  ipcMain.on('rt-preview:close', (event) => {
    if (!isPreviewSender(event)) return;
    if (previewWindow && !previewWindow.isDestroyed()) {
      previewWindow.close();
    }
  });
}

function menu(rebuildMenu, getParentWindow) {
  rebuildMenuRef = rebuildMenu;
  const isRendering = previewState.status === 'rendering';

  return {
    label: '光追 (ThreeRT)',
    submenu: [
      {
        label: isRendering ? '正在路径追踪渲染…' : '渲染项目光追图…',
        enabled: !isRendering,
        click: async () => {
          const parent = typeof getParentWindow === 'function' ? getParentWindow() : null;
          const picked = await pickTrustedProject(
            parent,
            '选择受信任的 ThreeRT 项目目录（含 game.ts）'
          );
          if (picked) {
            renderProject(picked.projectDir, MIN_HISTORY);
          }
        },
      },
      {
        label: '试映 · Pearl',
        enabled: !isRendering,
        click: async () => {
          try {
            const root = path.join(app.getPath('temp'), 'racso-rt');
            fs.mkdirSync(root, {recursive:true});
            const demo = fs.mkdtempSync(path.join(root, 'pearl-'));
            const src = app.isPackaged ? path.join(process.resourcesPath,'pearl') : path.resolve(__dirname,'examples/pearl');
            for (const file of ['game.ts','threert.config.json']) fs.copyFileSync(path.join(src,file),path.join(demo,file));
            fs.mkdirSync(path.join(demo,'assets'));
            await renderProject(demo);
          } catch(error) { dialog.showErrorBox('Pearl',error.message); }
        },
      },
      {
        label: '在 ThreeRT 客户端打开并开启光追…',
        enabled: !isRendering,
        click: async () => {
          const parent = typeof getParentWindow === 'function' ? getParentWindow() : null;
          const picked = await pickTrustedProject(
            parent,
            '选择要在 ThreeRT 客户端中打开的项目目录（含 game.ts）'
          );
          if (picked) {
            openProjectInThreeRtClient(picked.projectDir);
          }
        },
      },
      { type: 'separator' },
      {
        label: '保存当前光追预览图…',
        enabled: Boolean(previewState.status === 'ready' && previewState.imagePath),
        click: () => {
          saveCurrentRender().catch((err) => {
            dialog.showErrorBox('保存失败', String(err && err.message ? err.message : err));
          });
        },
      },
      {
        label: '聚焦光追预览窗口',
        enabled: Boolean(previewWindow && !previewWindow.isDestroyed()),
        click: () => ensurePreviewWindow(),
      },
      { type: 'separator' },
      {
        label: '说明：普通 DOM 与光追边界',
        click: () => {
          const parent = typeof getParentWindow === 'function' ? getParentWindow() : null;
          showRayTracingNotice(parent);
        },
      },
    ],
  };
}

function shutdown() {
  cancelActiveRender();
  if (previewWindow && !previewWindow.isDestroyed()) {
    previewWindow.close();
  }
  previewWindow = null;
}

module.exports = {
  THREERT_BIN,
  RENDERS_DIR,
  registerIpcHandlers,
  menu,
  shutdown,
};
