'use strict';

const studio = require('./studio');
const aiControl = require('./ai-control');
const threert = require('./threert');
const path = require('node:path');
const fs = require('node:fs');
const { pathToFileURL, fileURLToPath } = require('node:url');
const {
  app,
  BrowserWindow,
  WebContentsView,
  BrowserView,
  Menu,
  dialog,
  ipcMain,
  screen,
  session,
  shell,
} = require('electron');

// App identity and media playback configuration (must run before app.whenReady)
app.setName('Racso Player');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

const APP_DIR = __dirname;
const WELCOME_FILE = path.join(APP_DIR, 'welcome.html');
const HUD_FILE = path.join(APP_DIR, 'hud.html');
const UI_PRELOAD_FILE = path.join(APP_DIR, 'preload.js');
const CONTENT_PRELOAD_FILE = path.join(APP_DIR, 'content-preload.js');
const WELCOME_URL = pathToFileURL(WELCOME_FILE).href;
const HUD_URL = pathToFileURL(HUD_FILE).href;

const CONTENT_PARTITION = 'racso-content';
const USE_WEB_CONTENTS_VIEW = typeof WebContentsView === 'function';

const DEFAULT_WIDTH = 1200;
const DEFAULT_HEIGHT = 760;
const MIN_WIDTH = 480;
const MIN_HEIGHT = 320;

const HUD_HEIGHT = 54;
const HUD_TRIGGER_ZONE_PX = 14;
const HUD_KEEP_ZONE_PX = HUD_HEIGHT + 10;
const HUD_HIDE_DELAY_MS = 950;
const HUD_FADE_OUT_MS = 200;
const MAX_RECENTS = 6;

const ALLOWED_HTML_EXTS = new Set(['.html', '.htm']);
const ALLOWED_WEB_PROTOCOLS = new Set(['https:', 'http:']);
const ALLOWED_CONTENT_PERMISSIONS = new Set(['fullscreen', 'pointerLock']);

let mainWindow = null;
let contentView = null;
let hudView = null;

let appMode = 'welcome'; // 'welcome' | 'playing'
let currentTarget = null; // { type: 'file'|'url', target, title, subtitle, loading }
let pendingLaunchTarget = null; // queued open-file or CLI target before window is ready
let isHtmlFullScreen = false;

let hudVisible = false;
let hudUrlBarOpen = false;
let hudMenuOpen = false;
let hudHideTimer = null;
let hudCollapseTimer = null;
let hoverPollTimer = null;

let isDraggingWindow = false;
let dragPollTimer = null;
let dragStartCursor = null;
let dragStartBounds = null;

let saveBoundsTimer = null;
let persistedState = {
  bounds: null,
  alwaysOnTop: false,
  recents: [],
};

// ---------------------------------------------------------------------------
// Single instance lock & early macOS open-file handling
// ---------------------------------------------------------------------------

const gotSingleInstanceLock = app.requestSingleInstanceLock();
if (!gotSingleInstanceLock) {
  app.quit();
}

// Register macOS open-file synchronously before app.whenReady()
app.on('open-file', (event, filePath) => {
  event.preventDefault();
  const validated = validateLocalHtmlPath(filePath);
  if (!validated.ok) {
    if (mainWindow && !mainWindow.isDestroyed()) {
      notifyUiError(validated.error);
    }
    return;
  }

  const target = { type: 'file', value: validated.filePath };
  if (app.isReady() && mainWindow && !mainWindow.isDestroyed()) {
    openTarget(target);
    focusMainWindow();
  } else {
    pendingLaunchTarget = target;
    if (app.isReady() && (!mainWindow || mainWindow.isDestroyed())) createMainWindow();
  }
});

app.on('second-instance', (_event, argv, workingDirectory) => {
  const cliTarget = parseTargetFromArgv(argv, workingDirectory);
  if (!mainWindow || mainWindow.isDestroyed()) {
    if (cliTarget) pendingLaunchTarget = cliTarget;
    if (app.isReady()) createMainWindow();
    return;
  }

  focusMainWindow();
  if (cliTarget) {
    openTarget(cliTarget);
  }
});

// ---------------------------------------------------------------------------
// Validation & security helpers
// ---------------------------------------------------------------------------

function normalizeFileUrl(urlString) {
  try {
    const parsed = new URL(urlString);
    if (parsed.protocol !== 'file:') return null;
    return fileURLToPath(parsed);
  } catch {
    return null;
  }
}

function validateLocalHtmlPath(rawPath) {
  if (typeof rawPath !== 'string' || !rawPath.trim()) {
    return { ok: false, error: '无效的文件路径。' };
  }

  let candidate = rawPath.trim();
  if (candidate.startsWith('file://')) {
    const fromUrl = normalizeFileUrl(candidate);
    if (!fromUrl) {
      return { ok: false, error: '无法解析本地文件地址。' };
    }
    candidate = fromUrl;
  }

  const absPath = path.resolve(candidate);
  const ext = path.extname(absPath).toLowerCase();
  if (!ALLOWED_HTML_EXTS.has(ext)) {
    return { ok: false, error: '仅支持打开 .html 或 .htm 格式的本地文件。' };
  }

  try {
    const stat = fs.statSync(absPath);
    if (!stat.isFile()) {
      return { ok: false, error: '所选路径不是有效文件。' };
    }
  } catch {
    return { ok: false, error: '文件不存在或无法读取。' };
  }

  return {
    ok: true,
    filePath: absPath,
    title: path.basename(absPath),
    subtitle: shortenHomePath(absPath),
  };
}

