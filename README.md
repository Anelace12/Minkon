<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon 的猫与书图标"></p>
<h1 align="center">Minkon</h1>
<p align="center">为墨水屏设计的 Android 漫画阅读器，也适用于手机和平板。</p>
<p align="center"><a href="https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-0.8.0.apk"><strong>下载阅读器 0.8.0</strong></a> · <a href="release-notes/v0.8.0.md">0.8.0 更新说明</a> · <a href="README.en.md">English</a></p>

Minkon 源于在掌阅 Air 3 Pro 上读个人 Komga 书库的需要。你可以整屏翻书架，从「最近」直接续读，也可以打开本地文件和 NAS 上的漫画。漫画由你提供，使用本地目录无需搭建服务器。

<p align="center">
  <img src="docs/ui-qa/v0.5.1/emulator/api35-c047e846-after.png" width="29%" alt="最近页的继续阅读、进度和来源分组">
  <img src="docs/ui-qa/v0.5.0-hud/emulator/api35-ff0d3b93-toolbar.png" width="29%" alt="阅读工具栏和页码导航">
  <img src="docs/ui-qa/v0.5.0-hud/emulator/api35-ff0d3b93-slot.png" width="29%" alt="页眉与页脚设置及 Wi-Fi 和电量预览">
</p>

## 安装与升级

