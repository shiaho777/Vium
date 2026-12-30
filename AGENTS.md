# Vium 项目方向

Vium 的核心目标是**保留 Chromium 的 Android 浏览器应用层，将它与网页渲染内核解耦，并在此基础上实现深度定制**。Chromium 的界面风格、交互习惯和成熟功能都是有意保留的产品设计。

## 如何判断改动是否符合目标

- **完善内核适配**时，以 `CHROMIUM_REVISION` 对应版本的原有操作和结果为参照。先找出换用 Android System WebView 后哪一步发生了变化，再补齐相应的接口、回调或应用服务。保留原入口，说明平台限制和仍有差异的行为。
- **增加自定义能力**时，优先复用 Chromium 已有的控件、设置和业务逻辑。让用户能调整布局、手势或功能，也能沿用熟悉的操作。除非任务明确要求改版，不要因为界面像 Chromium 就重做它。
- **判断完成度**时，关注用户能否在完整浏览器中走通原有流程。例如恢复标签页后，检查前进、后退是否仍然可用，以及能否回到上次的阅读位置。

## 开发入口

- 默认构建使用 Android System WebView 渲染网页。应用层通过 `BrowserStartup`、`PageSession` 和 `PageLoadObserver` 与后端交互。优先在[内核适配层](overlay/chrome/browser/engine/android)处理后端差异，避免让通用界面直接依赖某个内核。
- 新增文件放在 `overlay/`，上游文件的修改保存在 `patches/`。本地 `src/` 是独立的 Chromium 工作树，修改应同步到仓库。构建与校验见 [README](README.md#从源码构建)。