function validateWebUrl(rawInput) {
  if (typeof rawInput !== 'string') {
    return { ok: false, error: '请输入有效的网址。' };
  }

  const trimmed = rawInput.trim();
  if (!trimmed) {
    return { ok: false, error: '请输入 https:// 或 http:// 网址。' };
  }

  if (/[\u0000-\u001F\u007F\s]/.test(trimmed)) {
    return { ok: false, error: '网址格式包含无效字符或空格。' };
  }

  let candidate = trimmed;
  const hasScheme = /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(candidate);
  if (!hasScheme) {
    // Allow shorthand domains like "example.com/path" by upgrading to https://
    if (/^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(:\d+)?(\/|$|\?|#)/.test(candidate)) {
      candidate = `https://${candidate}`;
    } else {
      return { ok: false, error: '仅支持 https:// 或 http:// 开头的网址。' };
    }
  }

  let parsed;
  try {
    parsed = new URL(candidate);
  } catch {
    return { ok: false, error: '网址格式无效，请检查后重试。' };
  }

  if (!ALLOWED_WEB_PROTOCOLS.has(parsed.protocol)) {
    return {
      ok: false,
      error: `出于安全限制，已拒绝不安全的协议 (${parsed.protocol})，仅支持 https:// 或 http://。`,
    };
  }

  if (!parsed.hostname) {
    return { ok: false, error: '网址缺少有效的主机名。' };
  }

  return {
    ok: true,
    url: parsed.href,
    title: parsed.host,
    subtitle: parsed.href,
  };
}

function parseTargetFromArgv(argv, cwd = process.cwd()) {
  if (!Array.isArray(argv)) return null;
  const startIndex = app.isPackaged ? 1 : 2;
  const candidates = argv.slice(startIndex);

  for (const raw of candidates) {
    if (!raw || raw.startsWith('-')) continue;
    const trimmed = raw.trim();
    if (!trimmed || trimmed === '.' || path.resolve(cwd, trimmed) === APP_DIR) continue;

    if (/^https?:\/\//i.test(trimmed)) {
      const checkedUrl = validateWebUrl(trimmed);
      if (checkedUrl.ok) {
        return { type: 'url', value: checkedUrl.url };
      }
      continue;
    }

    const resolved = trimmed.startsWith('file://') ? trimmed : path.resolve(cwd, trimmed);
    const checkedFile = validateLocalHtmlPath(resolved);
    if (checkedFile.ok) {
      return { type: 'file', value: checkedFile.filePath };
    }
  }

  return null;
}

function shortenHomePath(filePath) {
  try {
    const home = app.getPath('home');
    if (home && filePath.startsWith(home)) {
      return `~${filePath.slice(home.length)}`;
    }
  } catch {
    // ignore
  }
  return filePath;
}

function isTrustedUiEvent(event) {
  if (!event || !event.sender || !event.senderFrame) return false;
  const senderId = event.sender.id;
  const frameUrl = event.senderFrame.url;

  const isWelcomeSender =
    mainWindow &&
    !mainWindow.isDestroyed() &&
    senderId === mainWindow.webContents.id &&
    frameUrl === WELCOME_URL;

  const isHudSender =
    hudView &&
    hudView.webContents &&
    !hudView.webContents.isDestroyed() &&
    senderId === hudView.webContents.id &&
    frameUrl === HUD_URL;

  return Boolean(isWelcomeSender || isHudSender);
}

function isContentMainFrameEvent(event) {
  if (!event || !event.sender || !contentView || !contentView.webContents) return false;
  if (contentView.webContents.isDestroyed()) return false;
  return (
    event.sender.id === contentView.webContents.id &&
    event.senderFrame === contentView.webContents.mainFrame
  );
}

// ---------------------------------------------------------------------------
// State persistence (window bounds, alwaysOnTop, recents)
// ---------------------------------------------------------------------------

function getStateFilePath() {
  return path.join(app.getPath('userData'), 'state.json');
}

function loadPersistedState() {
  try {
    const raw = fs.readFileSync(getStateFilePath(), 'utf8');
    const data = JSON.parse(raw);
    if (data && typeof data === 'object') {
      persistedState = {
        bounds: isValidBoundsShape(data.bounds) ? data.bounds : null,
        alwaysOnTop: Boolean(data.alwaysOnTop),
        recents: Array.isArray(data.recents) ? sanitizeRecents(data.recents) : [],
      };
    }
  } catch {
    // First launch or unreadable state; use defaults
  }
}

function savePersistedStateNow() {
  try {
    const statePath = getStateFilePath();
    fs.mkdirSync(path.dirname(statePath), { recursive: true });
    const tempPath = `${statePath}.tmp`;
    fs.writeFileSync(tempPath, JSON.stringify(persistedState, null, 2), 'utf8');
    fs.renameSync(tempPath, statePath);
  } catch {
    // Non-fatal persistence failure
  }
}

function scheduleBoundsSave() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isFullScreen() || mainWindow.isMinimized()) return;

  if (saveBoundsTimer) clearTimeout(saveBoundsTimer);
  saveBoundsTimer = setTimeout(() => {
    saveBoundsTimer = null;
    if (!mainWindow || mainWindow.isDestroyed()) return;
    if (mainWindow.isFullScreen() || mainWindow.isMinimized()) return;
    persistedState.bounds = mainWindow.getBounds();
    savePersistedStateNow();
  }, 240);
}

function isValidBoundsShape(bounds) {
  return (
    bounds &&
    typeof bounds === 'object' &&
    Number.isFinite(bounds.x) &&
    Number.isFinite(bounds.y) &&
    Number.isFinite(bounds.width) &&
    Number.isFinite(bounds.height) &&
    bounds.width >= MIN_WIDTH &&
    bounds.height >= MIN_HEIGHT
  );
}

function resolveInitialBounds() {
  const displays = screen.getAllDisplays();
  const primaryWorkArea = screen.getPrimaryDisplay().workArea;

  if (isValidBoundsShape(persistedState.bounds)) {
    const saved = persistedState.bounds;
    const visibleOnAnyDisplay = displays.some((display) => {
      const wa = display.workArea;
      const overlapX = Math.max(0, Math.min(saved.x + saved.width, wa.x + wa.width) - Math.max(saved.x, wa.x));
      const overlapY = Math.max(0, Math.min(saved.y + saved.height, wa.y + wa.height) - Math.max(saved.y, wa.y));
      return overlapX >= 120 && overlapY >= 80;
    });

    if (visibleOnAnyDisplay) {
      return {
        x: Math.round(saved.x),
        y: Math.round(saved.y),
        width: Math.max(MIN_WIDTH, Math.round(saved.width)),
        height: Math.max(MIN_HEIGHT, Math.round(saved.height)),
      };
    }
  }

  const width = Math.max(MIN_WIDTH, Math.min(DEFAULT_WIDTH, primaryWorkArea.width - 80));
  const height = Math.max(MIN_HEIGHT, Math.min(DEFAULT_HEIGHT, primaryWorkArea.height - 80));
  return {
    x: Math.round(primaryWorkArea.x + (primaryWorkArea.width - width) / 2),
    y: Math.round(primaryWorkArea.y + (primaryWorkArea.height - height) / 2),
    width,
    height,
  };
}

function sanitizeRecents(list) {
  const cleaned = [];
  for (const item of list) {
    if (!item || typeof item !== 'object') continue;
    if (item.type !== 'file' && item.type !== 'url') continue;
    if (typeof item.target !== 'string' || !item.target) continue;
    if (item.type === 'file') {
      const ext = path.extname(item.target).toLowerCase();
      if (!ALLOWED_HTML_EXTS.has(ext)) continue;
    } else if (!validateWebUrl(item.target).ok) {
      continue;
    }
    cleaned.push({
      type: item.type,
      target: item.target,
      title: typeof item.title === 'string' && item.title ? item.title : item.target,
      subtitle: typeof item.subtitle === 'string' ? item.subtitle : item.target,
      openedAt: Number.isFinite(item.openedAt) ? item.openedAt : Date.now(),
    });
    if (cleaned.length >= MAX_RECENTS) break;
  }
  return cleaned;
}

