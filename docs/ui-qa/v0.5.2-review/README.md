# Minkon 0.5.2 审查截图

[审查结论与复现步骤](../../releases/v0.5.2-review.md) · [当前改进进度](../../air3pro-optimization-plan.md)

2026-12-12，基线 `v0.5.2`（`0978eab`）。仅含合成书目，编号封面用于核对实际打开的卷和页。首启两张取自同版本发行验收。系统截图无法显示墨水屏残影和面板波纹。

- Air 3 Pro，Android 14 / API 34，UP1A.231005.007，1440 × 1920，320 dpi，黑白墨水屏。ARM64 Debug 0.5.2-76，SHA-256 为 `44d46c741052b86ce94697f4cb13581e856ba51fff5d376b6b8a07f9028718c4`。
- Android 15 / API 35 ARM64 模拟器，黑白横屏与普通屏、320dp 窄屏。双 ABI Release 0.5.2，SHA-256 为 `a1b066abcccd0af1ae891691570da6919e0a0d58079fdbcb48d3b4666caa4d23`。

| 序号 | 平台 | 原图及观察 |
| --- | --- | --- |
| 1 | Air 3 Pro | [主页 · 第 12 卷与第 01 卷的文字几乎相同](device/air3pro-44d46c74-homeB.png) |
| 2 | Air 3 Pro | [库 · 第一部、第二部、番外集在第一排](device/air3pro-44d46c74-library.png) |
| 3 | Air 3 Pro | [库 · 201 个系列，1/9](device/air3pro-44d46c74-libraryA.png) |
| 4 | Air 3 Pro | [宽泛搜索 · 末项 A-SERIES-100](device/air3pro-44d46c74-endA2.png) |
| 5 | Air 3 Pro | [精确搜索 · A-SERIES-101](device/air3pro-44d46c74-exactA.png) |
| 6 | Air 3 Pro | [打开系列 · 右边从第 1 卷开始](device/air3pro-44d46c74-series.png) |
| 7 | Air 3 Pro | [点击定位 · 第 12 卷在右上角](device/air3pro-44d46c74-locate.png) |
| 8 | Air 3 Pro | [退出阅读 · 仍能看到第 12 卷，已更新为 31/64](device/air3pro-44d46c74-seriesBack.png) |
| 9 | Air 3 Pro | [工具栏展开 · 第 27 页](device/air3pro-44d46c74-menu.png) |
| 10 | Air 3 Pro | [PAGE_DOWN · 第 28 页](device/air3pro-44d46c74-forward.png) |
| 11 | Air 3 Pro | [PAGE_UP · 第 27 页](device/air3pro-44d46c74-back.png) |
| 12 | Air 3 Pro | [传输中断 · 提示 31 失败，画面和页脚仍是 30](device/air3pro-44d46c74-offline.png) |
| 13 | Air 3 Pro | [恢复、短暂锁屏、唤醒 · 31/64](device/air3pro-44d46c74-wake.png) |
| 14 | Air 3 Pro | [再次打开 · 当时服务器仍在第 27 页](device/air3pro-44d46c74-reopenMenu.png) |
| 15 | Air 3 Pro | [服务不可用 · 四处重试](device/air3pro-44d46c74-home503.png) |
| 16 | Air 3 Pro | [服务已恢复 · 点第一处后还剩三处](device/air3pro-44d46c74-homeRetry.png) |
| 17 | Air 3 Pro | [点顶栏刷新 · 全部恢复](device/air3pro-44d46c74-homeRestored.png) |
| 18 | Air 3 Pro | [阅读 · 检查「本册」和全局分界](device/air3pro-44d46c74-readSettings.png) |
| 19 | Air 3 Pro | [显示 · 白底漫画上左右边缘消失](device/air3pro-44d46c74-display.png) |
| 20 | Air 3 Pro | [页眉与页脚 · 两个不同范围的移除操作](device/air3pro-44d46c74-hud.png) |
| 21 | 模拟器 | [正常阅读 · 页脚只显示 5/24](emulator/api35-a1b066ab-double.png) |
| 22 | 模拟器 | [展开菜单 · 5–6](emulator/api35-a1b066ab-doubleMenu.png) |
| 23 | 模拟器 | [设置 · 单页式](emulator/api35-a1b066ab-doubleRead.png) |
| 24 | 模拟器 | [首启存档 · 彩墨选项在折线下](emulator/api35-a1b066ab-fresh.png) |
| 25 | 模拟器 | [跳过来源 · 下一步不明显](emulator/api35-a1b066ab-first-shelf.png) |
| 26 | 模拟器 | [下载 · 文案与入口不一致](emulator/api35-a1b066ab-lists.png) |
| 27 | 模拟器 | [窄屏大字体 · 卷名和书名挤在图标旁](emulator/api35-a1b066ab-unmenu.png) |
