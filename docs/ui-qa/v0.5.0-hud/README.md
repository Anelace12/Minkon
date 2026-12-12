# 阅读设置与页眉页脚 · 0.5.0 RC3 Debug

2026-12-12，黑白墨水屏模式。应用侧截图来自 Android 15 API 35 ARM64 模拟器（AE3A.240806.043），使用 320 dpi 的 1440 × 1920 和 640 × 1280 两组分辨率。样本来自隔离的 Komga 合成库，A-SERIES-001 第 1 卷第 3/24 页。下列图片均不含私人书目。

| 构建 | 提交 | APK SHA-256 |
| --- | --- | --- |
| RC2 Debug | `0d6e1db` | `c22fca366ec79882ad23b85b5720f1e87e2bb82f55098c21069e537f8151ef74` |
| RC3 Debug | `fd6bee1` | `ff0d3b9356a6592f88309cc94aaf819c10f5f69bc4e42d2f829dc11e9ad53949` |

## 操作与结果

| 操作 | RC2 Debug | RC3 Debug | 观察 |
| --- | --- | --- | --- |
| 轻点页面中央 | [工具栏](emulator/api35-c22fca36-toolbar.png) | [工具栏](emulator/api35-ff0d3b93-toolbar.png) · [320dp](emulator/api35-ff0d3b93-smalltools.png) | 宽屏显示页面图标与文字，窄屏保留图标和可访问名称。 |
| 点设置 | [阅读](emulator/api35-c22fca36-read.png) | [阅读](emulator/api35-ff0d3b93-en-read.png) · [简中](emulator/api35-ff0d3b93-read.png) · [墨水屏](emulator/api35-ff0d3b93-ink.png) | 选项最小可见高度 32dp，触控范围至少 48dp。英文同尺寸下首屏能看到分页和条漫设置。 |
| 从工具栏或「显示」进入页眉页脚 | [旧编辑器](emulator/api35-c22fca36-hud.png) | [显示入口](emulator/api35-ff0d3b93-view.png) · [简中](emulator/api35-ff0d3b93-hud.png) · [繁中](emulator/api35-ff0d3b93-tw-hud.png) · [英文](emulator/api35-ff0d3b93-en-hud.png) | 入口、预览、六格与选项可见。编辑后点完成返回原入口。 |
| 选页脚右，切换两种电量 | [普通电量](emulator/api35-c22fca36-page.png) | [组合项](emulator/api35-ff0d3b93-slot.png) · [320dp 组合](emulator/api35-ff0d3b93-small.png) · [320dp 单项](emulator/api35-ff0d3b93-plain.png) | 同格只显示一个百分比。对照[单独电量](emulator/api35-ff0d3b93-battery.png)与[Wi-Fi 和电量](emulator/api35-ff0d3b93-reading.png)。 |
| 检查样式和返回路径 | [旧样式](emulator/api35-c22fca36-style.png) | [栏样式](emulator/api35-ff0d3b93-style.png) · [完成](emulator/api35-ff0d3b93-return.png) | 页眉页脚可分开选择。各边保留滑杆、数值与加减键。 |
| 模拟器关闭、恢复 Wi-Fi，分别开关菜单 | — | [已连接](emulator/api35-ff0d3b93-wifi.png) · [断开](emulator/api35-ff0d3b93-offline.png) · [恢复](emulator/api35-ff0d3b93-online.png) | 斜线随断开出现，恢复后消失，界面树按顺序返回 connected、disconnected、connected，均为 Battery 100%。只检测默认网络的 Wi-Fi 传输类型，无法据此推断服务器可用性或信号强弱。 |

## 安装与边界

- ARM64 Debug 全量单测 235 项通过，阅读器与设置工具构建通过。桌面标记对照见[原图](before-icon.png)、[新版](../../../.github/readme-images/app-icon.png)及 [DEV](../../../app/src/debug/res/mipmap-xxxhdpi/ic_launcher.png)。
- 掌阅 Air 3 Pro，Android 14 API 34，UP1A.231005.007，arm64-v8a。核对包名和证书后，以 `adb -d install -r` 将独立 Debug 从 `0.5.0-63` 更新至 `0.5.0-65`，首次安装时间保持 16:44:02。回读设备 APK 哈希与上表一致。未卸载、未清数据、未读取密钥，也未进入个人书库验证登录。
- 本次未在真机目视验证，未执行 TalkBack 朗读、彩墨屏、横屏与大字号全路径回归。模拟器手势条在设置打开时可暂时覆盖背景的页码。未重建双 ABI 发行包。签名 RC2 与本轮界面不同，后续发行需另建候选并复验。