function recordRecentItem(entry) {
  const filtered = persistedState.recents.filter(
    (item) => !(item.type === entry.type && item.target === entry.target)
  );
  filtered.unshift({
    type: entry.type,
    target: entry.target,
    title: entry.title,
    subtitle: entry.subtitle,
    openedAt: Date.now(),
  });
  persistedState.recents = filtered.slice(0, MAX_RECENTS);
  savePersistedStateNow();
}

// ---------------------------------------------------------------------------
// Child view compatibility layer (WebContentsView >=30, BrowserView fallback)
// ---------------------------------------------------------------------------

function createChildView(webPreferences) {
  if (USE_WEB_CONTENTS_VIEW) {
    return new WebContentsView({ webPreferences });
  }
  return new BrowserView({ webPreferences });
}

function attachChildView(win, view) {
  if (!win || win.isDestroyed() || !view) return;
  if (USE_WEB_CONTENTS_VIEW) {
    if (!win.contentView.children.includes(view)) {
      win.contentView.addChildView(view);
    }
  } else if (!win.getBrowserViews().includes(view)) {
    win.addBrowserView(view);
  }
}

function detachChildView(win, view) {
  if (!win || win.isDestroyed() || !view) return;
  if (USE_WEB_CONTENTS_VIEW) {
    if (win.contentView.children.includes(view)) {
      win.contentView.removeChildView(view);
    }
  } else if (win.getBrowserViews().includes(view)) {
    win.removeBrowserView(view);
  }
}

function setViewTransparent(view) {
  if (view && typeof view.setBackgroundColor === 'function') {
    view.setBackgroundColor('#00000000');
  }
}

function setHudViewDisplayed(visible) {
  if (!mainWindow || mainWindow.isDestroyed() || !hudView) return;
  const [contentWidth] = mainWindow.getContentSize();

  if (USE_WEB_CONTENTS_VIEW) {
    if (visible) {
      const children = mainWindow.contentView.children;
      if (children[children.length - 1] !== hudView) {
        detachChildView(mainWindow, hudView);
        attachChildView(mainWindow, hudView);
      }
      hudView.setBounds({ x: 0, y: 0, width: Math.max(1, contentWidth), height: HUD_HEIGHT });
      hudView.setVisible(true);
    } else {
      hudView.setVisible(false);
      hudView.setBounds({ x: 0, y: 0, width: 0, height: 0 });
    }
  } else if (visible) {
    detachChildView(mainWindow, hudView);
    attachChildView(mainWindow, hudView);
    hudView.setBounds({ x: 0, y: 0, width: Math.max(1, contentWidth), height: HUD_HEIGHT });
  } else {
    hudView.setBounds({ x: 0, y: 0, width: 0, height: 0 });
    detachChildView(mainWindow, hudView);
  }
}

function destroyView(view) {
  if (!view) return;
  try {
    if (mainWindow && !mainWindow.isDestroyed()) {
      detachChildView(mainWindow, view);
    }
  } catch {
    // ignore
  }
  try {
    if (view.webContents && !view.webContents.isDestroyed()) {
      view.webContents.close({ waitForBeforeUnload: false });
    }
  } catch {
    // ignore
  }
}

// ---------------------------------------------------------------------------
// Session hardening
// ---------------------------------------------------------------------------

function configureSessions() {
  // Default session is used strictly by trusted local UI (welcome.html & hud.html)
  session.defaultSession.setPermissionRequestHandler((_wc, _permission, callback) => {
    callback(false);
  });
  session.defaultSession.setPermissionCheckHandler(() => false);

  // Isolated ephemeral session for played local HTML and external URLs
  const contentSession = session.fromPartition(CONTENT_PARTITION);
  contentSession.setPermissionRequestHandler((_wc, permission, callback) => {
    callback(ALLOWED_CONTENT_PERMISSIONS.has(permission));
  });
  contentSession.setPermissionCheckHandler((_wc, permission) => {
    return ALLOWED_CONTENT_PERMISSIONS.has(permission);
  });
}

// ---------------------------------------------------------------------------
// Main window & HUD creation
// ---------------------------------------------------------------------------

