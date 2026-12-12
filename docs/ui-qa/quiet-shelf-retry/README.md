# 有缓存时的服务器提示

2026-12-12 · Android 15 API 35 ARM64 模拟器，AE3A.240806.043，简中，黑白墨水屏模式，1440 × 1920、320dpi。合成服务 `python3 tools/qa_komga.py --series 201`，同一 Paper 来源。以 0.5.1 为基线，均使用独立 Debug 安装。

- 0.5.1，`c047e84602ec896966c0f491e723f94346a2e842bd3cd0e65deebcbd6b0e0a1f`。
- 工作区调试包，`b3ed81bb3ee0bcbe842ca8cc6c16521669b786ec54691e8b7dfc551151bc5f64`。

| 页面 | 0.5.1 返回 503 | 调整后返回 503 | 恢复后点重试 |
| --- | --- | --- | --- |
| 最近 | [原提示](emulator/api35-c047e846-before.png) | [来源标题行](emulator/api35-b3ed81bb-after.png) | [恢复服务器页码](emulator/api35-b3ed81bb-recovered.png) |
| 主页 | [各分区提示](emulator/api35-c047e846-home-before.png) | [分区标题行](emulator/api35-b3ed81bb-home-after.png) | [仅重试第一分区](emulator/api35-b3ed81bb-home-retried.png) |
| 库 | [原提示](emulator/api35-c047e846-lib-before.png) | [保留系列数](emulator/api35-b3ed81bb-lib-after.png) | [恢复后](emulator/api35-b3ed81bb-lib-retried.png) |

1. 先联网进入各页，再用 `--control --offline 1` 让请求返回 HTTP 503，点刷新。预期缓存书目仍在，重试不单独占行。三页通过。「最近」与[联网状态](emulator/api35-b3ed81bb-online.png)相比，来源标题与第一条普通记录标题的中心仍在 y=770、886。[320dp 窄屏](emulator/api35-b3ed81bb-narrow.png)可见来源名、重试和进入来源的箭头。
2. 使用 `--control --offline 0`，分别点重试。「最近」留在原页，恢复第 12 页的服务器提示，随后点来源行能进入主页。主页仅点第一分区，其余分区重试保留。库恢复 201 系列及分页。均通过。
3. `RecentDashboardTest` 检查仅临时服务器错误且有内容时弱化，空内容、认证、权限及本地错误保留原流程。ARM64 Debug 全部 260 项单测通过。未实测物理断网、真机面板及 TalkBack。
