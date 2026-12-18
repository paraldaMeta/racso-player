# Racso Player

**把 HTML 当作品放映。** 在 Mac 或 Android 手机上打开交互课件、WebGL 展示或动态海报，窗口里只留作品本身。在 Mac 上把鼠标移到顶部，或在手机上轻点顶部细条，即可调出工具栏。日常上网仍可使用原来的浏览器。

**A frameless HTML player and visual layout editor for Apple Silicon Macs and Android.** Present interactive slides, WebGL scenes and motion posters in a clean window. Use the optional local CLI to let an agent inspect and operate a document. A separate ThreeRT integration previews ray-traced projects.

[English guide](#english-guide) · [MIT](LICENSE) · [示例场景](examples/pearl/game.ts)

## 下载与安装

[Mac 1.4.0 · Apple Silicon](https://github.com/paraldaMeta/racso-player/releases/download/v1.4.0/Racso-Player-1.4.0-mac-arm64.zip)　·　[Android 1.1.0 · APK](https://github.com/paraldaMeta/racso-player/releases/download/v1.4.0/Racso-Player-Android-1.1.0.apk)　·　[发布记录与校验值](https://github.com/paraldaMeta/racso-player/releases/tag/v1.4.0)

- **Mac** 解压后将应用放入「应用程序」。此构建使用本地临时签名，未经 Apple 公证。请先核对来源和校验值，或使用下方命令自行构建。
- **Android 8.0 及以上** 使用系统 WebView，手机端详细说明、源码和构建脚本见 [android](android/README.md)。通过文件管理器打开单个 HTML，带图片、脚本或视频时请选择整个项目文件夹。安卓支持画中画和 USB 配对操控。ThreeRT 渲染仍需 Mac。

## 在画面上直接拖动文字

1. 打开本地 HTML，切到需要调整的页面。Mac 按 **⌘E** 或点顶部铅笔，Android 点顶部细条再选「编辑」。
2. 用鼠标或手指拖动文字块。选中后可放大、缩小、撤销或重做。Mac 支持方向键微调，按住 Shift 每次移动 10 像素。
3. 点「预览」恢复页面交互，翻页后可点「继续编辑」。点「另存」生成排版副本。若项目有相对路径资源，请将副本保存在原文件旁边。退出前请先另存，退出或刷新会丢弃临时修改。

编辑作用于可选中的 HTML 元素。图片、视频、Canvas 和 WebGL 内绘制的文字不能单独选取。排版副本保留原始 HTML 和脚本，并在文末增加 CSS 定位规则。页面通过 data-page、data-slide-index 或 data-scene 标记章节时，规则会限定到对应章节。复用同一个元素且没有章节标记的站点、严格内容安全策略或运行时改写样式的页面，可能需要额外适配。建议先预览并重新打开副本确认。

拖动由 [interact.js 1.10.29](https://github.com/taye/interact.js) 提供，随包离线使用，许可见 [NOTICE](android/assets/NOTICE.txt)。只打开可信项目。

**English** · [Download Mac and Android builds](https://github.com/paraldaMeta/racso-player/releases/tag/v1.4.0). On Mac press ⌘E, or on Android tap the top handle and choose 编辑. Drag text directly, preview and save a copy using 另存. Keep the copy beside the original to preserve relative asset paths. Text painted into canvas or images cannot be moved independently.

## 1.3.0 更新

- 窗口在同一屏幕上移动时跳过菜单重建。跨屏移动和显示器变化仍会更新菜单。
- 切换页面后忽略旧页面的延迟加载错误，最近打开的网址统一格式并去重。
- 本地 AI 会话隔离异步结果，防止重复派发分包请求。输入前重新检查可见性和敏感字段。
- ThreeRT 试映核对当前项目路径，拒绝无法解码的渲染结果。
- 新增属性测试，覆盖快捷键、工具栏、自动刷新、页面切换、AI 会话、ThreeRT 取消等行为。

运行 `npm test` 执行 18 项自动测试。可选的桌面交互测试需要本机安装 Playwright，并先停止已有的 AI 操控会话。该测试会打开自带测试页并短暂开启本地操控。

```sh
npm run build
node tests/dom-properties.cjs "dist/Racso Player-darwin-arm64/Racso Player.app/Contents/MacOS/Racso Player"
```

## 三种用法

- **现场放映**　拖入 HTML，或用 ⌘O 打开本地文件。⌘Enter 切换全屏，Esc 退出，⌘T 置顶。顶部工具栏可将窗口移动到另一块屏幕。
- **边改边看**　在「工作室」中开启保存后刷新，或按 ⇧⌘F 查看帧率和窗口尺寸。⇧⌘I 将画面、可见文字和控件位置复制到本机剪贴板。
- **交给 AI 试用**　只为当前本地文件开启操控，让 Codex 等工具通过命令行读取页面、点击按钮、填写普通文本、滚动、翻页和截图。可用它复现“点下一页后画面没动”之类的问题。

## 运行和构建

需要 Apple Silicon、macOS、Node.js 22.12+ 和 npm。首次安装需要联网下载 Electron。执行以下命令可从源码运行。

```sh
git clone https://github.com/paraldaMeta/racso-player.git
cd racso-player
npm ci
npm test
npm start
```

运行 `npm run build` 可生成 `dist/Racso Player-darwin-arm64/Racso Player.app`。这是本机临时签名构建，未做 Apple 公证。若要关联本地文件，在 Finder 中选中一个 HTML，按 ⌘I，选择「打开方式」和「全部更改」。无需更换默认网页浏览器。

## 验证一次 AI 操作

在播放器打开一个可信的本地 HTML 文件，从菜单选择 **AI 操控 → 开启当前本地 HTML 会话**。另开终端，在项目目录运行以下命令。

```sh
node racso.cjs status
node racso.cjs snapshot --json
node racso.cjs key ArrowRight
node racso.cjs shot
```

按快照返回的编号操作。例如编号 3 是按钮时用 `node racso.cjs click 3`，编号 2 是普通输入框时用 `node racso.cjs fill 2 "Hello"`。页面变化后重新获取编号。完整命令见 `node racso.cjs help`。

**权限与隐私**　操控默认关闭。启用时，同一系统账户下能访问 `~/.racso-player/control.sock` 的程序都可能控制当前文件。切换文件、文档重载或关闭窗口时会停止，也可从菜单手动停止。请只对可信文件开启。截图保留在 `~/.racso-player/shots/`，可能含敏感画面。外部 AI 工具如何处理数据取决于你使用的客户端。播放器没有内置大模型。

## 可选的 ThreeRT 硬件光追

普通 HTML 直接使用 Chromium 渲染。光追需要独立安装兼容的 ThreeRT CLI 和硬件，测试使用 0.5.3。若应用包里没有 `threert` 可执行文件，只有图形客户端，则不能使用此功能。可指定绝对路径启动。

```sh
THREERT_BIN="/absolute/path/to/threert" npm start
```

选择 **光追 (ThreeRT) → 试映 · Pearl**，或选取含 `game.ts` 的可信项目。播放器调用 ThreeRT 打开项目、开启硬件光追并请求至少 32 帧的累积画面。预览窗口可保存 PNG。实时交互在 ThreeRT 客户端中进行。输出尺寸和内部光追分辨率可能不同。渲染会切换 ThreeRT 当前项目，操作前请保存工作。

## English guide

1. On an Apple Silicon Mac with Node.js 22.12 or later, run `npm ci`, `npm test`, then `npm start`. Use `npm run build` for an ad-hoc signed, non-notarized local build.
2. Drop a trusted HTML file into the player. Press ⌘Enter for full screen, ⌘T to pin, or ⌘O to open another file. Menus are in Chinese.
3. Enable **AI 操控 → 开启当前本地 HTML 会话** for a local document. Run `node racso.cjs snapshot --json` and then `node racso.cjs click 3` if 3 is the desired control. Access is off by default. While enabled, other processes running as your OS user may also access the socket. Screenshots remain on disk.
4. For the optional Pearl demo, point `THREERT_BIN` at a compatible ThreeRT CLI and choose **光追 (ThreeRT) → 试映 · Pearl**. The external renderer operates on trusted 3D projects. It does not convert DOM elements into ray-traced geometry.

## License

The player and original sample code are available under the [MIT License](LICENSE). Electron, ThreeRT and other third-party software retain their own licenses. This repository does not distribute ThreeRT or ego lite.