function createMainWindow() {
  const bounds = resolveInitialBounds();

  mainWindow = new BrowserWindow({
    x: bounds.x,
    y: bounds.y,
    width: bounds.width,
    height: bounds.height,
    minWidth: MIN_WIDTH,
    minHeight: MIN_HEIGHT,
    frame: false,
    resizable: true,
    fullscreenable: true,
    backgroundColor: '#0A0C10',
    show: false,
    webPreferences: {
      preload: UI_PRELOAD_FILE,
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

  if (persistedState.alwaysOnTop) {
    mainWindow.setAlwaysOnTop(true, 'floating');
  }

  lockUiWebContents(mainWindow.webContents, WELCOME_URL);
  attachKeyboardGuards(mainWindow.webContents);

  mainWindow.loadFile(WELCOME_FILE);

  mainWindow.once('ready-to-show', () => {
    if (!mainWindow || mainWindow.isDestroyed()) return;
    broadcastAppState();

    if (pendingLaunchTarget) {
      const target = pendingLaunchTarget;
      pendingLaunchTarget = null;
      openTarget(target);
    }
    mainWindow.show();
  });

  mainWindow.on('resize', () => {
    syncChildViewBounds();
    scheduleBoundsSave();
  });

  mainWindow.on('move', () => {
    scheduleBoundsSave();
    broadcastAppState();
    rebuildApplicationMenu();
  });

  mainWindow.on('enter-full-screen', () => {
    stopWindowDrag();
    syncChildViewBounds();
    broadcastAppState();
    rebuildApplicationMenu();
  });

  mainWindow.on('leave-full-screen', () => {
    isHtmlFullScreen = false;
    syncChildViewBounds();
    broadcastAppState();
    rebuildApplicationMenu();
  });

  mainWindow.on('blur', () => {
    stopWindowDrag();
  });

  mainWindow.on('minimize', () => {
    stopWindowDrag();
    hideHudImmediately();
  });

  mainWindow.on('close', () => {
    if (saveBoundsTimer) {
      clearTimeout(saveBoundsTimer);
      saveBoundsTimer = null;
    }
    if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.isFullScreen() && !mainWindow.isMinimized()) {
      persistedState.bounds = mainWindow.getBounds();
      savePersistedStateNow();
    }
  });

  mainWindow.on('closed', () => {
    studio.reset();
    aiControl.reset();
    stopHoverPolling();
    stopWindowDrag();
    clearHudTimers();
    destroyView(contentView);
    destroyView(hudView);
    contentView = null;
    hudView = null;
    mainWindow = null;
    appMode = 'welcome';
    currentTarget = null;
    isHtmlFullScreen = false;
    rebuildApplicationMenu();
  });

  createHudView();
  rebuildApplicationMenu();
}

function createHudView() {
  if (!mainWindow || mainWindow.isDestroyed()) return;

  hudView = createChildView({
    preload: UI_PRELOAD_FILE,
    nodeIntegration: false,
    contextIsolation: true,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    navigateOnDragDrop: false,
    experimentalFeatures: false,
  });

  setViewTransparent(hudView);
  lockUiWebContents(hudView.webContents, HUD_URL);
  attachKeyboardGuards(hudView.webContents);

  hudView.webContents.loadFile(HUD_FILE);
  hudView.webContents.once('did-finish-load', () => {
    broadcastAppState();
  });

  if (USE_WEB_CONTENTS_VIEW) {
    attachChildView(mainWindow, hudView);
    hudView.setBounds({ x: 0, y: 0, width: 0, height: 0 });
    hudView.setVisible(false);
  }
}

function lockUiWebContents(wc, allowedUrl) {
  wc.on('will-attach-webview', (event) => {
    event.preventDefault();
  });
  wc.on('will-navigate', (event, targetUrl) => {
    if (targetUrl !== allowedUrl) {
      event.preventDefault();
    }
  });
  wc.setWindowOpenHandler(() => ({ action: 'deny' }));
}

function attachKeyboardGuards(wc) {
  wc.on('before-input-event', (event, input) => {
    if (input.type !== 'keyDown') return;

    // Escape: close HUD URL bar first; otherwise exit fullscreen if active;
    // when not in fullscreen, pass Escape through to webpage untouched.
    if (
      input.key === 'Escape' &&
      !input.meta &&
      !input.control &&
      !input.alt &&
      !input.shift
    ) {
      if (hudUrlBarOpen) {
        event.preventDefault();
        setHudUrlBarOpen(false);
        return;
      }
      if (mainWindow && !mainWindow.isDestroyed() && mainWindow.isFullScreen() && !isHtmlFullScreen) {
        event.preventDefault();
        mainWindow.setFullScreen(false);
      }
      return;
    }

    // Handle accelerators in all views, including documents with keyboard listeners.
    if (!input.meta || input.control || input.alt || input.shift) return;
    const action = {
      KeyT: toggleAlwaysOnTop,
      Enter: toggleFullScreen,
      NumpadEnter: toggleFullScreen,
      KeyO: showOpenFileDialog,
      KeyW: () => mainWindow.close(),
      KeyR: reloadCurrentContent,
    }[input.code];
    if (action) {
      event.preventDefault();
      if (!input.isAutoRepeat) action();
    }
  });
}

function syncChildViewBounds() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  const [contentWidth, contentHeight] = mainWindow.getContentSize();
  const width = Math.max(1, contentWidth);
  const height = Math.max(1, contentHeight);

  if (appMode === 'playing' && contentView) {
    contentView.setBounds({ x: 0, y: 0, width, height });
  }

  if (appMode === 'playing' && hudVisible && hudView) {
    hudView.setBounds({ x: 0, y: 0, width, height: HUD_HEIGHT });
  }
}

// ---------------------------------------------------------------------------
// Content playback lifecycle (isolated sandboxed WebContentsView)
// ---------------------------------------------------------------------------

function createFreshContentView() {
  if (contentView) {
    destroyView(contentView);
    contentView = null;
  }

  isHtmlFullScreen = false;

  contentView = createChildView({
    partition: CONTENT_PARTITION,
    preload: CONTENT_PRELOAD_FILE,
    nodeIntegration: false,
    contextIsolation: true,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    navigateOnDragDrop: false,
    experimentalFeatures: false,
    backgroundThrottling: false,
  });

  contentView.setBackgroundColor('#0A0C10');
  const wc = contentView.webContents;
  studio.bind(wc,currentTarget,rebuildApplicationMenu);
  aiControl.bind(wc, currentTarget, rebuildApplicationMenu);
  attachKeyboardGuards(wc);

  wc.on('will-attach-webview', (event) => {
    event.preventDefault();
  });

  const guardNavigation = (event, targetUrl) => {
    if (isAllowedContentNavigation(targetUrl)) return;
    event.preventDefault();
  };

  wc.on('will-navigate', guardNavigation);
  wc.on('will-redirect', guardNavigation);

  wc.setWindowOpenHandler(({ url }) => {
    // Never create unguarded child Electron windows for external content
    if (/^https?:\/\//i.test(url)) {
      const checked = validateWebUrl(url);
      if (checked.ok) {
        shell.openExternal(checked.url).catch(() => {});
      }
      return { action: 'deny' };
    }

    if (currentTarget && currentTarget.type === 'file' && url.startsWith('file://')) {
      const checkedFile = validateLocalHtmlPath(url);
      if (checkedFile.ok) {
        openLocalFile(checkedFile.filePath);
      }
    }

    return { action: 'deny' };
  });

  wc.on('did-start-loading', () => {
    if (currentTarget) {
      currentTarget.loading = true;
      broadcastAppState();
    }
  });

  wc.on('did-finish-load', () => {
    if (!currentTarget || !contentView || contentView.webContents !== wc) return;
    currentTarget.loading = false;
    const pageTitle = wc.getTitle();
    if (pageTitle && pageTitle.trim()) {
      currentTarget.title = pageTitle.trim();
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.setTitle(`${currentTarget.title} — Racso Player`);
      }
    }
    broadcastAppState();
    if (!hudUrlBarOpen) {
      wc.focus();
    }
  });

  wc.on('page-title-updated', (_event, title) => {
    if (!currentTarget || !title || !title.trim()) return;
    currentTarget.title = title.trim();
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.setTitle(`${currentTarget.title} — Racso Player`);
    }
    broadcastAppState();
  });

  wc.on('enter-html-full-screen', () => {
    isHtmlFullScreen = true;
    broadcastAppState();
  });

  wc.on('leave-html-full-screen', () => {
    isHtmlFullScreen = false;
    broadcastAppState();
  });

  wc.on('did-fail-load', (_event, errorCode, errorDescription, _validatedURL, isMainFrame) => {
    if (!isMainFrame || errorCode === -3) return; // Ignore aborted loads
    const reason = errorDescription || `错误代码 ${errorCode}`;
    returnToWelcome(`无法加载内容：${reason}`);
  });

  wc.on('render-process-gone', (_event, details) => {
    const reason = details && details.reason ? details.reason : 'renderer-crash';
    returnToWelcome(`页面渲染进程异常终止（${reason}），已返回欢迎页。`);
  });

  attachChildView(mainWindow, contentView);
  const [contentWidth, contentHeight] = mainWindow.getContentSize();
  contentView.setBounds({
    x: 0,
    y: 0,
    width: Math.max(1, contentWidth),
    height: Math.max(1, contentHeight),
  });

  // Ensure HUD remains above contentView when later shown
  if (hudView && USE_WEB_CONTENTS_VIEW) {
    detachChildView(mainWindow, hudView);
    attachChildView(mainWindow, hudView);
    if (!hudVisible) {
      hudView.setVisible(false);
      hudView.setBounds({ x: 0, y: 0, width: 0, height: 0 });
    }
  }
}

