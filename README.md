# Vium

**简体中文** · [English](README.en.md)　｜　[官网](https://shiaho.sbs/vium/) · [隐私政策](https://shiaho.sbs/vium/privacy/) · [反馈问题](https://github.com/shiaho777/Vium/issues)

Vium 是一款开源 Android 浏览器。打开就能用，无需注册。书签和浏览历史默认保存在设备上。换手机时，你可以带走一份加密备份，也可以选择让两台设备通过 Google Drive 同步。

Vium 复用 Chromium 的浏览器界面、标签页管理、书签和历史服务。网页由设备上的 **Android System WebView** 渲染，因此网页兼容性也会随系统 WebView 版本变化。

| 新标签页的本地推荐 | 下载语言模型后离线翻译 | 同步与备份 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/local-recommendations.png" width="220" alt="新标签页根据本机书签和最近访问推荐网页"> | <img src="docs/screenshots/translation.png" width="220" alt="离线将法语测试页译成中文，保留指定的法语段落"> | <img src="docs/screenshots/sync-and-backup.png" width="220" alt="设置中的文件备份、恢复和可选的 Google Drive 同步"> |

## 开始使用

当前提供源码，尚未在 GitHub 发布 APK。默认构建面向 **Android 10 及以上的 ARM64 设备**，应用 ID 为 `vium.browser`。开发者可以按下方说明自行构建。

- 想**找回最近读过的网页**，可以开启「设置 → 本地个性化推荐」。新标签页会从本机书签和历史中挑选网页，你可以逐条隐藏。此功能默认关闭。
- 想**翻译网页**，在普通标签页的菜单中选择「翻译」。Vium 优先使用系统翻译服务。在 Android 11 及以上，支持的语言还可按需下载 ML Kit 模型，下载后可离线翻译。
- 想**让浏览资料留在本机**，保持同步关闭即可。使用搜索引擎、访问网站或下载翻译模型时，设备仍会连接相应服务。

## 备份、换机和同步

打开 **设置 → 同步与备份**。默认只选择书签和文件夹，浏览历史需要单独勾选。密码、Cookie、自动填充资料、打开的标签页和隐身会话都不进入存档。

| 想做什么 | 操作 |
| --- | --- |
| 离线备份或换手机 | 选择「备份到文件」，设置至少 8 位的备份密码。把文件传到新设备，选择「从文件恢复」，输入原密码并核对合并预览。 |
| 维护一份共享文件 | 选择「与已有文件同步」，通过系统文件选择器打开可读写的 Vium 存档。合并会更新该文件，建议另外保留一份备份。 |
| 通过 Google Drive 同步 | 选择「与 Google Drive 同步」，授权后核对变更。在另一台设备选择同一 Google 账号，输入相同的备份密码。 |

**请把备份密码与存档分开保管。** Vium 无法找回丢失的密码。Drive 同步需要 Google Play 服务，只请求 `drive.appdata` 权限，将加密存档放在 Vium 的应用专属目录中。它与 Chrome Sync 相互独立，无需自建同步服务器。

「自动同步」和「双向同步删除」默认都关闭。启用后，Android 决定后台任务的运行时间。删除只会传播到已同步过的条目。如果两端给同一书签改了不同的名字，自动同步会暂停。重新选择原同步目标，核对预览并确认合并后，可以保留两个版本。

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

输出位于 `out/vium/apks/Vium.apk`。自行签名的版本若要使用 Drive，同步客户端必须与应用 ID 和签名证书匹配。发布者可参考[签名与 OAuth 配置](overlay/vium/DRIVE.md)，普通用户无需创建 Google Cloud 项目。

## 测试与贡献

在已构建的 Chromium 工作树中，使用与构建产物兼容的 JDK，把 `JSON_JAR` 设为本机 `org.json` JAR 的路径。以下测试使用两个独立资料库和内存中的 Drive 接口，可离线检查加密读写、双向同步、删除与冲突处理，无需账号或模拟器。

```sh
cd "$SRC"
python3 vium/tools/test_sync.py out/vium --json-jar "$JSON_JAR"
```

仅运行 Gradle 的 HTTPS 仪器测试时，才需要执行 `python3 "$VIUM/tools/test_tls.py" "$SRC"` 为本机回环地址生成测试证书。请勿提交生成的密钥。

| 想了解的部分 | 从这里开始 |
| --- | --- |
| 页面会话与 WebView 适配 | [浏览器引擎接口](overlay/chrome/browser/engine/android) |
| 书签、历史、推荐与同步 | [本地服务](overlay/chrome/android/webview/java/src/org/chromium/chrome/browser/local) |
| 翻译、构建与测试工具 | [页面翻译](overlay/chrome/browser/language/android/java/src/org/chromium/chrome/browser/translate) · [构建工具](overlay/vium/tools) · [测试](overlay/vium/tests) |
| Chromium 原有文件的改动 | [模块补丁](patches) · [源码还原工具](tools/apply.py) · [迁移记录](overlay/vium/README.md) |

欢迎提交 [Issue](https://github.com/shiaho777/Vium/issues) 或 Pull Request。报告网页兼容性问题时，请提供 Android 版本、WebView 版本、复现步骤和预期结果。请先移除截图和日志中的个人信息。贡献代码时，将新增文件按 Chromium 目录结构放入 `overlay/`，对原有文件的修改放入 `patches/`，并说明验证方式。

## 许可

Vium 原创代码与文档采用 [Apache License 2.0](LICENSE)。Chromium 上游代码保留[原有 BSD 许可](LICENSE.chromium)，其他第三方组件遵循各自的许可。详见 [NOTICE](NOTICE)。
