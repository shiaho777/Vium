# Vium

**简体中文** · [English](README.en.md)　｜　[官网](https://shiaho.sbs/vium/) · [使用指南](docs/guide.md) · [参与讨论](https://github.com/shiaho777/Vium/issues)

Vium 是一款基于 Chromium、支持深度定制的开源 Android 浏览器。**保留 Chromium 的界面风格、操作习惯和成熟功能，是 Vium 的长期目标。** 我们将浏览器应用层与渲染内核解耦，让这套熟悉的浏览体验也能在 Android System WebView 上延续。

你可以沿用 Chromium 的经典布局，也可以把常用按钮移到拇指够得到的位置，给地址栏滑动手势分配常用操作。比如，左滑可以切换标签页，也可以直接打开历史记录。

**目前是基础版。** 手机上可以用底栏切换页面。读到想保留的内容，点「留页返回」就能回到刚才的列表，再打开另一篇对照阅读。[试试这套操作](docs/guide.md#单手浏览)

## 基础版做到了什么

默认构建使用 Android System WebView 渲染网页。Chromium 的标签页、地址栏和浏览器服务通过统一的页面接口与 WebView 协作。比如，你在网页上点「后退」时，标签页会通过这个接口让 WebView 返回上一页。浏览器随后更新地址栏，并判断能否前进。

完善内核适配时，我们以 Chromium 原有的操作和结果为参照，逐项补齐功能。部分能力受设备上的 WebView 版本和公开接口限制。

| 日常操作 | 已接入的能力 | 对应源码 |
| --- | --- | --- |
| 在多个页面之间切换 | 新建和切换标签页、前进后退、恢复上次的浏览会话 | [标签页管理](overlay/chrome/android/java/src/org/chromium/chrome/browser/tabmodel) · [会话存储](overlay/chrome/android/java/src/org/chromium/chrome/browser/app/tabmodel/BrowserTabSessionStorage.java) |
| 阅读与浏览 | 地址栏导航、长按链接菜单、页内查找、页面翻译 | [页面接口](overlay/chrome/browser/engine/android/java/src/org/chromium/chrome/browser/engine/PageSession.java) · [翻译](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) |
| 与网站交互 | 网站权限、文件选择、上传和下载 | [WebView 适配](overlay/chrome/browser/engine/android/webview/java/src/org/chromium/chrome/browser/engine/webview) · [下载](overlay/chrome/browser/download/android) |

默认构建面向 **Android 10 及以上的 ARM64 设备**。GitHub 目前只发布独立内核包。公开插件会核对 Vium 主程序的签名。使用自己的密钥构建浏览器时，请[配套构建并签名插件](tools/engines/README.md#构建和签名)。

## 更换浏览器内核

默认 APK 使用 Android System WebView，不内置独立网页内核。使用带内核商店的版本时，可以在 **设置 → 浏览器内核** 管理插件。

1. 打开 **内核商店**，按内核或技术名称搜索，例如 Gecko、Blink。点按内核可查看大小和项目主页。
2. 选择 **下载**。若系统提示，允许 Vium 安装应用，返回后确认安装。已有[内核 ZIP](https://github.com/shiaho777/Vium/releases/tag/engines-v1) 时，也可以点 **从本地导入内核** 直接选择文件，无需解压。
3. 回到 **浏览器内核**，点已安装的内核，选择 **设为默认内核**，新建普通标签页。要切回系统内核，点 **Android System WebView**。

**下载源** 可选择 GitHub 直连、加速镜像或自定义 HTTPS 目录。自动模式优先沿用上次可用的线路，失败时切换。暂停的下载可继续，服务器支持范围请求时会从断点恢复。所有线路使用同一签名校验。第三方浏览器的 APK、AAR 或任意 ZIP 不能直接导入。

新版插件支持 ARM64 设备的 4 KB 和 16 KB 内存页。**GeckoView 162**、**Chromium 158** 和实验性的 **Servo 0.9.0** 需要 Android 11 或更高版本。实验性的 **WPE WebKit 2.55.2.4** 需要 Android 12 或更高版本。

切换后，当前标签页保留原内核。新建和恢复的普通标签页按网站规则和默认设置选择内核。无痕页和独立配置文件仅使用支持相应隔离方式的插件，否则使用系统 WebView。

各内核分别保存登录状态、Cookie 和网站数据。在 **设置 → 浏览器内核** 中，点按系统内核下方的 **管理网站数据和缓存**，或点按已安装的插件后选择该项。可用操作取决于内核版本。卸载插件会删除该插件的数据。

Servo 18 在 [B 站手机视频页](https://m.bilibili.com/video/BV18h411r7Z7) 上支持直接点封面播放，无需切换桌面版网站。网站需提供可播放的视频源。Servo 也支持大文件边下边播、HLS 直播和通过 MSE 播放分片。ClearKey、Widevine 临时会话取决于系统 WebView、设备和网站授权。

新版 Vium 可以在外置内核中使用保存的账号、地址和付款方式。首次使用摄像头、麦克风或定位时，先向网站授权，再按系统提示向所选插件授权。复杂表单和视频会议的兼容性会随网站和设备变化。

在分享面板点 **打印** 可以另存为 PDF。要离线阅读，点完整菜单顶部的下载图标，之后从 **下载内容** 打开。登录后，等正文和图片出现再保存。外置内核会一并保存已加载的动态正文、同源框架和网站允许读取的图片、样式及字体。存档可以离线阅读，无法继续执行原站操作。存档可能包含私人内容，分享前请检查。翻译、朗读、证书和视频操作见[网页工具使用说明](tools/engines/README.md#在网页上使用工具)和[各内核实测范围](tools/engines/VALIDATION.md)。

## 参与设计

你在手机上浏览网页时，最想改掉哪一步操作？欢迎在 [Issues](https://github.com/shiaho777/Vium/issues) 里描述当时的场景、现在需要怎么做，以及你希望怎样完成。一个具体的例子就能帮助我们判断哪些地方最值得开放定制。

## 从源码构建

Vium 以 Chromium **160.0.8193.0** 为基线。[CHROMIUM_REVISION](CHROMIUM_REVISION) 固定了上游提交。本仓库保存新增源码和分模块补丁，构建完整浏览器还需要 Chromium Android 工作树。

### 1. 准备工作树

使用 x86-64 Linux、Git 和 Python 3.9 或更高版本。按 [Chromium Android 构建指南](https://github.com/chromium/chromium/blob/48e0e9abd1d9d5168d4f8d7fe1cf8efde008a0b5/docs/android_build_instructions.md) 安装 `depot_tools`、检出 Android 源码并安装构建依赖。为 Vium 准备一份独立、干净的检出。

以下命令使用 GitHub CLI 克隆 Vium。将 `SRC` 改为 Chromium 的 `src` 目录。`gclient sync` 会将工作树和依赖同步到指定版本。

```sh
gh repo clone shiaho777/Vium
cd Vium
VIUM="$PWD"
SRC="$HOME/chromium/src"
REV="$(cat CHROMIUM_REVISION)"
(cd "$SRC/.." && gclient sync --revision "src@$REV")
```

### 2. 应用并核对改动

```sh
python3 tools/apply.py "$SRC" --check
python3 tools/apply.py "$SRC"
python3 tools/apply.py "$SRC" --verify
```

`--check` 只检查版本、文件和补丁。第二条命令会写入 Chromium 工作树，不会创建提交。如果已应用过 Vium，只需执行 `--verify` 核对内容。

### 3. 生成 ARM64 APK

以下命令使用新的 `out/vium` 目录。若该目录已有自定义构建参数，先备份 `args.gn`。

```sh
cd "$SRC"
python3 vium/translation/fetch.py
mkdir -p out/vium
cp vium/release.gn out/vium/args.gn
gn gen out/vium --root-target=//chrome/android:chrome_public_apk --root-pattern=//chrome/android:chrome_public_apk
ninja -C out/vium chrome_public_apk
```

输出位于 `out/vium/apks/Vium.apk`，应用 ID 为 `vium.browser`。更多细节见[构建与迁移记录](overlay/vium/README.md)。

<details>
<summary>开发者测试命令</summary>

在应用补丁后的 Chromium 源码根目录，用 JDK 17 或更高版本检查阅读位置、旧会话兼容性及损坏存档处理。测试用内存中的键值表替代 Android Bundle。

```sh
python3 vium/tools/test_browsing.py
```

在已构建的 Chromium 工作树中，使用与构建产物兼容的 JDK，把 `JSON_JAR` 设为本机 `org.json` JAR 的路径。以下测试使用两个独立资料库和内存中的 Drive 接口，可离线检查加密读写、双向同步、删除与冲突处理，无需账号或模拟器。

```sh
cd "$SRC"
python3 vium/tools/test_sync.py out/vium --json-jar "$JSON_JAR"
```

仅运行 Gradle 的 HTTPS 仪器测试时，才需要执行 `python3 "$VIUM/tools/test_tls.py" "$SRC"` 为本机回环地址生成测试证书。请勿提交生成的密钥。

</details>

## 贡献代码

- **新增文件**按 Chromium 的目录结构放入 [overlay](overlay)。对上游已有文件的改动保存在 [patches](patches) 中，按模块拆分。
- **提交 Pull Request** 时请描述改动前后的用户体验、测试环境和验证步骤。可参考[页面会话测试](overlay/vium/android/src/androidTest/java/org/chromium/chrome/browser/engine/testing/WebViewPageSessionCheck.java)和[本机测试](overlay/vium/tests)。
- **报告兼容性问题**时请附上 Android 和 WebView 版本、复现步骤及预期结果。请先移除截图和日志中的个人信息。

## 许可

Vium 原创代码与文档采用 [Apache License 2.0](LICENSE)。Chromium 上游代码保留[原有 BSD 许可](LICENSE.chromium)，其他第三方组件遵循各自的许可。详见 [NOTICE](NOTICE)。
