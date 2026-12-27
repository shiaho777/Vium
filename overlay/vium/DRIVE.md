# Vium 签名与可选的 Google Drive 同步

Vium 默认使用本地资料。用户可以离线浏览本机资料、备份和恢复，无需注册。只有在设置中选择 Google Drive 同步才会请求 Google 授权。浏览器没有 Vium 账号服务器。

## 发布者首次配置

1. 用 [Google Cloud](https://console.cloud.google.com/) 选择项目，在该项目启用 [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com)。
2. 在 [Google Auth Platform](https://console.cloud.google.com/auth/branding) 填写应用信息和支持邮箱。面向个人账号时选择[外部受众](https://console.cloud.google.com/auth/audience)，测试阶段将验证账号加入测试用户。
3. 在[数据访问权限](https://console.cloud.google.com/auth/scopes)中只添加 `https://www.googleapis.com/auth/drive.appdata`。Vium 通过 [appDataFolder](https://developers.google.com/workspace/drive/api/guides/appdata) 读写加密文件。它不会读取 Google Chrome 的同步数据库。
4. 在[客户端](https://console.cloud.google.com/auth/clients)创建 Android OAuth 客户端，填写应用 ID `vium.browser` 和实际安装 APK 的签名证书 SHA-1。使用 Play 应用签名时，还要在同一项目为 Play 分发证书登记客户端。请勿使用 Chromium 公开调试证书登记正式客户端。
5. 用测试账号完成下方验收。向普通用户开放前，在受众页面发布到正式环境，并按控制台要求完成验证。用户安装已登记证书签名的应用即可，无需创建 Cloud 项目。应用使用 Google Play 服务的 [AuthorizationClient](https://developer.android.com/identity/authorization)，无需内置 Web 客户端密钥、服务账号或服务器。

## 构建和签名

使用 [构建步骤](README.md#android-application-build) 和 `vium/release.gn` 构建。保留独立的签名输出，避免发布构建目录中的开发签名包。

```sh
python3 vium/tools/sign_apk.py out/vium/apks/Vium.apk Vium.apk \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" \
  --keystore "$VIUM_KEYSTORE" --alias vium
```

脚本会校验包名、签名和 16 KiB 对齐，并打印证书指纹。使用同一密码保护密钥和密钥库。配置了本机钥匙串的 macOS 发布环境可以省略最后一行，脚本读取 `~/Library/Application Support/Vium/signing/vium.browser.p12` 及钥匙串服务 `vium.browser.signing` 下的 `vium.browser` 条目。将密钥库与密码分别安全备份，避免丢失后无法更新安装包。不要把它们放进版本库。

旧测试包 `org.chromium.chrome` 与新包使用各自的 Android 数据目录。保留旧包，先导出加密备份，再在新包恢复书签和所选历史。标签页、密码、Cookie 等不会随备份迁移。

## 本机回归测试

在 Chromium 的 `src` 目录运行。第一个参数指向已有的 Chromium 构建输出，`JSON_JAR` 指向本机的 `org.json` JAR。使用与构建产物兼容的 JDK。传入 `--android-jar` 时，脚本还会用 Android SDK 和 Chromium 依赖编译 Vium 的本地服务代码。

```sh
python3 vium/tools/test_sync.py out/vium --json-jar "$JSON_JAR" \
  --android-jar "$ANDROID_HOME/platforms/android-36/android.jar"
```

测试使用两个独立资料库和内存中的 Drive 接口，调用实际的加密、合并和网络请求代码。覆盖授权返回值、双向增删、同一网址的多次访问、关闭删除同步、并发编辑和过期写入。无需登录或启动模拟器，不会读取用户的 Google 账号或改动 Drive 文件。Google 的授权页面和设备系统调度需要另行验收。

## 设备验收

1. 首次安装并离线启动，检查首页、书签和历史。选择设置中的同步与备份，确认自动同步和删除同步默认关闭。
2. 在装有 Google Play 服务的设备上选择 Google Drive，同意授权。设置加密密码、选择资料范围、勾选自动同步并确认预览。另一个安装相同签名版本的设备使用同一账号和密码，检查书签与所选历史。
3. 在一端做变更，退出到桌面，让 Android 回收浏览器进程。后台任务必须在无交互下完成或安全暂停。Android 可以推迟 15 分钟周期任务。系统强行停止后需要重新打开应用。以下命令可缩短调度等待时间，先等上次成功同步超过一分钟。

```sh
adb shell am kill vium.browser
adb shell cmd jobscheduler get-job-state vium.browser 5654869
adb shell cmd jobscheduler run -f vium.browser 5654869
adb shell dumpsys jobscheduler vium.browser
```

4. 撤销授权或制造冲突，确认后台不会弹出账号界面或覆盖冲突数据。重新选择同一目标进行人工核对。关闭自动同步后确认系统不再登记该任务。如需撤销 Google 授权，请另行在 Google 账号中操作。