function isAllowedContentNavigation(targetUrl) {
  if (typeof targetUrl !== 'string' || !targetUrl) return false;

  try {
    const parsed = new URL(targetUrl);
    if (ALLOWED_WEB_PROTOCOLS.has(parsed.protocol)) {
      return true;
    }
    // Only allow local file navigation when already playing a local file,
    // and only to another valid .html/.htm file.
    if (parsed.protocol === 'file:' && currentTarget && currentTarget.type === 'file') {
      const checked = validateLocalHtmlPath(targetUrl);
      return checked.ok;
    }
    return false;
  } catch {
    return false;
  }
}

function openTarget(target) {
  if (!target) return { ok: false, error: '无效的打开目标。' };
  if (target.type === 'file') {
    return openLocalFile(target.value);
  }
  if (target.type === 'url') {
    return openWebUrl(target.value);
  }
  return { ok: false, error: '不支持的打开类型。' };
}

function openLocalFile(rawPath) {
  const checked = validateLocalHtmlPath(rawPath);
  if (!checked.ok) {
    notifyUiError(checked.error);
    return checked;
  }

  if (!mainWindow || mainWindow.isDestroyed()) {
    pendingLaunchTarget = { type: 'file', value: checked.filePath };
    createMainWindow();
    return { ok: true };
  }

  appMode = 'playing';
  currentTarget = {
    type: 'file',
    target: checked.filePath,
    title: checked.title,
    subtitle: checked.subtitle,
    loading: true,
  };

  recordRecentItem(currentTarget);
  mainWindow.setTitle(`${checked.title} — Racso Player`);
  hideHudImmediately();
  createFreshContentView();
  startHoverPolling();
  broadcastAppState();
  rebuildApplicationMenu();

  // Stream directly from disk via Chromium's native file loader (safe for 100MB+ HTML)
  contentView.webContents.loadFile(checked.filePath).catch((err) => {
    if (err && err.code === 'ERR_ABORTED') return;
    returnToWelcome(`无法打开本地文件：${err && err.message ? err.message : '未知错误'}`);
  });

  return { ok: true };
}

function openWebUrl(rawUrl) {
  const checked = validateWebUrl(rawUrl);
  if (!checked.ok) {
    notifyUiError(checked.error);
    return checked;
  }

  if (!mainWindow || mainWindow.isDestroyed()) {
    pendingLaunchTarget = { type: 'url', value: checked.url };
    createMainWindow();
    return { ok: true };
  }

  appMode = 'playing';
  currentTarget = {
    type: 'url',
    target: checked.url,
    title: checked.title,
    subtitle: checked.subtitle,
    loading: true,
  };

  recordRecentItem(currentTarget);
  mainWindow.setTitle(`${checked.title} — Racso Player`);
  hideHudImmediately();
  createFreshContentView();
  startHoverPolling();
  broadcastAppState();
  rebuildApplicationMenu();

  contentView.webContents.loadURL(checked.url).catch((err) => {
    if (err && err.code === 'ERR_ABORTED') return;
    returnToWelcome(`无法访问网址：${err && err.message ? err.message : '连接失败'}`);
  });

  return { ok: true };
}

function returnToWelcome(errorMessage = null) {
  studio.reset();
  aiControl.reset();
  stopHoverPolling();
  stopWindowDrag();
  hideHudImmediately();

  if (contentView) {
    destroyView(contentView);
    contentView = null;
  }

  appMode = 'welcome';
  currentTarget = null;
  isHtmlFullScreen = false;

  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.setTitle('Racso Player');
    mainWindow.webContents.focus();
  }

  broadcastAppState();
  rebuildApplicationMenu();

  if (errorMessage) {
    notifyUiError(errorMessage);
  }
}

function reloadCurrentContent() {
  if (appMode !== 'playing' || !contentView || contentView.webContents.isDestroyed()) {
    return;
  }
  contentView.webContents.reload();
}

async function showOpenFileDialog() {
  if (!mainWindow || mainWindow.isDestroyed()) {
    createMainWindow();
  }
  focusMainWindow();

  const result = await dialog.showOpenDialog(mainWindow, {
    title: '选择本地 HTML 文件',
    buttonLabel: '播放',
    properties: ['openFile'],
    filters: [
      { name: 'HTML 文件', extensions: ['html', 'htm'] },
    ],
  });

  if (result.canceled || !result.filePaths || !result.filePaths.length) {
    return { ok: false, canceled: true };
  }

  return openLocalFile(result.filePaths[0]);
}

// ---------------------------------------------------------------------------
// Top hover HUD visibility & auto-hide state machine
// ---------------------------------------------------------------------------

function clearHudTimers() {
  if (hudHideTimer) {
    clearTimeout(hudHideTimer);
    hudHideTimer = null;
  }
  if (hudCollapseTimer) {
    clearTimeout(hudCollapseTimer);
    hudCollapseTimer = null;
  }
}

function startHoverPolling() {
  stopHoverPolling();
  hoverPollTimer = setInterval(pollTopEdgeHover, 100);
}

function stopHoverPolling() {
  if (hoverPollTimer) {
    clearInterval(hoverPollTimer);
    hoverPollTimer = null;
  }
}

