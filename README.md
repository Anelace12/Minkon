<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon 的猫与书图标"></p>
<h1 align="center">Minkon</h1>
<p align="center">在 Android 手机上或墨水屏上，读自己的 Komga 书库、本地和 NAS 漫画。</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>下载阅读器 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases/tag/v0.2.0">版本说明</a> · <a href="README.en.md">English</a></p>

Minkon 基于 **Komiho** 开发，沿用 **Mihon** 系列的翻页手势、双页和条漫阅读，以及 Komiho 的 Komga、本地、SMB 和 WebDAV 接入。它从个人书库的使用需求出发，重点改进墨水屏排版、书架缓存和单册阅读设置。

**适用设备**　Android 8.0 及以上的 ARM64 / ARMv7 手机、平板和安卓墨水屏阅读器。一个 APK 包含标准、黑白墨水屏和彩墨模式，可在首次启动时选择，也可在「设置 → 外观」切换。掌阅 Air 3 Pro 已做真机适配。

## 主要功能

- **逛自己的书库。** 按 Komga 的「书库 → 系列 → 单册」浏览，同步阅读进度，也能下载整册离线阅读。切换「最近」「主页」「库」时保留书架位置，重新打开应用可先显示已有快照，也可以点顶栏手动刷新。
- **给黑白屏和彩墨屏分别排版。** 黑白模式用灰阶调节文字、背景和滤镜，书架可以整屏翻页；彩墨模式保留封面与页面配色。支持的掌阅 SmartOS 固件还可使用慢、标准、快三档水波纹翻页。
- **把时间、电量和页码放在顺手的位置。** 页眉和页脚各有左、中、右三格，每格可以组合多个项目，分别调字号、颜色、顺序和留白。例如时间放页眉左侧，页码放页脚中央，电量放右侧。
- **只改这一册的阅读方式。** 翻页方向与屏幕方向分别按「本册 → 本系列 → 全局」继承。标题栏可切换元数据名称与文件名；书架已单列系列名时，会省略单册标题里重复的系列前缀和卷号。
- **在设备上选缩放算法。** 公开版提供 Lanczos3、Catmull–Rom 两种 CPU 缩放。在「设置 → 阅读」用内置范例测速，在阅读器「设置 → 图像」用当前画面比较耗时。
- **文件集中存放。** 在「设置 → 存储」选一个主文件夹，`download/` 放整册下载，`backup/` 放备份，`pictures/` 放保存的页面。本地漫画可放进 `local/` 或沿用已有目录。需要在备份中携带登录凭据时，请设置备份密码。

<p align="center">
  <img src=".github/readme-images/header-footer-editor.png" width="208" alt="六格页眉页脚编辑器">
  <img src=".github/readme-images/upscaling-benchmark.png" width="208" alt="内置范例的超分测速">
</p>

## 安装与工具箱

[下载 Minkon 阅读器](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk)，选好显示模式后，输入 Komga 服务器地址和账号或 API Key 即可连接。已有漫画文件夹也可以直接从设备、SMB 或 WebDAV 打开。

[掌阅「系统设置入口」1.2](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) 是可选的独立 APK，用于查看开发者模式与 USB 调试状态，并打开关于设备、开发者选项和系统设置。[工具说明](settings-entry/README.md)

## 开发与致谢

项目使用 **OpenAI Codex** 辅助功能开发、代码审查和问题排查。感谢 Komiho、MihonSY、TachiyomiSY 与 Mihon 提供阅读器基础；Koharia 为书架和加载体验提供参考，Shihon 与 iReader KOReader 插件为 SmartOS 适配提供参考。[上游项目与第三方许可](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
