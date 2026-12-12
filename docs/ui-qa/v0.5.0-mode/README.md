# 0.5.0 RC4 Debug · 阅读模式与展开项

2026-12-12，Android 15 API 35 模拟器，AE3A.240806.043，arm64-v8a，1440 × 1920，320 dpi，简中黑白墨水屏模式。Komga 合成书库 A-SERIES-001 第 1 卷第 3/24 页。点页面中央，打开「设置 → 阅读」。测试后恢复本册从右到左，重置模拟器分辨率、密度、旋转及应用语言。

| 调试构建 | 提交 | SHA-256 |
| --- | --- | --- |
| RC3 `0.5.0-65` | `fd6bee1` | `ff0d3b9356a6592f88309cc94aaf819c10f5f69bc4e42d2f829dc11e9ad53949` |
| RC4 `0.5.0-67` | `b3e3dc8` | `0a80beaf6d5a9fa3b43ebd7c7861316fabce1a2369ac9f32eae9239b1b9b9124` |

| 操作及预期 | 观察与截图 |
| --- | --- |
| 本册从右向左阅读时自动展开分页 | [改前两组均关闭](emulator/api35-ff0d3b93-before.png) → [改后分页已展开](emulator/api35-0a80beaf-paged.png)，可直接调节点按区域。 |
| 手动收起后改为条漫，自动切换 | [收起](emulator/api35-0a80beaf-collapsed.png) → [条漫已展开](emulator/api35-0a80beaf-webtoon.png)。 |
| 本册覆盖上级时，选项跟随当前编辑范围 | [系列](emulator/api35-0a80beaf-series.png)和[全局](emulator/api35-0a80beaf-global.png)都是单页并展开分页。[返回本册](emulator/api35-0a80beaf-book.png)仍展开条漫。下方选项本身继续全局生效。 |
| 手动收起，横竖屏往返应保留 | [收起条漫](emulator/api35-0a80beaf-manual-close.png) → [横屏](emulator/api35-0a80beaf-landscape.png) → [竖屏](emulator/api35-0a80beaf-restored.png)，设置仍打开且两组均收起。 |
| 依次改为纵向单页、带空隙条漫、跟随系列、从左向右 | 分别展开[分页](emulator/api35-0a80beaf-vertical.png)、[条漫](emulator/api35-0a80beaf-gaps.png)、[继承的分页](emulator/api35-0a80beaf-inherited.png)和[分页](emulator/api35-0a80beaf-ltr.png)。 |
| 恢复原模式，收起后退出并重开 | [重新展开分页](emulator/api35-0a80beaf-reopen.png)。 |

全量单元测试 242 项通过。ARM64 阅读器与设置工具 Debug 构建通过。掌阅 Air 3 Pro（Android 14 API 34，UP1A.231005.007，arm64-v8a）同签名覆盖独立 Debug，首次安装时间保持 16:44:02，设备 APK 哈希与 RC4 一致。未操作正式版，未打开个人书库。真机界面与面板观感未测，发行包未重建。