日常阅读只需安装第一个 APK。查看 [v0.8.0 发行页](https://github.com/Anelace12/Minkon/releases/tag/v0.8.0)或下载 [SHA-256 校验文件](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/SHA256SUMS.txt)。

| 附件 | 用途 |
| --- | --- |
| [Minkon-0.8.0.apk](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-0.8.0.apk) | 阅读器。Android 8.0 及以上，ARM64 和 ARMv7 共用一个安装包。 |
| [Minkon-Settings-1.2.apk](https://github.com/Anelace12/Minkon/releases/download/v0.8.0/Minkon-Settings-1.2.apk) | 可选的[掌阅系统设置入口](settings-entry/README.md)，可打开设备信息、开发者选项和系统设置，查看 USB 调试状态。 |

从 0.7.2 正式版升级时，先备份重要数据，再直接打开新版阅读器 APK 覆盖安装。若系统提示签名不兼容，请保留原安装，核对下载来源。正式版和 Debug 版各自保存数据。

升级后，部分 Komga 封面和 SMB、WebDAV 文件需要按账号重新缓存。若要离线阅读，请先联网打开所需文件或下载整卷。

## 第一次打开

先选「黑白墨水屏」「彩色墨水屏」或「标准模式」，以后可在「设置 → 外观」里切换。接着选择来源，或点「跳过，先进入书架」，稍后再到「来源管理」添加。

| 漫画在哪里 | 怎么打开 |
| --- | --- |
| 本地文件夹 | 点「直接阅读本地漫画」，选择已有漫画目录并授权，点「完成」。只读这个目录时无需授予所有文件访问权限。 |
| Komga | 选择 HTTP 或 HTTPS，可粘贴完整地址，如 `https://books.example.org:8443/komga`，也可分别填写主机、端口和服务路径。用账号密码或 API Key 测试连接并保存。 |
| SMB 共享 | 填写 NAS 主机和账号，路径填写 `共享名/子目录`。留空可先浏览共享列表。使用 SMB 2 或 3。 |
| WebDAV | 可粘贴完整地址，也可分别填写主机和服务路径，再填写账号。请保留路径中的字母大小写。 |

默认端口可以留空。HTTP、HTTPS 和 SMB 分别使用 80、443 和 445。转屏时保留正在填写的表单，重新遮盖密码和密钥。未保存的输入只在内存中保留。

## 在墨水屏上阅读

- **接着读**　「最近」置顶可见来源中上次没读完的一册。长系列可在底栏看到目标卷和页码，点「定位」找到对应封面。在「来源管理 → 启动」选择「继续阅读」可在冷启动时直接开卷。
- **只改这一册**　点屏幕中央打开工具栏，进入「设置 → 阅读」。在本册、本系列和全局之间切换，分别设定阅读模式和屏幕方向。下方会按当前生效模式展开「分页设置」或「条漫设置」，再点一次可收起。这两组设置对所有书生效。支持左右分页、双页和条漫。
- **调灰阶与刷新**　在阅读器「设置 → 墨水屏」里，黑白屏默认 16 级，也可选 4 级、8 级或不量化。量化时可选五种曲线。彩墨屏关闭灰阶后保留原色。兼容的掌阅 SmartOS 固件可分别使用横向分页水波纹和硬件全刷。水波纹速度有三档，硬件全刷不可用时改用软件闪屏。
- **安排页眉页脚**　点阅读工具栏的「页眉与页脚」，或在阅读设置的「显示」页进入。选中页码，点「移至」选择页眉或页脚的左、中、右位置。点预览图可全屏核对，轻点画面返回编辑。支持留边或叠加。选「Wi-Fi 和电量」可在一格内查看连接状态和带框电量。墨水屏默认随翻页等操作更新。点进度条当前页码可直接跳页。
- **比较缩放效果**　在「设置 → 阅读」用内置样图，或在阅读器「设置 → 图像」用当前页比较 Lanczos3 与 Catmull–Rom。点「采用」后才更改设置。公开包使用 CPU 缩放。

## 常见问题

**Wi-Fi 已连接，为什么下一页还没出现？** 唤醒后书库可能还在恢复连接。阅读器会在前台限次重试，也可点「重试」。书架刷新失败时，仍可查看已保存的记录并单独重试该来源。

**有封面就能离线读吗？** 封面和已读页面可能来自缓存。出门前在 Komga 系列页下载整卷，确认标为「已下载」。在线阅读由服务器提供页面，离线下载还需要设备能打开原文件。建议使用未加密的 CBZ。加密压缩包、损坏的图片或与服务器页数不符的文件可能无法通过下载校验。

**哪些文件可以直接读？** 本地可读 CBZ/ZIP、CBR/RAR、PDF 和散图目录等。SMB 与 WebDAV 的 ZIP/CBZ 可以按页缓存，RAR 和 7z 可能要先缓存整卷。打开大文件前请留足空间。

**两台设备进度不同怎么办？** Komga 先打开本机记录的页码。「保留本机」会把本机位置同步到服务器，「使用服务器」会跳到服务器记录的页码。选「稍后」可以先读，之后从阅读工具栏重新处理。

## 文件和备份

在「设置 → 存储」选择 Minkon 主文件夹。整卷下载、备份和长按保存的漫画页分别放在 `download/`、`backup/`、`pictures/`。本地漫画可以放在 `local/`，也可直接指定已有目录。

备份可包含阅读设置、页眉页脚布局和所选来源配置。**迁移登录凭据时，请勾选来源配置并为备份设置密码。** 新建的普通 ZIP 会省略登录凭据，仍可能包含服务器地址、路径和阅读记录。加密备份使用 `.kmh`，请妥善保管密码。漫画原文件和已下载的整卷请另行保存。

还原不含凭据的 SMB 或 WebDAV 备份时，已有登录的来源保持不变。若来源身份冲突，导入的配置会独立列出，需要重新登录。仅有阅读记录、无法确认所属账号时，会跳过与已登录来源冲突的记录。

[反馈问题](https://github.com/Anelace12/Minkon/issues)时请附版本、设备、固件、显示模式、来源类型和复现步骤。分享日志或截图前，请移除私人书名、地址、账号和密钥。

## 开发与致谢

[0.5.2 真机体验复盘](docs/releases/v0.5.2-review.md) · [0.6–0.7 开发记录](release-notes/v0.7.0-dev.md) · [0.8 开发记录](release-notes/v0.8.0-dev.md) · [1.0 路线图](docs/roadmap.md)

Minkon 基于 Komiho，继承了 Komga 接入、进度同步、整卷下载和本地与网络文件阅读。感谢 Komiho、MihonSY、TachiyomiSY 和 Mihon 的贡献者。Koharia 为书架与加载体验提供参考，Shihon 和 iReader KOReader 插件为掌阅适配提供参考。

项目使用 **OpenAI Codex** 协作实现功能、审查代码和排查问题。**Antigravity** 也参与了开发。[项目来源与第三方许可](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
