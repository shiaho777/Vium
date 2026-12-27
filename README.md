# Vium

**简体中文** · [English](README.en.md)　｜　[官网](https://shiaho.sbs/vium/) · [使用指南](docs/guide.md) · [参与讨论](https://github.com/shiaho777/Vium/issues)

Vium 的目标是做一款现代、强大、支持**深度定制**的开源 Android 浏览器。

单手浏览时，你可能希望把常用按钮放在拇指够得到的位置。查资料时，你可能更想把十几个标签页按任务排好，随时切回上次读到的地方。我们希望把这些选择交给你，从界面布局到操作方式，都能按自己的习惯来。

**目前是基础版。** 手机上可以用底栏切换页面。读到想保留的内容，点「留页返回」就能回到刚才的列表，再打开另一篇对照阅读。随时可在设置里切回经典布局。[试试这套操作](docs/guide.md#单手浏览)

## 基础版做到了什么

Vium 复用 Chromium 的 Android 界面、标签页管理和浏览器服务，由 Android System WebView 渲染网页。浏览器通过统一的页面接口控制导航、接收页面状态和处理网站请求。这样，开发者可以单独改进标签页和工具栏的交互，不必同时改动渲染引擎。

| 日常操作 | 已接入的能力 | 对应源码 |
| --- | --- | --- |
| 在多个页面之间切换 | 新建和切换标签页、前进后退、恢复上次的浏览会话 | [标签页管理](overlay/chrome/android/java/src/org/chromium/chrome/browser/tabmodel) · [会话存储](overlay/chrome/android/java/src/org/chromium/chrome/browser/app/tabmodel/BrowserTabSessionStorage.java) |
| 阅读与浏览 | 地址栏导航、长按链接菜单、页内查找、页面翻译 | [页面接口](overlay/chrome/browser/engine/android/java/src/org/chromium/chrome/browser/engine/PageSession.java) · [翻译](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) |
| 与网站交互 | 网站权限、文件选择、上传和下载 | [WebView 适配](overlay/chrome/browser/engine/android/webview/java/src/org/chromium/chrome/browser/engine/webview) · [下载](overlay/chrome/browser/download/android) |

当前提供源码，尚未在 GitHub 发布 APK。默认构建面向 **Android 10 及以上的 ARM64 设备**。网页兼容性会受到设备上 WebView 版本的影响。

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