function pollTopEdgeHover() {
  if (appMode !== 'playing' || !mainWindow || mainWindow.isDestroyed()) {
    return;
  }
  if (!mainWindow.isVisible() || mainWindow.isMinimized()) {
    if (hudVisible) hideHudImmediately();
    return;
  }

  if (isDraggingWindow || hudUrlBarOpen || hudMenuOpen) {
    clearHudTimers();
    if (!hudVisible) showHud();
    return;
  }

  const cursor = screen.getCursorScreenPoint();
  const bounds = mainWindow.getContentBounds();
  const inX = cursor.x >= bounds.x && cursor.x <= bounds.x + bounds.width;
  const relY = cursor.y - bounds.y;

  if (!hudVisible) {
    const canTrigger = mainWindow.isFocused() || mainWindow.isAlwaysOnTop();
    if (canTrigger && inX && relY >= 0 && relY <= HUD_TRIGGER_ZONE_PX) {
      showHud();
    }
    return;
  }

  const inKeepZone = inX && relY >= -6 && relY <= HUD_KEEP_ZONE_PX;
  if (inKeepZone) {
    if (hudCollapseTimer) showHud();
    clearHudTimers();
  } else if (!hudHideTimer) {
    hudHideTimer = setTimeout(() => {
      hudHideTimer = null;
      fadeOutAndCollapseHud();
    }, HUD_HIDE_DELAY_MS);
  }
}

function showHud(options = {}) {
  if (appMode !== 'playing' || !mainWindow || mainWindow.isDestroyed() || !hudView) {
    return;
  }

  clearHudTimers();
  hudVisible = true;
  setHudViewDisplayed(true);

  if (hudView.webContents && !hudView.webContents.isDestroyed()) {
    hudView.webContents.send('hud:visibility', {
      visible: true,
      openUrlBar: Boolean(options.openUrlBar),
    });
    if (options.openUrlBar) {
      hudUrlBarOpen = true;
      hudView.webContents.focus();
    }
  }
}

function fadeOutAndCollapseHud() {
  if (!hudVisible || isDraggingWindow || hudUrlBarOpen || hudMenuOpen) return;

  if (hudView && hudView.webContents && !hudView.webContents.isDestroyed()) {
    hudView.webContents.send('hud:visibility', { visible: false, openUrlBar: false });
  }

  if (hudCollapseTimer) clearTimeout(hudCollapseTimer);
  hudCollapseTimer = setTimeout(() => {
    hudCollapseTimer = null;
    if (isDraggingWindow || hudUrlBarOpen || hudMenuOpen) return;
    hudVisible = false;
    setHudViewDisplayed(false);
  }, HUD_FADE_OUT_MS);
}

function hideHudImmediately() {
  clearHudTimers();
  hudVisible = false;
  hudUrlBarOpen = false;
  hudMenuOpen = false;
  if (hudView && hudView.webContents && !hudView.webContents.isDestroyed()) {
    hudView.webContents.send('hud:visibility', { visible: false, openUrlBar: false });
  }
  setHudViewDisplayed(false);
}

function setHudUrlBarOpen(open) {
  hudUrlBarOpen = Boolean(open);
  if (appMode === 'welcome') {
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.webContents.focus();
      mainWindow.webContents.send('welcome:focus-url');
    }
    return;
  }

  if (hudUrlBarOpen) {
    showHud({ openUrlBar: true });
  } else {
    if (hudView && hudView.webContents && !hudView.webContents.isDestroyed()) {
      hudView.webContents.send('hud:url-bar', false);
    }
    if (contentView && contentView.webContents && !contentView.webContents.isDestroyed()) {
      contentView.webContents.focus();
    }
  }
}

// ---------------------------------------------------------------------------
// Smooth frameless window drag from HUD (multi-display DPI-safe)
// ---------------------------------------------------------------------------

function startWindowDrag() {
  if (!mainWindow || mainWindow.isDestroyed() || mainWindow.isFullScreen()) return;
  stopWindowDrag();
  clearHudTimers();

  isDraggingWindow = true;
  dragStartCursor = screen.getCursorScreenPoint();
  dragStartBounds = mainWindow.getBounds();

  dragPollTimer = setInterval(() => {
    if (!isDraggingWindow || !mainWindow || mainWindow.isDestroyed() || mainWindow.isFullScreen()) {
      stopWindowDrag();
      return;
    }
    const cur = screen.getCursorScreenPoint();
    const dx = cur.x - dragStartCursor.x;
    const dy = cur.y - dragStartCursor.y;
    mainWindow.setBounds({
      x: Math.round(dragStartBounds.x + dx),
      y: Math.round(dragStartBounds.y + dy),
      width: dragStartBounds.width,
      height: dragStartBounds.height,
    });
  }, 16);
}

function stopWindowDrag() {
  if (dragPollTimer) {
    clearInterval(dragPollTimer);
    dragPollTimer = null;
  }
  if (isDraggingWindow) {
    isDraggingWindow = false;
    dragStartCursor = null;
    dragStartBounds = null;
    scheduleBoundsSave();
    broadcastAppState();
  }
}

// ---------------------------------------------------------------------------
// Window controls & multi-display switching
// ---------------------------------------------------------------------------

function focusMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

function toggleAlwaysOnTop() {
  if (!mainWindow || mainWindow.isDestroyed()) return false;
  const next = !mainWindow.isAlwaysOnTop();
  mainWindow.setAlwaysOnTop(next, 'floating');
  persistedState.alwaysOnTop = next;
  savePersistedStateNow();
  broadcastAppState();
  rebuildApplicationMenu();
  return next;
}

function toggleFullScreen() {
  if (!mainWindow || mainWindow.isDestroyed()) return false;
  const next = !mainWindow.isFullScreen();
  mainWindow.setFullScreen(next);
  return next;
}

function toggleMaximizeRestore() {
  if (!mainWindow || mainWindow.isDestroyed() || mainWindow.isFullScreen()) return;
  if (mainWindow.isMaximized()) {
    mainWindow.unmaximize();
  } else {
    mainWindow.maximize();
  }
}

function getDisplaySnapshot() {
  const displays = screen.getAllDisplays();
  const primaryId = screen.getPrimaryDisplay().id;
  const activeDisplay =
    mainWindow && !mainWindow.isDestroyed()
      ? screen.getDisplayMatching(mainWindow.getBounds())
      : screen.getPrimaryDisplay();

  return displays.map((d, index) => ({
    id: d.id,
    index,
    isPrimary: d.id === primaryId,
    isCurrent: activeDisplay && d.id === activeDisplay.id,
    label: d.label || `显示器 ${index + 1}`,
    width: d.bounds.width,
    height: d.bounds.height,
  }));
}

