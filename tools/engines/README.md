# Vium 内核插件

Vium 的浏览器主程序和网页内核分别构建。默认 APK 使用 Android System WebView。这个目录负责生成独立的网页内核应用和商店 ZIP。用户操作见[更换浏览器内核](../../README.md#更换浏览器内核)。

## 运行方式

内核选择入口位于 Chromium 设置页。普通标签页创建时，通过 `WebViewProfileSessions` 选用系统会话或 `PluginPageSession`。插件只在进程内创建网页视图。地址栏、原生新标签页、标签管理、设置和前进后退按钮仍然在 Vium 内运行。

`EngineService` 通过 Android Messenger 接收导航指令，使用 `SurfaceControlViewHost` 交付交互式视图。每个标签页有独立的客户端 Binder。主程序和插件分别核对对方的证书，系统还会检查绑定权限。主程序不会从下载目录加载 DEX 或动态链接库。安装和卸载均由系统确认。

| 适配器 | 依赖与上游 | 设备条件 | 说明 |
| --- | --- | --- | --- |
| gecko | [Mozilla GeckoView](https://mozilla.github.io/geckoview/) 162 | Android 11+ | 使用原生查找、桌面模式和权限回调。随插件安装的扩展为当前顶层文档提供页面工具 |
| chromium | [Cefrium](https://codeberg.org/cefrium/cef-android) 0.24.0 | Android 11+ | 独立 Chromium 158，插件负责绘制、触摸与输入法 |
| servo | [Servo 0.9.0](https://github.com/servo/servo/releases/tag/v0.9.0) | Android 11+ | 实验性。由 Rust 嵌入 Servo，每个渲染进程只初始化一次，最多同时保留六个渲染进程。后台页可能重新加载 |
| webkit | [WPE WebKit 2.55.2.4](https://github.com/Igalia/wpe-android/tree/42de8086c8535c89711dd0b8fd8dab725ffc03f5) | Android 12+ | 使用 WPEView、独立脚本环境和 GStreamer 采集设备 |

四个构建均只包含 ARM64。商店展示已发布的签名目录和本机已安装的插件。能够构建的适配器不一定已通过上架测试。主程序读取服务声明的 `private_mode`、`isolated_profiles` 和 `storage_api` 来选择无痕内核、分配独立配置文件及显示网站数据管理入口。旧插件不支持清理接口时，可从 Android 应用信息中清除插件存储。

切换时旧标签页保留会话，重新恢复时依据当前内核和保存的网址重新加载。跨内核不会迁移登录、表单内容和原生历史对象。各内核可用的网页接口和媒体格式仍有差异。

## 在网页上使用工具

- 在分享面板点「打印」，可用系统打印服务或另存为 PDF。外置内核把当前页的正文、可读取的样式和图片交给系统 WebView 排版，打印不重新访问网址。站点自己的打印脚本和跨域框架不会执行。
- 在完整菜单点顶部下载图标，再从「下载内容」打开离线页。新版主程序保存的是当时的页面内容，包括脚本已经加载的文字、画布、展开状态、开放的 Shadow DOM 和可读取的同源框架。脚本、表单控件和跨域框架不会跟着运行。重新打开后可以查看和展开内容，无法继续向网站提交表单或取回新数据。
- 保存 HTTPS 页面时，先在原标签页内按网站的会话和跨域访问规则读取图片、样式和字体。对读取失败的公开资源，浏览器仍会尝试匿名下载。受保护的视频、跨域策略拒绝的资源和超出容量的内容可能无法保留。MHTML 的内联页面上限是 1,200 万个字符。保存后文章和图片可以直接在本机查看，即使网站已经退出登录，文件中也可能包含个人信息。分享前请检查内容。
- 从菜单点「翻译」。已下载的语言模型可以直接复用，缺少语言包时会尝试系统翻译，手动操作可以确认下载本地模型。翻译提示上的「撤销」可恢复原文。页面文本在设备上处理。
- 打开网站信息，选择安全连接和证书详情。插件只报告当前主文档的 TLS 数据，不额外请求网站。GeckoView 和 WPE 提供站点证书，Chromium 和 Servo 能返回连接提供的证书链。换页后清除前一页的证书。
- 网页播放器可用播放、暂停、跳转和全屏，按系统返回键退出全屏。网页声音跟随网站的声音设置。阅读文章时可从完整菜单使用朗读和迷你播放器。朗读需要已安装的离线语音。初始化或合成超时时会自动重连一次，并保留已合成的段落。
- Servo 17 及以上版本使用 AndroidX Media3 和系统解码器。普通视频通过 Servo 按需读取，取消了 128 MiB 的文件大小限制。服务器支持字节范围请求时，拖动进度条可直接读取目标位置。每个渲染进程最多同时打开四路媒体。Chromium 使用同版本的 [Cefrium 标准运行库](https://www.cefrium.com/quickstart/)，包含 H.264 和 AAC 支持。

### Servo 视频适用范围

直接用网页的播放按钮打开 MP4、HLS 或 DASH。直播清单更新时播放时间会继续前进，恢复直播时回到直播点。分片默认需要与清单同源，插件不跟随分片重定向。Servo 19 候选版允许来自 `cdndirector.dailymotion.com` 的 HTTPS 清单从 `*.dmcdn.net` 获取分片。两端限 443 端口，跨域只允许无正文的 GET 请求。许可证请求仍要求同源。

Servo 通过 Media3 播放使用同源 HTTPS 许可证服务的 DASH ClearKey 视频。Servo 18 新增了 Widevine 选项，读取媒体元素的 `data-drm-system` 和 `data-license-url`，沿用浏览器中的受保护内容权限。

Servo 18 的普通网页、站点脚本和网络请求仍在 Servo 中运行。顶层文档可以通过 MediaSource 追加分片，通过 HTTPS 下的 EME 临时会话处理 ClearKey 和 Widevine。插件使用一个隔离的 Android System WebView 处理媒体缓冲、解码及密钥会话，不在这里加载网站页面。网站仍需自行向其许可证服务取得授权。播放器的兼容性取决于系统组件、设备和网站要求。当前只支持一个活动的分片播放器，不支持持久许可证、Worker 中创建 MediaSource 或跨域框架内的媒体接口。

本地候选版也支持用系统 WebView、Chromium、GeckoView 和 WPE WebKit 在哔哩哔哩手机详情页点封面播放。保持「桌面版网站」关闭即可。仅在页面提供可用的 HTTPS 视频地址时显示播放按钮。点播放器右上角的关闭按钮可返回封面。各站点的已测范围见[手机视频实测](VALIDATION.md)。

GeckoView 12 在运行时启动时读取 Android 的手动 HTTP 代理设置，更换代理后需要重启内核进程。WPE WebKit 14 在打开新网址和重新加载时更新设置。两者均保留代理例外列表，未增加 PAC 脚本解析。

使用 Servo 18 打开 [B 站手机视频页](https://m.bilibili.com/video/BV18h411r7Z7)，在网站提供可播放视频源的页面点封面中央的播放按钮。点画面可显示控件，拖动底部进度条跳转，点右下角图标进入全屏。系统返回键可退出全屏。页面仍保留打开客户端的入口。

手机播放适配只在 `https://m.bilibili.com` 的顶层视频详情页生效。播放按钮使用页面已提供的 HTTPS 视频地址。普通视频由 Servo 和 Media3 播放。中文显示使用系统备用字体，构建脚本让 Servo 识别 Android 以语言标记的字族和字体集合中的字体序号，无需额外打包字库。

GeckoView 11 保存离线页面时，若登录跳转后脚本连接意外中断，插件会尝试重新连接并继续接收当前文档的数据。若已换页，需要重新保存。

## 新版插件的行为

下面的行为需要新版 Vium 和对应插件配合。旧插件没有这些新增接口。复测条件和结果见[外置内核实测](VALIDATION.md)。

- 网站权限沿用 Chromium 的网站设置和授权弹窗。插件只处理与当前顶层安全来源匹配的请求，之后由实际访问设备的插件申请 Android 权限。系统 WebView 仍由 Vium 申请。Cefrium 的定位使用 Android 位置服务。WPE 无法确认子框架的请求来源，有子框架时会拒绝授权。
- 选取文件时由用户在系统界面中选择，Vium 将所选文件的描述符传给插件。下载使用内核已取得的响应体，通过管道交给原有下载管理器，保留重名提示。
- 对 HTTPS 顶层页面的同源 POST 表单，GeckoView、Chromium 和 WPE 使用独立脚本环境，Servo 在 Rust 层检查 DOM 和提交动作。浏览器会检查交互时间、文档和来源。切换文档后旧结果失效。阅读模式使用 Chromium 的提取脚本和本地阅读器，原网页仍在所选插件中。
- Servo 通过 Rust 的 WebViewDelegate、网络响应和表单控件处理网站交互。网页媒体请求需要网站授权和插件的 Android 授权。收到首批实际样本后才把轨道交给页面，停止、换页或隐藏时释放设备。视频在 Servo 自己的网页里播放。当前只接入默认摄像头和麦克风，不能由此推断视频会议、远端 WebRTC 或任意媒体格式都可用。
- 16 KB 设备会拦截构建号低于 8 的 Servo 和低于 7 的 WPE。当前四个插件的 358 个原生库通过 ELF 段对齐检查，并在 16 KB 模拟器上实际加载网页。
- GeckoView 的系统授权弹窗在独立进程显示。这样弹窗关闭时，内核不会把仍然可见的网页当作后台页并静音摄像头。

## 构建和签名

在仓库根目录执行。使用 JDK 25、Android SDK 37.2、Build Tools 37.0.0 及仓库里的 Gradle 包装器。需要安装 Python 的 cryptography。先在 `EngineRegistry.CERTIFICATE` 配置插件签名证书的 SHA-256 摘要，在 `EngineService.hostCertificate()` 配置浏览器的证书摘要。两者均为证书 DER 数据的摘要，按 Base64 编码。自行构建时需要同时更新两端并重新签名。

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export TOOLS="$ANDROID_HOME/build-tools/37.0.0"
export DIST="$PWD/.vium-build-audit/engine-dist"
mkdir -p "$DIST"
overlay/vium/android/gradlew -p tools/engines -Pengine=gecko -PbuildNumber=11 assembleRelease
"$TOOLS/apksigner" sign --ks "$VIUM_ENGINE_KEYSTORE" --out "$DIST/gecko.apk" tools/engines/build/outputs/apk/release/*-unsigned.apk
```

构建其他内核时更换 `engine` 值和输出文件名。一次只构建一个内核，签名后再切换到下一个。同一内核每次更新应递增 `buildNumber`，以便 Android 和商店识别更新。

WPE WebKit 和 Servo 都需要 Android NDK 28.2.13676358、CMake 3.22.1 和 GitHub CLI。WPE 的准备脚本按指定提交获取 WPE Android 并校验两份运行库压缩包，默认写入 tools/engines/build/wpe。使用已有源码时可以把 VIUM_WPE_SRC 设为独立构建目录。准备脚本会修改该目录中的 WPEView 文件。

Servo 需要支持 Rust 2024 的编译器及 libclang。构建脚本按 Cargo.lock 解析依赖，在构建目录复制并修改上游源码，校验 SpiderMonkey 压缩包，最后对 ARM64 库进行链接和裁剪。可以设置 CARGO_TARGET_DIR 保留编译缓存。以下构建号对应本轮商店预览版，构建完一个内核应先签名并保存，再执行下一条构建命令。

```sh
python3 tools/engines/src/webkit/bootstrap.py
overlay/vium/android/gradlew -p tools/engines -Pengine=webkit -PbuildNumber=13 assembleRelease
rustup target add aarch64-linux-android
overlay/vium/android/gradlew -p tools/engines -Pengine=servo -PbuildNumber=18 assembleRelease
```

## 生成商店目录

将通过测试的插件按 `gecko.apk`、`chromium.apk` 等命名放入同一个目录。命令的内核参数决定要写入目录的项目。签名工具读取 `VIUM_ENGINE_PASSWORD` 或本机钥匙串的 `vium.engine.signing` 项。请将密钥和密码保留在仓库之外。

```sh
python3 tools/engines/distribute.py "$DIST" gecko chromium webkit servo --keystore "$VIUM_ENGINE_KEYSTORE" --tools "$TOOLS"
python3 tools/engines/verify.py "$DIST" --tools "$TOOLS"
```

只更新一个插件时，把其他三个已发布的 ZIP 按原名放入目标目录，并在生成命令里指定旧的签名索引。脚本核对签名、文件名、大小和 SHA-256 后保留其他插件的条目。完成后校验整个目录。

```sh
python3 tools/engines/distribute.py "$DIST" servo --previous-index "$OLD_DIST/index.json" --keystore "$VIUM_ENGINE_KEYSTORE" --tools "$TOOLS"
python3 tools/engines/verify.py "$DIST" --tools "$TOOLS"
```

正式下载目录只放 `index.json` 和其中列出的 ZIP。每个 ZIP 内含已签名的 `manifest.json`、独立签名的 `engine.apk`、适配器源码、许可和上游信息。索引还包含 ZIP 的长度和 SHA-256。校验工具会复查签名、包名、清单、架构、路径和版本。

镜像需要原样提供同一套文件。建议支持 HTTP Range 和正确的 Content-Range。自定义源填写 HTTPS 目录地址。本地验收还可以通过 adb reverse 将设备的 127.0.0.1 映射到开发机上的测试服务。

## 上架验收

从默认 WebView 打开一个网页，进商店搜索内核并下载安装。用可记录请求头的两个互链页面，检查用户代理、可见内容、触摸坐标、滚动、输入法、前进后退和切换标签。再从新标签页打开 HTTPS 站点。确认系统 WebView 原标签页仍可用，并能切回默认。单独测试下载暂停和继续、损坏的清单、离线 ZIP、更新、卸载和进程退出回退。若请求成功但画面没有更新，不能把该内核列入公开目录。

### 首批预览版的历史记录

[首批预览版](https://github.com/shiaho777/Vium/releases/tag/engines-v1)当时包含三个内核包和签名索引。以下记录来自 Android 15 ARM64 模拟器。新版四个插件的构建号和测试范围见[验收记录](VALIDATION.md)。

| 操作 | 实测结果 |
| --- | --- |
| 分别使用三个插件打开测试页 | 请求头分别包含 `Gecko/162.0`、`Chrome/158.0.8127.108 Cefrium/1.0` 和 `Servo/0.9.0` |
| 从 Chromium 新标签页输入网址，再在无痕标签页访问测试站点 | 普通页使用 Chromium 158，无痕页使用系统 WebView 124 |
| 下载 Chromium 时暂停，再点继续下载 | 镜像进度从 44.21 MB 继续至 46.23 MB，随后验签并安装成功。模拟器异常退出后，另一笔 Servo 下载从头开始 |
| 自定义源不可用 | 商店改用 GitHub 直连，开始接收 Servo 包 |
| 从设备存储选择 `servo-3.zip` | 可通过系统安装并实际浏览。飞行模式下复查同一文件，签名验证通过 |
| 强制停止 GeckoView 进程 | 原标签显示重试入口，新标签回到 WebView 124 |

旧版曾在 Android 16 ARM64 的 16 KB 内存页模拟器上验证了 GeckoView 的网页输入和前进后退。当时的 WPE WebKit 2.50.6 在这台设备上初始化崩溃，在 Android 15 的 4 KB 设备上出现画面与地址栏不同步。当时的 Servo AAR 限制在 4 KB 设备，测试时出现部分中文和阿拉伯文缺字。以上结果不覆盖实体设备或所有系统版本。
