# Racso Player

**把 HTML 当作品放映。** 在 Mac 上打开交互课件、WebGL 展示或动态海报，窗口里只留作品本身。鼠标移到顶部，才会出现播放工具。日常上网仍可使用原来的浏览器。

**A frameless HTML player for Apple Silicon Macs.** Present interactive slides, WebGL scenes and motion posters in a clean window. Use the optional local CLI to let an agent inspect and operate a document. A separate ThreeRT integration previews ray-traced projects.

[English guide](#english-guide) · [MIT](LICENSE) · [示例场景](examples/pearl/game.ts)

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