function moveToDisplay(targetDisplayId = null) {
  if (!mainWindow || mainWindow.isDestroyed()) return { ok: false };
  const displays = screen.getAllDisplays();
  if (displays.length <= 1) {
    return { ok: false, reason: 'single-display' };
  }

  const currentBounds = mainWindow.getBounds();
  const currentDisplay = screen.getDisplayMatching(currentBounds);
  const currentIdx = Math.max(
    0,
    displays.findIndex((d) => d.id === currentDisplay.id)
  );

  let targetDisplay = null;
  if (targetDisplayId !== null && targetDisplayId !== undefined) {
    targetDisplay = displays.find((d) => d.id === targetDisplayId) || null;
  }
  if (!targetDisplay) {
    targetDisplay = displays[(currentIdx + 1) % displays.length];
  }
  if (!targetDisplay || targetDisplay.id === currentDisplay.id) {
    return { ok: false, reason: 'same-display' };
  }

  const wa = targetDisplay.workArea;
  const newWidth = Math.max(MIN_WIDTH, Math.min(currentBounds.width, wa.width - 40));
  const newHeight = Math.max(MIN_HEIGHT, Math.min(currentBounds.height, wa.height - 40));
  const targetBounds = {
    x: Math.round(wa.x + (wa.width - newWidth) / 2),
    y: Math.round(wa.y + (wa.height - newHeight) / 2),
    width: Math.round(newWidth),
    height: Math.round(newHeight),
  };

  if (mainWindow.isFullScreen()) {
    mainWindow.once('leave-full-screen', () => {
      if (!mainWindow || mainWindow.isDestroyed()) return;
      mainWindow.setBounds(targetBounds, false);
      persistedState.bounds = targetBounds;
      savePersistedStateNow();
      setTimeout(() => {
        if (mainWindow && !mainWindow.isDestroyed()) {
          mainWindow.setFullScreen(true);
        }
      }, 120);
    });
    mainWindow.setFullScreen(false);
  } else {
    mainWindow.setBounds(targetBounds, true);
    persistedState.bounds = targetBounds;
    savePersistedStateNow();
    broadcastAppState();
    rebuildApplicationMenu();
  }

  return { ok: true, displayId: targetDisplay.id };
}

function showDisplaySwitcherMenu() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  const list = getDisplaySnapshot();
  if (list.length <= 1) return;
  if (list.length === 2) {
    moveToDisplay();
    return;
  }

  hudMenuOpen = true;
  clearHudTimers();

  const template = list.map((d) => ({
    label: `${d.label}${d.isPrimary ? '（主屏）' : ''}  ${d.width}×${d.height}`,
    type: 'radio',
    checked: d.isCurrent,
    click: () => {
      moveToDisplay(d.id);
    },
  }));

  const popupMenu = Menu.buildFromTemplate(template);
  popupMenu.popup({
    window: mainWindow,
    callback: () => {
      hudMenuOpen = false;
    },
  });
}

// ---------------------------------------------------------------------------
// State broadcast to trusted UI views
// ---------------------------------------------------------------------------

function buildUiStatePayload() {
  const displays = getDisplaySnapshot();
  const currentDisplayIndex = displays.findIndex((d) => d.isCurrent);
  return {
    mode: appMode,
    target: currentTarget
      ? {
          type: currentTarget.type,
          target: currentTarget.target,
          title: currentTarget.title,
          subtitle: currentTarget.subtitle,
          loading: Boolean(currentTarget.loading),
        }
      : null,
    alwaysOnTop: Boolean(mainWindow && !mainWindow.isDestroyed() && mainWindow.isAlwaysOnTop()),
    fullScreen: Boolean(
      mainWindow && !mainWindow.isDestroyed() && (mainWindow.isFullScreen() || isHtmlFullScreen)
    ),
    displays,
    currentDisplayIndex: currentDisplayIndex >= 0 ? currentDisplayIndex : 0,
    recents: persistedState.recents,
  };
}

function broadcastAppState() {
  const payload = buildUiStatePayload();
  if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.webContents.isDestroyed()) {
    mainWindow.webContents.send('app:state', payload);
  }
  if (hudView && hudView.webContents && !hudView.webContents.isDestroyed()) {
    hudView.webContents.send('app:state', payload);
  }
}

function notifyUiError(message) {
  if (!message) return;
  if (appMode === 'playing' && hudView && hudView.webContents && !hudView.webContents.isDestroyed()) {
    showHud();
    hudView.webContents.send('app:error', message);
  }
  if (mainWindow && !mainWindow.isDestroyed() && !mainWindow.webContents.isDestroyed()) {
    mainWindow.webContents.send('app:error', message);
  }
}

// ---------------------------------------------------------------------------
// Native macOS Application Menu
// ---------------------------------------------------------------------------

