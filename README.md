# Vium

Vium 是一款以本地使用为默认方式的 Android 浏览器。它沿用 Chromium 的浏览器界面、标签页和书签等应用代码，使用 Android System WebView 加载网页。用户无需注册即可使用浏览器，也可以在设置里选择加密备份或 Google Drive 同步。

[官网](https://shiaho.sbs/vium/) · [隐私政策](https://shiaho.sbs/vium/privacy/) · [同步与签名](overlay/vium/DRIVE.md) · [构建和迁移记录](overlay/vium/README.md)

## 代码在哪里

本仓库保存 Vium 新增的文件和对 Chromium 的改动。基线是 Chromium 160.0.8193.0，具体提交固定在 [CHROMIUM_REVISION](CHROMIUM_REVISION)。

| 目录 | 内容 |
| --- | --- |
| [overlay/chrome/browser/engine/android](overlay/chrome/browser/engine/android) | 页面会话、WebView 适配与 Chromium 应用层接口 |
| [overlay/chrome/android/webview](overlay/chrome/android/webview) | 本地浏览器服务、备份、同步与个性化推荐 |
| [overlay/vium](overlay/vium) | 构建参数、翻译依赖、测试和签名工具 |
| [patches](patches) | 按模块拆分的 Chromium 修改与删除记录 |
| [tools](tools) | 还原源码、校验文件和生成 Android 测试证书 |

## 还原源码

依赖 Python 3.9+ 和 Git。在 Linux 上准备好 Chromium Android 检出及该版本的构建依赖。以下命令从本仓库根目录执行，`SRC` 指向 Chromium 的 `src` 工作树。请使用与 [基线提交](https://github.com/chromium/chromium/commit/48e0e9abd1d9d5168d4f8d7fe1cf8efde008a0b5) 一致的干净检出。

```sh
SRC=/path/to/chromium/src
python3 tools/apply.py "$SRC" --check
python3 tools/apply.py "$SRC"
```

`--check` 只做预检。第二条命令在 Chromium 工作树内应用补丁并复制新增文件，不会提交或切换分支。若工作树已包含 Vium，可以直接核对文件内容。

```sh
python3 tools/apply.py "$SRC" --verify
```

## 编译 Android 应用

以下命令使用单独的 ARM64 构建目录。请在执行前确认这个目录中没有需要保留的自定义参数。

```sh
cd "$SRC"
python3 vium/translation/fetch.py
mkdir -p out/vium
cp vium/release.gn out/vium/args.gn
gn gen out/vium --root-target=//chrome/android:chrome_public_apk --root-pattern=//chrome/android:chrome_public_apk
ninja -C out/vium chrome_public_apk
```

输出为 `out/vium/apks/Vium.apk`。正式签名和 Google Drive 客户端登记见[发布者说明](overlay/vium/DRIVE.md)。独立构建的 APK 需要使用与其包名和签名匹配的 Android OAuth 客户端，普通用户无需配置 Cloud 项目。

## 测试

[本机同步测试](overlay/vium/DRIVE.md#本机回归测试)可离线运行，覆盖书签和历史双向同步、删除、冲突、授权结果与加密存档。

仅在使用 Gradle 运行 WebView 的 HTTPS 仪器测试时，需要从本仓库根目录执行以下命令。工具调用 JDK 的 `keytool`，为 `127.0.0.1` 生成一套本地测试证书。生成的密钥仅供本机测试，请勿提交。

```sh
python3 tools/test_tls.py "$SRC"
```

## 上游声明

Chromium 源码和衍生代码保留原有版权声明及[许可条款](LICENSE.chromium)。各第三方依赖适用其各自的许可条款。
