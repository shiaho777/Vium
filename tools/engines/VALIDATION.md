# 内核商店与网页功能实测

## Dailymotion 与 Vimeo 再次复核（本地候选，未发布）

在 Android 16、ARM64、16 KB 内存页的 ViumTest36 中测试，保留移动端网页，未登录。使用同一测试网络。以下记录适用于本轮环境，前一轮测试中播放成功的记录不能证明在本轮环境中能稳定播放。

- 系统 WebView 133 的诊断构建连续三次打开 [Dailymotion 视频](https://www.dailymotion.com/video/x9so7uu)，均在 `cdndirector.dailymotion.com` 收到 HTTP 403。
- WPE WebKit 14 的资源回调显示，主页和播放器接口返回 200，播放清单返回 HTTP 403、`text/html` 和 `X-Error-Code: E005`。另一条[公开视频](https://www.dailymotion.com/video/x86kfx5)也在清单阶段收到 403。普通刷新得到的响应时间已更新。没有证据证明缓存是根因，也无法据此判断 E005 的含义。
- Vium 现在将强制刷新标记传给外置内核。WPE 15 使用 WebKit 的强制刷新接口，系统 WebView 使用原有的跳过缓存逻辑。主动刷新 Dailymotion 视频页时重新请求资源，不自动重试。WPE 15 无诊断构建刷新后仍显示播放错误。系统 WebView 在无诊断构建中首次打开三次均失败。使用菜单刷新，第一轮见到连续视频画面并记录到 H.264 解码，第二轮连接关闭，第三轮播放器仍报错。
- WPE 访问 [Vimeo 官方播放器](https://player.vimeo.com/video/900672598)时停在连接验证页，没有加载视频。未替换网页内核，未尝试自动完成验证。未测试 TED 和 YouTube。

另行构建的对照版在首次打开 Dailymotion 视频时也跳过缓存，系统 WebView 两次仍然报错。已撤回对照改动。仍未满足发布条件。

## 手机视频兼容性复核（本地候选，未发布）

Android 16、ARM64、16 KB 内存页，在 ViumTest36 完整浏览器里切换内核。普通标签页，未登录，保持「桌面版网站」关闭。通过系统设置的显式 HTTP 代理联网。先用诊断构建记录视频时间、帧数或连续画面，再用无诊断版主程序复核五个内核的哔哩哔哩点播。录到封面、元数据或首帧都不算播放通过。

[哔哩哔哩手机详情页](https://m.bilibili.com/video/BV18h411r7Z7) 的课程在系统 WebView、Chromium、GeckoView、WPE WebKit 和 Servo 都能从封面点播。播放器使用页面已提供的单段视频地址。未验证多段、会员内容或受保护视频。

| 内核 | [Vimeo 嵌入播放器](https://player.vimeo.com/video/900672598) | [Dailymotion 详情页](https://www.dailymotion.com/video/x9so7uu) | [Twitch 公开视频片段](https://m.twitch.tv/nasa/clip/FurrySneakyDinosaurSmoocherZ-oSx5r6lzc_Jr9AXq) |
| --- | --- | --- | --- |
| 系统 WebView 133 | 已播放 | 两次失败后复测已播放 | 已播放 |
| Chromium 15 | 已播放 | 已播放 | 已播放 |
| GeckoView 12 | 已播放 | 已播放 | 点左下角播放键后已播放 |
| WPE WebKit 14 | 站点要求验证连接 | 点播报错 | 已播放 |
| Servo 19 | 已播放 | 已播放 | 已播放 |

[Vimeo 详情页](https://vimeo.com/900672598) 出现真人验证。嵌入播放器的结果仅适用于所测链接。[TED 演讲页](https://www.ted.com/talks/sir_ken_robinson_do_schools_kill_creativity) 在系统 WebView、Chromium 和 GeckoView 返回 403，明确拒绝自动化访问，未继续测试其余内核。按要求跳过 YouTube。本表不涵盖直播或付费内容。

WPE 的 Dailymotion 资源回调记录到页面和播放器接口返回 200，`cdndirector.dailymotion.com` 返回 403，随后页面提示播放错误。仅据此无法确定服务器拒绝的具体原因。系统 WebView 的偶发错误未采集到相同证据。

Servo 18 在 Dailymotion 停在封面。调用网站加载的播放器接口时先后报告缺少 `IntersectionObserver` 和 `Element.animate`。启用 Servo 的两项原生实现后，网站自行创建播放器，但 Media3 拒绝了跨域分片。Servo 19 允许来自 `cdndirector.dailymotion.com` 的 HTTPS 清单向 `*.dmcdn.net` 发出不带正文的 HTTPS GET 请求，双方均限 443 端口。其余来源、重定向和许可证请求仍执行原有检查。复测看到连续画面、字幕变化和 H.264、AAC 解码器启动。

候选索引和四个 ZIP 均已在本地校验。358 个原生库通过 16 KB 对齐检查。四个 ZIP 中的 APK 与模拟器安装文件逐一匹配。因站点验证未全部完成，没有更新公开索引。

## Servo 18 手机版播放与 GeckoView 11 离线保存

在 Android 16、ARM64、16 KB 内存页的 ViumTest36 模拟器上运行完整浏览器。分别核对主程序和四个签名插件，安装文件与本地 APK 的 SHA-256 一致。四个 ZIP 的签名、索引和 358 个原生库的对齐检查通过。

### 哔哩哔哩手机版

使用 Servo 18，未登录，保持「桌面版网站」关闭，打开[《动手学深度学习》手机详情页](https://m.bilibili.com/video/BV18h411r7Z7)。中文标题与播放按钮正常显示。小封面点播后在 00:09 暂停，进入全屏，从进度条左端拖到 1:29:56，画面切换到对应课程内容。恢复播放后到 1:30:05，按系统返回键回到手机详情页时进度为 1:30:10。大封面也能直接点播，计时从 00:01 前进到 00:08，验证了静音切换和关闭后恢复封面。

手机站的两种封面均使用站点已提供的视频源。Android 记录了 H.264 和 AAC 解码器。测试机没有开启音频输出，未测扬声器听感。测试范围仅覆盖普通公开视频，会员、地区限制和其他网站的可用性取决于站点和设备。YouTube 未纳入本轮。

### GeckoView 断连与恢复

旧版页面脚本的通信连接中断后会丢弃等待中的请求。保存时拿不到页面快照，文件下载随之失败。此前的偶发失败没有记录连接状态，无法事后确认当时的触发条件。本次在同一登录页面用诊断构建主动断开连接，验证了以下路径。

| 断开位置 | 实际结果 |
| --- | --- |
| 旧逻辑，读取快照前 | 完整浏览器显示下载失败，服务器没有收到保存阶段的资源请求 |
| 新逻辑，读取快照前 | 70 毫秒后重新连接，完成保存，撤下站点端口转发后能打开 |
| 新逻辑，最后一块回复送达前 | 53 毫秒后补回同一个请求的 15,672 个字符，保存和离线打开均通过 |

正式插件最多保留 32 个等待中的请求，每个请求最多等待 4.5 秒。重连只接受当前会话顶层文档和当前地址的回复。页面缓存未确认的结果，同一请求重发时无需重新执行脚本。换页后旧请求失效。移除故障注入并签名后，分别验证首次登录、结束内核进程后再次登录。两次都能保存并从「下载内容」打开。

### 媒体与已登录页面

普通网页和脚本在 Servo 中运行。MSE、临时 EME 会话和分片视频解码由独立的系统 WebView 处理。Widevine 示例只验证相应设备与测试许可证，不能代表商业视频网站的认证或清晰度。

| 场景 | 观察到的结果 |
| --- | --- |
| dash.js 5.3.0 | 未修改的播放器分别读取明文和 ClearKey 的静态 DASH 清单。两次均读取 8 段，播完 16 秒、240 帧。加密场景使用播放器的 clearkeys 测试配置，另用网页 EME 单独验证许可证请求和拒绝 |
| 网页 MSE 与 EME | 明文分片和请求 ClearKey 许可证的加密分片均播放至 16.00 秒、240 帧。拒绝测试返回 HTTP 403，临时会话关闭，零秒、零帧 |
| Widevine | 通过网页 EME 访问 Shaka Player 示例所用的测试许可证服务。返回 HTTP 200，密钥状态为 usable，192 × 144 的 Angel One 视频轨播放到 60.00 秒、1500 帧。该结果仅覆盖网页 EME 路径 |
| 四个外置内核 | Servo、GeckoView、Chromium 和 WPE WebKit 均通过测试表单登录，打开动态文章并保存。撤销两个服务端口转发后，从下载内容打开 MHTML。动态正文、开放的 Shadow DOM、同源框架、展开内容、图片、跨端口样式和字体均已保存。未检出测试密码、会话标记或可执行脚本 |

离线验证的两个测试端口在重开前均已撤下。无会话请求文章及五种私有资源均返回 403。离线页保留保存时已加载的内容，跨源私有资源需原站允许带凭据的 CORS 读取。离线时无法继续运行网页应用或维持登录会话。

| 文件 | SHA-256 |
| --- | --- |
| 本地主 APK | `eb2dbd94c4b3ac65e3f21419d4e88667be8ffec63a3602a110e1f0a6bfd28bfc` |
| GeckoView 插件 APK | `125dc2387d5a13a33bff36d4088058e91e461e81b68ebd82b1a0e51fb5454f53` |
| Servo 插件 APK | `8c99828935fb5119ba818a7dde874edb90a72d029d0136f97dfc6eaf6957dbae` |
| gecko-11.zip | `f5ac0623ce68968e4fe545240b424694d156bdc5fae6cc29d253eef1ca8790be` |
| servo-18.zip | `3ce76a062e425cff222776d4492703e1c3114432fceb97f67f1a6a145cec848e` |
| index.json | `37be19c7ac62bb01c5e65f9266c04b84067860df24dd30773b11dea5fd43e4da` |

### 发布复核

从 [GitHub 内核预览发布页](https://github.com/shiaho777/Vium/releases/tag/engines-v1) 和内置加速镜像分别下载两个新 ZIP 和签名索引，与本地实测文件逐字节比对，六次均一致。旧版 ZIP 保持原样。浏览器主 APK 仅在本地交付。

## 流媒体、跨域离线页和朗读恢复（Servo 17）

在 Android 16、ARM64、16 KB 内存页的 ViumTest36 模拟器上使用完整浏览器。通过设置切换插件，打开普通标签页访问本地 HTTPS 站点。最后一轮使用同一份主 APK，核对设备上的主程序和四个插件，五份 SHA-256 都与签名文件一致。四个 ZIP 的签名、目录和 358 个原生库的对齐检查通过。

| 场景 | 最后一轮的实际结果 |
| --- | --- |
| Servo 大文件 | 160,993,514 字节的 MP4 在前三个 1 MiB 请求后起播。跳到 4262.48 秒时从第 151,432,811 字节重新取流，继续播放后在 4264.80 秒暂停。首帧、播放、跳转和暂停共取五张不同的彩色画面，未见绿帧 |
| Servo 顺序读取 | 服务器忽略 Range 时，播放开始后服务器才结束传输，共发送 8,847,360 字节。网页进度走到 5.71 秒 |
| Servo HLS 直播 | 清单每秒更新，保留最近六段。共请求清单 22 次，读取 21 个不同的分片。网页报告时长为 Infinity，进度从 0.07 秒推进到 14.56 秒，没有倒退。三次取样画面均有变化 |
| Servo DASH ClearKey | 自制的 16 秒视频从首帧开始加密。授权后收到受保护视频首帧回调，Android 安全显示层记录了 123 个不同的有效呈现时间，网页在 16.00 秒报告结束并暂停。返回 HTTP 403 后网页在零秒报错，没有进入播放或收到受保护视频首帧回调 |
| WPE WebKit 朗读 | 测试语音服务的初始化和首次合成分别延迟 11 秒和 13.2 秒。Vium 在约 8 秒和 10 秒时重连，原文章恢复朗读，无需重开。卸载测试服务、恢复系统设置后，Google 英语语音服务收到文章合成请求。两次均在原页面操作暂停、继续和关闭 |

跨域离线保存分别使用 Servo 17、GeckoView 10、Chromium 15 和 WPE WebKit 13。文章来自 8811 端口，资源来自 8812 端口。每次保存后撤销两个端口的转发，从「下载内容」打开 MHTML。四份存档均保留了正文图片、CSS 背景图、嵌套导入的样式表和字体。逐份核对图片像素、重开后的画面颜色和字体字节。存档中未检出原外部资源地址、脚本、输入框或测试密码。

以上覆盖可公开获取的静态资源和自有测试媒体。加密测试使用同源 HTTPS 许可证服务和 Android MediaDrm，受保护区域在截图中为黑色。未验证 Widevine、通用 EME、商业站点、实体设备或扬声器听感。超时测试服务只生成静音数据。测试机的崩溃日志中有系统无线电和蓝牙服务记录，未见 Vium 或插件崩溃。

### 本次发布复核

[内核商店](https://github.com/shiaho777/Vium/releases/tag/engines-v1)更新了 Servo 17 和签名目录。其余三个 ZIP 沿用已发布文件。分别从 GitHub 和 v6.gh-proxy.org 下载新的 ZIP、索引，与测试文件逐字节比较，结果一致。浏览器主程序仅在本地交付。

| 文件 | SHA-256 |
| --- | --- |
| Vium-engines-preview.apk | `92edbd699fb4951e5f74fe04b92475d39acd76303b8421376d125530c9307cb7` |
| servo-17.zip | `86f32d6e3f25afd510f5d8ceb5be9bb44707fd372232a8401b56964c032219ef` |
| index.json | `46f6d5a2b105ea7ceb20ff1230c2d42fab1a1fa7761a6258361898f503742b51` |

## 之前的页面工具与媒体播放记录（Servo 16）

在 Android 16 的 ARM64 模拟器上验证，内存页大小 16384 字节。使用系统 WebView 133.0.6943.137 和下表所列的签名插件，在完整浏览器里切换默认内核、结束进程并新建普通标签页。测试站点记录文章、法语页、视频和朗读页面的 User-Agent。浏览器分阶段构建，修复归档标签恢复和提示条遮挡后，重新检查了受影响的交互。

| 内核 | 构建号 | PDF 文本字符数 | 进入与退出全屏的播放位置 |
| --- | --- | ---: | --- |
| 系统 WebView | 系统组件 | 2123 | 6.3 秒 → 8.4 秒 |
| GeckoView 162 | 10 | 2103 | 6.5 秒 → 8.8 秒 |
| Chromium 158 · Cefrium 0.24.0 | 15 | 2109 | 6.2 秒 → 8.5 秒 |
| WPE WebKit 2.55.2.4 | 13 | 2105 | 6.5 秒 → 8.6 秒 |
| Servo 0.9.0 | 16 | 2103 | 6.4 秒 → 8.6 秒 |

- 打印使用系统面板的「另存为 PDF」。五份文件都含页面动态标题、正文首尾、画布图像，均未检出测试密码明文。系统 WebView 打印保留了掩码。
- 每次从完整菜单下载文章后，撤销测试站点的端口转发，从「下载内容」打开离线页，检查画布和末行。解析五份 MHTML，核对原网址、嵌入图片和末行，检查没有脚本、输入框和测试密码。
- 菜单翻译法语文章，确认多个段落变成英文，再点「撤销」恢复原文。首次使用的语言模型在系统 WebView 流程下载。
- 从网站信息进入安全连接、证书详情。五个内核均显示测试站点 127.0.0.1 的证书，签发者为 Vium Emulator Test CA，核对有效期及 SHA-256 指纹。此处验证的是本次连接的证书。
- 在网页播放 H.264 和 AAC 文件，暂停后跳转至第 5 秒，继续播放，进入全屏并按返回键。服务器记录了视频尺寸、播放位置和全屏事件。退出后网页恢复显示，视频继续播放。
- 从完整菜单朗读文章，检查系统语音合成日志、播放状态以及迷你播放器的暂停、继续和关闭。WPE 有一次系统语音服务初始化超时，重开页面后成功。另一次开启飞行模式并关闭 Wi-Fi 和移动数据，确认没有默认网络后，用本地 HTTPS 文章再次验证 WPE 朗读和播放器操作。
- 在 WPE 的标签菜单将网站静音，新标签显示取消静音。切换到 GeckoView 后测试页收到静音事件，取消静音后收到恢复事件。
- 保存的部分归档标签缺少完整状态时，旧版冷启动会崩溃。保留原测试数据，改用按网址恢复后，可以继续打开页面和切换内核。只有网址的记录无法恢复原有导航历史。

四个 ZIP 的签名、索引、APK 和原生库对齐已经过检查，设备上五个 APK 与本地签名文件的 SHA-256 一致。本次页面工具使用测试网页和系统打印服务，未测试实体打印机、扬声器听感、其他硬件、DRM 和直播。静态快照的内容限制见[网页工具说明](README.md#在网页上使用工具)。

四个签名 ZIP 和索引已发布到 [Vium 内核商店预览版](https://github.com/shiaho777/Vium/releases/tag/engines-v1)。GitHub 上的文件大小与 SHA-256 符合本地记录。从 v6.gh-proxy.org 下载的四个完整 ZIP 和索引均与本地文件逐字节一致。浏览器的商店页面显示四个插件已安装。本轮使用 ADB 安装已签名的测试包，没有从商店逐个卸载再安装。

## 前一版插件的验证记录

前一轮在两台 ARM64 模拟器上运行完整的 Vium 浏览器。Android 15 使用 4 KB 内存页，Android 16 使用 16 KB 内存页。使用 `adb shell getconf PAGE_SIZE` 核对，分别得到 4096 和 16384。测试站点记录每次访问的 User-Agent，确认普通标签页使用了指定的插件。

### 前一版构建

| 内核 | 插件构建号 | 已检查的原生库 | 对应的签名包 |
| --- | ---: | ---: | --- |
| GeckoView 162 | 9 | 15 | gecko-9.zip |
| Chromium 158，Cefrium Libre 0.24.0 | 11 | 1 | chromium-11.zip |
| WPE WebKit 2.55.2.4 | 12 | 340 | webkit-12.zip |
| Servo 0.9.0 | 13 | 2 | servo-13.zip |

对四个 ZIP 检查签名、清单、包名、版本、文件摘要和 ARM64 ELF 加载段的 16 KB 对齐。两台设备上，四个插件和 Vium 的安装文件与签名构建逐一比对 SHA-256。Vium 主程序 SHA-256 为 `a320eb28b95f5fd69f9444d84152f78aa8a245bbdcb1ae1226aad5a6b247fd3a`。主程序完成 `chrome_public_apk` 构建，`python3 tools/apply.py src --verify` 核对了 43 个补丁、1620 个上游文件和 589 个 Vium 文件。

### 公开目录复核

[内核商店预览版](https://github.com/shiaho777/Vium/releases/tag/engines-v1)保留旧 ZIP，签名索引仅列出上表的四个版本。GitHub 返回的四个 ZIP 长度和 SHA-256 与本地匹配。GitHub 回读、加速镜像和本地签名索引逐字节一致，索引的 SHA-256 为 `c8c66ebeaf75206ad94ddde7a7988c0df94f8933c1b090a2611bbe3efaae67b1`。

发布后，在临时 Android 15 模拟器卸载 Servo，选择「加速镜像」。商店从 v6.gh-proxy.org 下载 42.24 MB 的 Servo 13，通过验签并经系统确认安装。设备 APK 摘要与发布前匹配。设为默认后结束浏览器进程，新建普通标签页，服务器记录到 Servo/0.9.0，页面从 First 进入 Second 并返回 First。其他三个插件的公开 ZIP 通过 GitHub 摘要复核，未从镜像逐一重新安装。

### 自动填充

使用测试专用的 HTTPS 站点、合成账号、地址和测试卡。在系统 WebView 和四种插件中手动录入账号密码，提交、保存，结束浏览器进程后重新打开，点选已保存的账号并提交。地址从 Servo 页面提交，经原生地址编辑器保存。测试卡从 Vium 的付款方式设置添加。

在 16 KB 模拟器上逐项重启浏览器，使用系统 WebView 和四种插件分别访问登录、地址和付款表单，15 组提交均通过。登录取用系统 WebView 保存的记录，地址取用 Servo 保存的记录。服务器校验账号和密码、地址的七个字段，以及持卡人、卡号和有效期。五种内核都在开启付款前验证后使用系统 PIN 确认。WPE 还检查了取消验证后表单保持为空，再次点选并验证后提交成功。没有发起支付。

在 Servo 中，弹出账号选择面板后用脚本替换密码框，再确认填充，替换后的输入框仍为空。另在隔离环境中检查表单脚本，跨来源表单和已切换文档的请求均被拒绝。

### 权限、文件与页面

- 音视频测试分别请求摄像头、麦克风，再同时请求两者。四种插件的网页均收到未静音的活动轨道，视频元素有可见尺寸且播放时间向前推进。调用 stop 后同时采集的两条轨道均进入 ended。模拟器画面为 640 × 480 或 480 × 640。
- GeckoView 首次授权时曾因权限窗口触发进程暂停导致视频静音。改用独立授权进程后，两次撤销系统权限再测试，立即授权和等待约 12 秒后授权均能采集并停止。
- WPE 在两台设备均能启动，前进到第二页、返回后标题、画面和地址相符。融合定位未返回时，WPE 12 使用系统提供的其他位置来源，网页收到坐标后系统移除了三项监听。
- Servo 通过 Rust 嵌入层接入原生文件选择、附件响应、定位、对话框、页面脚本、表单和本地采集。在 4 KB 设备测试选择文本文件、阅读到第 500 段并返回，在 16 KB 设备检查视频帧和麦克风采样。
- 文件测试使用 950,018 字节的合成内容。四种插件均在 Android 文件选择器选中测试文件，服务器逐字节核对。下载和重名另存所得的 SHA-256 均为 `61f0521a83faa8e0547c758a46e998a6102ffc1728600b499674fe15934da8c4`。
- 在 4 KB 模拟器从商店的自定义源实际下载、验签和安装插件。卸载 WPE 后从商店全新安装构建 12，重新授权并同时采集音视频，复测文件收发、定位和安装摘要。通过系统选择器导入 Servo 13 ZIP 并确认覆盖安装，检查插件重连、默认选择和页面返回。安装和授权仍需用户确认。

### 范围与限制

保存流程、文件和工具在开发过程中分阶段验证，最终包重点复测自动填充、设备权限、网页访问和安装摘要。早期版本的查找、阅读模式和其他回归记录不能代替所有版本上的全功能测试。

当时覆盖普通标签页、顶层安全来源和同源 POST 表单。无痕与独立配置仍走系统 WebView。未验证实体设备、生物识别传感器、跨域或多步登录、远程 WebRTC 通话和长时间录制。Servo 的本地采集仅接入默认摄像头和麦克风。

## 本地复测

### 复测页面工具

使用有可用语音服务的英文系统。准备只在测试设备信任的本地 HTTPS 证书，服务器证书需包含 IP 地址 127.0.0.1。将证书和密钥以 `server.crt`、`server.key` 放在仓库外的目录中。以下命令使用 FFmpeg 创建测试画面和单频提示音。把 `TLS_DIR` 设为证书目录，`ANDROID_SERIAL` 设为测试设备。

```sh
work=$(mktemp -d)
ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=320x180:rate=15 -f lavfi -i sine=frequency=440 -t 16 -c:v libx264 -pix_fmt yuv420p -profile:v baseline -g 15 -movflags faststart -c:a aac "$work/clip.mp4"
python3 -B tools/engines/test_tools.py --port 8792 --tls "$TLS_DIR" --video "$work/clip.mp4" > "$work/actions.log" 2>&1 &
server_pid=$!
adb reverse tcp:8792 tcp:8792
```

在设置中切换内核，每个内核使用不同的英文标识。以 `ServoTest` 为例，下面的路径均相对于 `https://127.0.0.1:8792`。

1. 打开 `/read/ServoTest`，从网站信息查看证书的主题、签发者、有效期和 SHA-256 指纹。用分享面板的「打印」另存为 PDF，再从完整菜单顶部下载页面。
2. 执行 `adb reverse --remove tcp:8792`，从「下载内容」打开离线页。检查绿色画布和文末的 Last line ServoTest，之后恢复 `adb reverse tcp:8792 tcp:8792`。
3. 打开 `/french/ServoTest`，在菜单中点「翻译」。检查多段英文译文，点提示中的「撤销」确认法语原文恢复。
4. 打开 `/media/ServoTest`，依次点 Play、Pause、Seek、Play、Full，每步留出时间检查画面和进度。按系统返回键确认退出全屏后仍然播放。
5. 打开 `/listen/ServoTest`，在菜单中选择朗读。等到语音合成开始后暂停、继续、关闭迷你播放器。

将下载的两个文件复制到 `$work`。安装 PyMuPDF 后可核验媒体事件顺序、打印正文、离线文档、图片和密码测试值。内核参数为 `webview`、`gecko`、`chromium`、`webkit` 或 `servo`。证书详情、译文、断开站点后的显示效果和朗读需要在设备上另外核对。

```sh
python3 -B tools/engines/check_tools.py servo ServoTest --log "$work/actions.log" --pdf "$work/Vium ServoTest.pdf" --archive "$work/Vium ServoTest.mht"
adb reverse --remove tcp:8792
kill "$server_pid"
```

### 复测流媒体与跨域存档

使用上一节生成的 16 秒视频和受测试机信任的本地 HTTPS 证书。需要 FFmpeg、Shaka Packager 和 Python Pillow。测试服务器只监听主机回环地址，使用本次生成的临时密钥给自有样片加密。请勿分发测试目录中的密钥或证书。

```sh
mkdir -p "$work/streams"
adb pull /system/fonts/Roboto-Regular.ttf "$work/streams/sample.ttf"
python3 -B tools/engines/test_streams.py --dir "$work/streams" --tls "$TLS_DIR" --prepare "$work/clip.mp4" > "$work/streams.log" 2>&1 &
streams_pid=$!
adb reverse tcp:8811 tcp:8811
adb reverse tcp:8812 tcp:8812
```

在 Vium 中使用 Servo 打开 `https://127.0.0.1:8811/large`，点 Play、Seek、Pause。检查网络日志中起播前的字节范围和拖动后的新偏移。另在 `/sequential` 检查服务器忽略 Range 的情况。打开 `/live` 后播放至少 15 秒，观察直播清单和分片滚动。打开 `/drm` 播到结束，再用 `/reject` 测试许可证拒绝。两次都应新建标签。保护层不允许截图读取画面，可通过 `ViumMedia` 首帧日志、系统显示层的呈现时间和网页事件检查播放状态。

将单次播放对应的服务器日志保存成 `模式.http`，把该次 Servo 渲染进程的 logcat 保存成同名 `.log`。清晰视频截图应包含测试画面和时间标签。示例命令如下。

```sh
python3 -B tools/engines/check_streams.py --mode large --log "$work/large.http" --frames "$work/first.png" "$work/playing.png" "$work/after-seek.png"
python3 -B tools/engines/check_streams.py --mode live --log "$work/live.http" --frames "$work/live-start.png" "$work/live-later.png"
python3 -B tools/engines/check_streams.py --mode drm --log "$work/drm.http"
python3 -B tools/engines/check_streams.py --mode reject --log "$work/reject.http"
```

切换外置内核后分别打开 `/article/名称`，每次使用不重复的英文名称。从完整菜单顶部保存，撤掉两个端口转发，再从下载内容打开，截图并导出 MHTML。检查标题、正文、来自另一个端口的两张图片、样式表的嵌套导入和字体，确认没有表单测试值。下一次测试前恢复两个转发。

```sh
adb reverse --remove tcp:8811
adb reverse --remove tcp:8812
python3 -B tools/engines/check_streams.py --archive "$work/名称.mht" --assets "$work/streams" --offline "$work/offline.png"
kill "$streams_pid"
```

### 复测手机播放与离线保存

选择 Servo 18 后新建普通标签页，保持「桌面版网站」关闭，打开 [B 站手机详情页](https://m.bilibili.com/video/BV18h411r7Z7)。点封面中央的播放键，确认计时向前走且出现不同视频帧。点画面调出控件，暂停、进入全屏，从进度条左端拖到远处，检查暂停和画面。再点播放，按返回键，确认地址仍在手机站且播放进度延续。若网站显示「打开 App」，请先关闭提示。网站需要向当前用户提供可播放的媒体。

在 GeckoView 中，先用下方的登录页面保存一次，再结束内核进程，重新打开新标签页登录并保存。页面脚本的单独测试覆盖重连、同一请求重发、旧连接、不同文档和页面隐藏后恢复。实际存档仍需在浏览器中核对。

```sh
node tools/engines/check_gecko_port.mjs
```

### 复测登录存档及媒体接口

本节要用上节的测试服务器和本次生成的明文、加密分片。如已停止服务器，请重新启动并恢复两个端口转发。打开 `/login/名称`，点 Sign in 提交测试表单。服务器在成功后设置仅 HTTPS 传输的 HttpOnly 会话。确认文章出现 Loaded after login、Shadow panel、Private frame、Expanded entry。保存文件，撤销测试端口的转发后从「下载内容」重开，并用上节的存档校验命令检查资源及敏感字段。测试站把静态资源放在另一个端口，明确允许原站携带凭据读取。无会话时私有资源返回 403。

分别打开 `/mse`、`/eme` 和 `/deny-keys`，检查追加分片、许可证消息、正常播完和拒绝许可证。Widevine 使用 Shaka Player 官方示例 Angel One 的 Widevine 版本，取其清单中 192 × 144 的 H.264 视频轨，文件名为 `wv-test.mp4`，只放在本地测试目录。打开 `/widevine` 时设备需要能连接系统配置服务和示例的许可证服务。将各次服务器请求记录分别保存为以场景命名的 .http 文件。

```sh
for mode in mse eme deny-keys widevine; do
    python3 -B tools/engines/check_streams.py --mode "$mode" --log "$work/$mode.http"
done
```

用上节生成的测试素材和证书，另起一个只监听本机的站点。将 `DASH_JS` 设为 dash.js 5.3.0 发行包的 `dist/modern/umd/dash.all.min.js`。测试密钥仅用于本地生成的加密片段。

```sh
adb reverse tcp:8813 tcp:8813
python3 -B tools/engines/test_player.py --dir "$work/streams" --tls "$TLS_DIR" --script "$DASH_JS" > "$work/player.log" &
player_pid=$!
```

分别访问 `https://127.0.0.1:8813/plain` 和 `https://127.0.0.1:8813/keys`，等每段视频结束后再打开下一页。把每次访问对应的日志分别保存为 `plain.dash` 和 `keys.dash` 后运行校验。

```sh
for mode in plain keys; do
    python3 -B tools/engines/check_streams.py --mode "dash-$mode" --log "$work/$mode.dash"
done
kill "$player_pid"
adb reverse --remove tcp:8813
```

这些页面验证浏览器接口和解码流程，实际视频站点需另行验证。测试包、设备标识、媒体样片、密钥和调试日志均不放入公开的内核 ZIP。

### 复测 WPE 朗读超时

在专用测试机上使用 `sh tools/engines/tts_probe/build.sh "$work"` 生成测试语音服务。构建脚本使用本机 Android 调试密钥。记录原有语音引擎，安装 `probe.apk` 后将 `org.vium.stalltts` 设为测试机默认语音服务。重新启动 Vium，使用 WPE 打开英文文章。通过 `adb logcat -s TextToSpeech SpeechProbe` 查看是否重新连接。初次初始化会等待 11 秒，首次合成会等待 13.2 秒。播放器出现后依次暂停、继续和关闭，确认不需要重新打开网页。这个服务输出静音测试数据。测试结束后恢复原有语音服务并卸载测试包，再用已安装的英语离线语音检查真实文章的合成和播放。

### 复测文件和网站权限

在仓库根目录运行。将 ANDROID_SERIAL 设为专用测试设备的序列号。示例只在本地回环地址监听，网页收到的文件不会写入服务端磁盘。

```sh
fixture_dir=$(mktemp -d)
python3 tools/engines/test_pages.py --port 8767 --fixture "$fixture_dir/fixture-upload.txt" &
server_pid=$!
adb reverse tcp:8767 tcp:8767
adb push "$fixture_dir/fixture-upload.txt" /sdcard/Download/
adb shell am start -a android.intent.action.VIEW -d http://127.0.0.1:8767/one -p vium.browser --ez create_new_tab true
```

1. 每次更换默认内核后新建普通标签页，核对测试服务器输出的 User-Agent。分别点按 Next page 和浏览器返回按钮。第二页应为橙色并显示 Second，第一页应为蓝色并显示 First。
2. 上传测试文件，检查页面显示 upload ok。下载两次，确认重名提示和两个文件的摘要。用 `adb shell 'sha256sum /sdcard/Download/viumpage*.txt'` 核对。
3. 分别试用 Location、Camera、Microphone 和 Dialog。定位授权后可在模拟器执行 `adb emu geo fix 116.39 39.91`。在 /both 点 Start camera and microphone，依次通过网站和 Android 授权，确认画面可见、结果包含宽高和 stopped。重新请求并拒绝授权，检查网页能否收到拒绝结果。
4. 在 /article 点击 Alert。打开 /long，选择完整菜单中的显示阅读模式，检查末段和返回行为。关闭测试标签页后用 `adb logcat -b crash -d` 检查崩溃记录。
5. 结束后运行 `adb reverse --remove tcp:8767` 和 `kill "$server_pid"`。自动填充需要独立的有效 HTTPS 测试页，本地 HTTP 页面不能用于验证账号或密码。

### 在 Android 上验证保存和回填

专用模拟器需信任测试站点的证书。将只用于测试的证书和私钥放在本机目录，命名为 server.crt 和 server.key，证书的使用者备用名称应包括 IP 地址 127.0.0.1。不要将私钥或个人资料放入仓库。

```sh
adb reverse tcp:8772 tcp:8772
python3 tools/engines/test_login.py --tls "$TLS_DIR" --port 8772
```

1. 在普通标签页打开 `https://127.0.0.1:8772/login`，输入 test_login.py 里的合成账号和密码。提交后在浏览器提示中保存。结束 Vium 进程，重新打开同一地址，点密码框，选择保存的账号再提交。页面应显示 Accepted，服务器应记录 `/accepted matched`。
2. 在同一来源的 /contact 按脚本中的七项测试数据填表并保存。在付款方式设置中添加同一脚本里的测试卡。每次换内核后重新打开 /contact 和 /payment，点选建议并提交，分别检查 `/contact matched` 和 `/payment matched`。
3. 在专用模拟器设置屏幕锁，并在付款设置中开启身份验证。选择测试卡，在系统验证界面先取消，确认没有写入，再次点选并验证后提交。复测完毕后停止测试服务器并运行 `adb reverse --remove tcp:8772`。

### 单独验证表单脚本

使用 Playwright CLI 运行以下命令。脚本从当前 Java 源文件中提取表单逻辑，在隔离的执行环境中运行。测试浏览器拦截页面请求并在内存里提供测试表单。

```sh
npx --yes --package @playwright/cli playwright-cli -s=vium-forms open about:blank
npx --yes --package @playwright/cli playwright-cli -s=vium-forms run-code "$(python3 tools/engines/test_forms.py)"
npx --yes --package @playwright/cli playwright-cli -s=vium-forms close
```