function rebuildApplicationMenu() {
  const displays = getDisplaySnapshot();
  const isPlaying = appMode === 'playing';
  const alwaysOnTop = Boolean(mainWindow && !mainWindow.isDestroyed() && mainWindow.isAlwaysOnTop());

  const displaySubmenu =
    displays.length > 1
      ? [
          {
            label: '移至下一个显示器',
            accelerator: 'Control+Command+Right',
            click: () => moveToDisplay(),
          },
          { type: 'separator' },
          ...displays.map((d) => ({
            label: `${d.label}${d.isPrimary ? '（主屏）' : ''}  ${d.width}×${d.height}`,
            type: 'radio',
            checked: d.isCurrent,
            click: () => moveToDisplay(d.id),
          })),
        ]
      : [
          {
            label: '当前仅连接 1 台显示器',
            enabled: false,
          },
        ];

  const template = [
    {
      label: app.name,
      submenu: [
        { role: 'about', label: '关于 Racso Player' },
        { type: 'separator' },
        { role: 'hide', label: '隐藏 Racso Player' },
        { role: 'hideOthers', label: '隐藏其他' },
        { role: 'unhide', label: '全部显示' },
        { type: 'separator' },
        { role: 'quit', label: '退出 Racso Player' },
      ],
    },
    {
      label: '文件',
      submenu: [
        {
          label: '打开本地 HTML 文件…',
          accelerator: 'Command+O',
          click: () => showOpenFileDialog(),
        },
        {
          label: '打开网址…',
          accelerator: 'Command+L',
          click: () => {
            if (!mainWindow || mainWindow.isDestroyed()) {
              createMainWindow();
              return;
            }
            focusMainWindow();
            setHudUrlBarOpen(true);
          },
        },
        { type: 'separator' },
        {
          label: '返回欢迎页',
          accelerator: 'Shift+Command+H',
          enabled: isPlaying,
          click: () => returnToWelcome(),
        },
        {
          label: '重新载入',
          accelerator: 'Command+R',
          enabled: isPlaying,
          click: () => reloadCurrentContent(),
        },
        { type: 'separator' },
        {
          label: '关闭窗口',
          accelerator: 'Command+W',
          click: () => {
            if (mainWindow && !mainWindow.isDestroyed()) {
              mainWindow.close();
            }
          },
        },
      ],
    },
    {
      label: '编辑',
      submenu: [
        { role: 'undo', label: '撤销' },
        { role: 'redo', label: '重做' },
        { type: 'separator' },
        { role: 'cut', label: '剪切' },
        { role: 'copy', label: '复制' },
        { role: 'paste', label: '粘贴' },
        { role: 'selectAll', label: '全选' },
      ],
    },
    {
      label: '视图',
      submenu: [
        {
          label: '切换全屏',
          accelerator: 'Command+Return',
          click: () => toggleFullScreen(),
        },
        {
          label: '窗口置顶',
          type: 'checkbox',
          checked: alwaysOnTop,
          accelerator: 'Command+T',
          click: () => toggleAlwaysOnTop(),
        },
        { type: 'separator' },
        {
          label: '放大',
          accelerator: 'Command+Plus',
          enabled: isPlaying,
          click: () => adjustContentZoom(0.5),
        },
        {
          label: '缩小',
          accelerator: 'Command+-',
          enabled: isPlaying,
          click: () => adjustContentZoom(-0.5),
        },
        {
          label: '实际大小',
          accelerator: 'Command+0',
          enabled: isPlaying,
          click: () => resetContentZoom(),
        },
      ],
    },
    studio.menu(rebuildApplicationMenu),
    aiControl.menu(rebuildApplicationMenu),
    threert.menu(rebuildApplicationMenu, () => mainWindow),
    {
      label: '窗口',
      submenu: [
        { role: 'minimize', label: '最小化' },
        {
          label: '切换显示器',
          submenu: displaySubmenu,
        },
      ],
    },
  ];

  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function adjustContentZoom(delta) {
  if (appMode !== 'playing' || !contentView || contentView.webContents.isDestroyed()) return;
  const current = contentView.webContents.getZoomLevel();
  const next = Math.max(-4, Math.min(4, current + delta));
  contentView.webContents.setZoomLevel(next);
}

function resetContentZoom() {
  if (appMode !== 'playing' || !contentView || contentView.webContents.isDestroyed()) return;
  contentView.webContents.setZoomLevel(0);
}

// ---------------------------------------------------------------------------
// Strict IPC handlers (UI-only privileges + isolated content file-drop)
// ---------------------------------------------------------------------------

function registerIpcHandlers() {
  const guardUi = (handler) => (event, ...args) => {
    if (!isTrustedUiEvent(event)) {
      return { ok: false, error: '未授权的调用来源。' };
    }
    return handler(event, ...args);
  };

  ipcMain.handle('app:get-state', guardUi(() => buildUiStatePayload()));
  ipcMain.handle('file:pick', guardUi(() => showOpenFileDialog()));
  ipcMain.handle('file:open', guardUi((_event, filePath) => openLocalFile(filePath)));
  ipcMain.handle('url:open', guardUi((_event, rawUrl) => openWebUrl(rawUrl)));

  ipcMain.handle(
    'recents:clear',
    guardUi(() => {
      persistedState.recents = [];
      savePersistedStateNow();
      broadcastAppState();
      return { ok: true };
    })
  );

  ipcMain.handle(
    'window:toggle-top',
    guardUi(() => ({ ok: true, alwaysOnTop: toggleAlwaysOnTop() }))
  );

  ipcMain.handle(
    'window:toggle-fullscreen',
    guardUi(() => ({ ok: true, fullScreen: toggleFullScreen() }))
  );

  ipcMain.handle(
    'window:switch-display',
    guardUi((_event, displayId) => {
      if (displayId === 'menu') {
        showDisplaySwitcherMenu();
        return { ok: true };
      }
      return moveToDisplay(displayId ?? null);
    })
  );

  ipcMain.on('window:close', (event) => {
    if (!isTrustedUiEvent(event)) return;
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.close();
    }
  });

  ipcMain.on('window:minimize', (event) => {
    if (!isTrustedUiEvent(event)) return;
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.minimize();
    }
  });

  ipcMain.on('window:maximize-toggle', (event) => {
    if (!isTrustedUiEvent(event)) return;
    toggleMaximizeRestore();
  });

  ipcMain.on('window:home', (event) => {
    if (!isTrustedUiEvent(event)) return;
    returnToWelcome();
  });

  ipcMain.on('window:reload', (event) => {
    if (!isTrustedUiEvent(event)) return;
    reloadCurrentContent();
  });

  ipcMain.on('window:drag-start', (event) => {
    if (!isTrustedUiEvent(event)) return;
    startWindowDrag();
  });

  ipcMain.on('window:drag-end', (event) => {
    if (!isTrustedUiEvent(event)) return;
    stopWindowDrag();
  });

  ipcMain.on('hud:url-bar-state', (event, open) => {
    if (!isTrustedUiEvent(event)) return;
    hudUrlBarOpen = Boolean(open);
    if (!hudUrlBarOpen && contentView && contentView.webContents && !contentView.webContents.isDestroyed()) {
      contentView.webContents.focus();
    }
  });

  // Isolated one-way drop channel from content-preload.js (strictly validated)
  ipcMain.on('content:file-drop', (event, filePath) => {
    if (!isContentMainFrameEvent(event)) return;
    const checked = validateLocalHtmlPath(filePath);
    if (!checked.ok) {
      notifyUiError(checked.error);
      return;
    }
    openLocalFile(checked.filePath);
  });
}

// ---------------------------------------------------------------------------
// App lifecycle bootstrap
// ---------------------------------------------------------------------------

if (gotSingleInstanceLock) {
  app.whenReady().then(() => {
    loadPersistedState();
    configureSessions();
    registerIpcHandlers();
    threert.registerIpcHandlers();

    if (!pendingLaunchTarget) {
      pendingLaunchTarget = parseTargetFromArgv(process.argv, process.cwd());
    }

    createMainWindow();

    // Keep multi-display menu and HUD state in sync with hot-plugged monitors
    const onDisplayChange = () => {
      broadcastAppState();
      rebuildApplicationMenu();
    };
    screen.on('display-added', onDisplayChange);
    screen.on('display-removed', onDisplayChange);
    screen.on('display-metrics-changed', onDisplayChange);

    app.on('activate', () => {
      if (!mainWindow || mainWindow.isDestroyed()) {
        createMainWindow();
      } else {
        focusMainWindow();
      }
    });
  });

  app.on('before-quit', () => {
    aiControl.shutdown();
    threert.shutdown();
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') {
      app.quit();
    }
  });
}
