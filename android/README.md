# Racso Player Android 1.1.0

Android 8.0 起，使用系统 WebView。请保持 WebView 更新。放映会运行 JavaScript，请只选择可信文件和专门存放作品的文件夹。应用不会注册为普通网页的默认浏览器。

## 放映和手动编辑

- 单文件可通过文件管理器选择 Racso Player 打开。带 media、图片或脚本的项目，请解压后用「打开项目文件夹」授权根目录，入口 HTML 放在根目录。
- 点顶部细条后选「编辑」，直接用手指拖动文字。点「放大」「缩小」调整选中元素，支持撤销重做。「预览」恢复交互，「继续编辑」回到排版。点「另存」写入新的 HTML，请选择原目录和新文件名。保存只附加位置样式，不复制资源目录。
- 只支持本地 HTML 中能够命中的网页元素。图片和 Canvas 内的字不能独立拖动。翻页、刷新、切换文件前请另存。更多限制见[主说明](../README.md)。
- 工作室提供截图、文字与控件摘要、滤镜、帧率与尺寸、保存后刷新。文件提供商须支持持久读取、时间戳及随机读取，部分云盘可能需要重选或下载到本机。
- 手机以画中画、屏幕旋转和系统投屏代替部分桌面窗口操作。无法在安卓直接调用 macOS ThreeRT。Mac 上可用 node three-preview.cjs /受信任项目目录 生成单帧 HTML 再传到手机。此操作会切换 Mac 上 ThreeRT 项目，先保存工作。辅助脚本仅通过语法检查。

## 可选的 USB 操控

默认关闭。仅在可信电脑上安装 adb 并授权调试。打开本地作品，点「AI 操控」并授权本页。点状态文字查看配对信息。在电脑运行 python3 control.py，按提示输入名称和配对码，然后关闭配对框、收起抽屉。可输入以下命令，每次切换文件、重载或退后台后须重新授权。命令使用 adb 临时端口转发，完成后移除。不要分享配对码或包含它的截图。手机和电脑都会保留截图。

```
status
snapshot
click {"id":1}
fill {"id":2,"text":"Racso"}
key {"key":"ArrowRight"}
scroll {"direction":"top"}
shot
```

## 构建和复验

macOS 使用 Homebrew JDK 17、Android SDK Platform 35、Build Tools 35。把平台目录放入 tools/android-35，构建工具放入 tools/android-15，先 mkdir -p ../outputs tools。运行 bash build.sh check 先验证编译，再用 bash build.sh 生成签名 APK。签名密钥由本机首次生成，保存在 ~/.local/share/racso-android-signing，切勿提交或分享。更改签名后无法覆盖原安装。拖动组件已打包在 assets/interact.min.js。开源声明见 assets/NOTICE.txt。

在专用 emulator-5584 测试环境运行 bash test.sh。使用安装了 z3-solver 的 Python 运行 python3 test/prove.py。
