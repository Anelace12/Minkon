# 0.7.0 正式包验收 · 2026-12-13

[发行记录](../../releases/v0.7.0.md) · [逐次输入间隔、帧耗时、请求与内存](turns.csv) · [合成服务](../../../tools/qa_komga.py)

## 快翻时不丢按键

测试用 ADB 发送独立的 PAGE_DOWN 和 PAGE_UP。按单调时钟安排按键，不等上一页完成，不在按键之间抓图。每组结束后核对图内卷号、数字、位置标记和页脚。普通单页使用 [check_qa_chart.py](../../../tools/check_qa_chart.py)。统计来自 MinkonFrame，ready 表示选中时已准备，load 表示选中时仍需加载。帧耗时从选中页起算，不含完整动画和面板刷新。P95 取向上取整的顺序统计量。请求数只计该组内合成服务收到的页图 GET，含预取。各组间暂停检查，缓存沿用。

- `678128f` 以 300 ms 间隔连按 10 次，从第 32 页只到[第 37 页](emulator/api35-67e2acca-missed-37.png)。修复时先结束叠加动画，再判断边界和方向。没有缩小预取窗口。
- `51eb3a4` 卷内通过，但在未预载邻卷时从第 59 页连按两次只到[第 60 页](emulator/api35-8c4d9d9b-missed-60.png)。邻卷返回后重建目录，丢弃了未落位的动画目标。最终版只在前后两页仍属于同一版本时先结束当前翻页，未布局的相邻页按方向和页宽确定起点。
- `16bc3ae` 两个用例都通过。下表每组预期页与实际一致。各组单独计时，跨卷菜单和过渡页不混入样本。

| 场景 | 输入 | 终点 | 命中 / 需加载 | 中位 / P95（ms） | 页图请求 |
|---|---|---|---|---|---|
| Air 3 Pro | 500 ms 前进 10 | [37](device/air3pro-5befa6cd-steady.png) | 10 / 0 | 40 / 66 | 4 |
| Air 3 Pro | 300 ms 前进 10 | [47](device/air3pro-5befa6cd-burst.png) | 10 / 0 | 31 / 65 | 10 |
| Air 3 Pro | 300 ms 前进 8 后立即回翻 6 | [49](device/air3pro-5befa6cd-reverse.png) | 14 / 0 | 29.5 / 61 | 8 |
| Air 3 Pro | 300 ms 前进 10 | [59](device/air3pro-5befa6cd-nearend.png) | 10 / 0 | 30.5 / 95 | 4 |
| Air 3 Pro | 300 ms 前进 2，邻卷开始预载 | [61](device/air3pro-5befa6cd-edge.png) | 2 / 0 | 62.5 / 73 | 5 |
| 签名版 | 1000 ms 前进 10 | 22 | 10 / 0 | 53 / 97 | 10 |
| 签名版 | 500 ms 前进 10 | 32 | 10 / 0 | 48 / 65 | 10 |
| 签名版 | 300 ms 前进 10 | [42](emulator/api35-0e0131f8-speed-300.png) | 10 / 0 | 38.5 / 51 | 10 |
| 签名版 | 300 ms 前进 8 后立即回翻 6 | [44](emulator/api35-0e0131f8-reverse.png) | 14 / 0 | 41.5 / 57 | 8 |

真机为 Air 3 Pro，API 34，UP1A.231005.007 release-keys，ARM64，墨水屏模式，独立 Debug 0.7.0-99。NAV B 合成库 21-1 从 27 到 61，返回后书架与服务器均为 61。组末 PSS 约 353–430 MiB。开始及结束电量均为 30%，USB powered 为 false，status 为 3。短时间整机读数无法推算应用耗电。原来源和配置摘要已恢复，移除临时端口映射并恢复日志级别，已发出休眠指令。正式 0.5.2 保留。没有打开真实书籍。

签名版使用 API 35 Google APIs ARM64 模拟器、标准模式、1440 × 1920、320 dpi、默认动画，合成库单页 768 × 1024。组末 PSS 约 97–99 MiB。第 44 页退出后服务器为 44。重开后继续至[59](emulator/api35-0e0131f8-p59.png)，连按两次到[61](emulator/api35-0e0131f8-p61.png)，再到[64](emulator/api35-0e0131f8-p64.png)，经过[过渡页](emulator/api35-0e0131f8-transition.png)进入[下一卷第 1 页](emulator/api35-0e0131f8-nextvol.png)，回翻到[上卷末页](emulator/api35-0e0131f8-previousvol.png)。合成小图与本机回环网络不能代表真实扫描件、弱网或长时间内存曲线。两种设备和构建之间不直接比较速度。

## 升级与阅读位置

1. 用 0.5.2 在合成卷 1-1 第 5 页添加书签。服务返回 503 后翻至第 6 页退出，再让另一端改到第 12 页。下载卷 2-1。[升级前](emulator/api35-a1b066ab-old-upgrade.png)与[升级后](emulator/api35-0e0131f8-upgrade.png)来源、冲突位置和下载状态一致，首次安装时间保持 2026-12-12 23:04:11。
2. 第 12 页延迟 15 秒，选择服务器位置，[图像还没显示](emulator/api35-0e0131f8-delay.png)时强制结束模拟器上的进程。[重开](emulator/api35-0e0131f8-reopen.png)仍为本机 6、服务器 12。取消延迟后再次选择服务器，[图中页码确为 12](emulator/api35-0e0131f8-page12.png)。
3. 返回本卷，打开[旧书签](emulator/api35-0e0131f8-bookmark.png)定位到[第 5 页](emulator/api35-0e0131f8-bookmark-page.png)。服务 503 时另一卷的[离线第 2 页](emulator/api35-0e0131f8-downloaded-reader.png)可读。
4. 独立空白模拟器 320 × 640 dp [首次安装](emulator/api35-0e0131f8-fresh.png)，选择标准模式，跳过添加来源后到达[空书架](emulator/api35-0e0131f8-first-shelf.png)。
5. 右翻、开启拆宽图。将两张合成图左右拼成 1536 × 1024，在右半页标黑点，外沿各加黑条。第 3-1 卷第 3 页依次显示[右半](emulator/api35-0e0131f8-wide4.png)、[左半](emulator/api35-0e0131f8-wide5.png)、[过渡页](emulator/api35-0e0131f8-wide6.png)，第 3-2 卷第 1 页依次是[右半](emulator/api35-0e0131f8-wide7.png)、[左半](emulator/api35-0e0131f8-wide8.png)，未串卷。

## APK SHA-256

| 用途 | 摘要 |
|---|---|
| 正式升级基线 0.5.2 | `a1b066abcccd0af1ae891691570da6919e0a0d58079fdbcb48d3b4666caa4d23` |
| 首个候选 678128f | `67e2acca230342acb7fad9d08286670df3c276497147bc17e7df01208a0c88f3` |
| 第二个候选 51eb3a4 | `8c4d9d9bc16a570078b8a153221eb7761e4d9ac3eba054842cc12b62ffc83f3a` |
| Air 3 Pro 调试版 16bc3ae | `5befa6cd45a3cf8c9909a13e66975e9683d32aef1b1090dca777f9cad457bcdf` |
| 正式版 16bc3ae | `0e0131f892ad1ef4a188410a46cb4eaba9a4206498a4a9eea96351512e0ffeb7` |
