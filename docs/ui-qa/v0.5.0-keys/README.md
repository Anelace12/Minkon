# 0.5.0 RC5 Debug · 工具栏与翻页键

2026-12-12，Android 15 API 35 ARM64 模拟器，AE3A.240806.043，1440 × 1920，320 dpi，英文黑白墨水屏模式。隔离 Komga 合成库 A-SERIES-001 第 1 卷，24 页。启用音量键翻页，默认方向，ADB 注入按键。测试针对轻点漫画后出现的阅读工具栏，未改变独立弹窗行为。

| 构建 | 提交 | SHA-256 |
| --- | --- | --- |
| RC4 Debug | `b3e3dc8` | `0a80beaf6d5a9fa3b43ebd7c7861316fabce1a2369ac9f32eae9239b1b9b9124` |
| RC5 Debug | `ef20e57` | `d3c34b468d2856fd5a49a31560b3d31d3f1048b1a19c6c74106c6284a6c6e8bb` |

| 操作 | 实测 |
| --- | --- |
| RC4 点出工具栏，按音量减 | [弹出系统音量条](emulator/api35-0a80beaf-before-down.png)，漫画仍在第 3 页。 |
| RC5 每次按键前轻点中央显示工具栏 | [第 3 页](emulator/api35-d3c34b46-rc5-menu-vol-down.png) → [音量减到第 4 页](emulator/api35-d3c34b46-rc5-vol-down.png) → [音量加回第 3 页](emulator/api35-d3c34b46-rc5-vol-up.png)。翻页后工具栏收起。 |
| 相同步骤，独立翻页键 | [工具栏](emulator/api35-d3c34b46-rc5-menu-pg-down.png) → [Page Down 到第 4 页](emulator/api35-d3c34b46-rc5-pg-down.png) → [Page Up 回第 3 页](emulator/api35-d3c34b46-rc5-pg-up.png)。首按生效。 |
| 隐藏工具栏后连续按音量减、加 | [第 4 页](emulator/api35-d3c34b46-rc5-hidden-down.png) → [第 3 页](emulator/api35-d3c34b46-rc5-hidden-up.png)。 |
| 条漫每次按键前点出工具栏 | [按键前](emulator/api35-d3c34b46-web-toolbar.png) → [音量减向下滚动](emulator/api35-d3c34b46-web-down.png) → [再打开工具栏](emulator/api35-d3c34b46-web-toolbar-up.png) → [音量加向上滚动](emulator/api35-d3c34b46-web-up.png)。以合成页图位置核对滚动，条漫的进度页码与画面中心数字可不同。 |

RC5 上述各次按键前后模拟器 STREAM_MUSIC 均为 5/15，截图未见系统音量条。全量单测 248 项通过，包括反向翻页、关闭音量键翻页、200ms 长按节流、抬键去重和独立翻页键缺失按下事件的恢复。阅读器与设置工具 ARM64 Debug 构建通过。

掌阅 Air 3 Pro（Android 14 API 34，UP1A.231005.007，arm64-v8a）同签名覆盖独立 Debug，`0.5.0-67` → `0.5.0-70`。首次安装时间保持 16:44:02，设备 APK 回读哈希与 RC5 一致。未打开个人书库，未改真机音量或正式版。实体按键和面板观感尚未现场验证，签名发行包未重建。
