# 0.7.0-dev 书架、续读与换版复验

2026-12-13 · 从 `e96dbf3` 接续 · 仅本地调试 · [交接](../../air3pro-optimization-plan.md) · [截图、尺寸及逐张 SHA-256](captures.csv) · [USB 供电与整机耗电](power.md)

## 环境和复验范围

| 包尾号 | 源码 | APK SHA-256 | 用途 |
| --- | --- | --- | --- |
| -87 | 3a6bd26 | `cff0047e24f99ef39a8278fd1eb9415532bb6206da30b46c866389b73c45bd6e` | 上轮对照 |
| -89 | bbd6838 | `145b2c2596a8da0a810a90c4f3e80fb9e51785cc8dd32c47c3cc20babc80063d` | 缓存、历史、书架及应用帧复验 |
| -90 | ed74b82 | `16a727afdfcbeae9b9363c3bea2be6e4aec5cdc0aeb27e05d550b039c8708a34` | 横屏续读卡、页表恢复、用电 |
| -91 | 986fcae | `f701b806ec9279ad47d8422bf004d2f1ec66ff2f1b7e37b097c0531384b22e61` | 交接包，分页和条漫复查失败提示与重试 |

- 真机 Air 3 Pro，Android 14 / API 34，UP1A.231005.007 release-keys，ARM64，1440 × 1920，320 dpi，竖屏单页、简中、黑白、字号 1.0。独立调试包 `app.minkon.reader.debug`，versionCode 25，签名 SHA-256 为 `b54cd854b7ee2955835ff20b3c62e1300eec2fb7835cc9094e8e12e51174838b`。每次先对本地新旧包验签并比对真机旧包摘要，使用 `install -r`，回读哈希和首次安装时间。正式包未操作。
- 隔离 ARM64 模拟器，Android 15 / API 35，AE3A.240806.043 12960925 dev-keys。横屏短窗口 1560 × 1080，420 dpi，英文、字号 1.0 和 1.3。只用于界面和数据路径验证。
- 两台设备分别连接独立合成服务。使用 `tools/qa_komga.py --label B --series 28 --books 32 --pages 64 --long-titles --tagged --lists`，真机附加 `--page 18-1:8 --edition 18-1:1`，模拟器附加 `--page 20-1:18`。下文控制项均配合 `--control`。离线用服务端 503 模拟，没有关闭设备网络。未打开真实书目。
- JDK 17、Gradle Wrapper 离线构建 ARM64 Debug 和设置入口，强制重跑 app 510 项、core/common 22 项，均通过，无跳过。复现命令见[构建手册](../../../AGENTS.md)。不同版本分别按下表复验，未在最后一包重跑所有真机场景。

## 从书架打开再返回

| 操作与通过条件 | 观察 |
| --- | --- |
| Air 从主页打开 18-1，在 503 下翻一页再返回。应回原书架并明确标出未同步。 | -87 [主页](device/air3pro-cff0047e-before-home.png)返回[空系列页](device/air3pro-cff0047e-before-return.png)。-89 [看到第 9 页](device/air3pro-145b2c25-after-page9.png)后[返回主页](device/air3pro-145b2c25-after-return.png)，9/64 未同步，待传 9、基线和服务器 8。[离线重开](device/air3pro-145b2c25-after-offline.png)仍为第二版第 9 页。[恢复连接](device/air3pro-145b2c25-after-reconnect.png)后点立即同步，单次 PATCH 204，[两端为 9](device/air3pro-145b2c25-after-synced.png)。 |
| Air 已加载系列后断开服务，显示选项改为在读，再切回全部并反转编号排序。 | -87 [筛选后目录消失](device/air3pro-cff0047e-before-filter-lost.png)。-89 [在读 1/1](device/air3pro-145b2c25-after-filter.png)，本地筛选无请求。[排序失败](device/air3pro-145b2c25-after-sort-fail.png)仍可看 32 卷，有重试，未提交失败的排序。 |
| 模拟器最近页仅让 `--fail-get series/20` 失败，刷新后不得用残缺结果挤走续读。 | -87 [20-1 第 18 页](emulator/api35-cff0047e-old-recent.png)被[1-1 第 3 页](emulator/api35-cff0047e-old-partial.png)替换。-89 [保留第 18 页](emulator/api35-145b2c25-new-partial.png)，后续在第 20 页[下滚找到重试](emulator/api35-145b2c25-new-retry.png)，解除故障后[恢复](emulator/api35-145b2c25-new-retried.png)。 |
| 模拟器主页 → 全部 → 开卷，注入 503，从 18 跳到 20，返回原分区。 | -89 [返回第 20 页并可重试](emulator/api35-145b2c25-new-all-offline.png)，基线 18、待传 20、服务器 18。解除后点同步，[画面与页脚](emulator/api35-145b2c25-new-pixels.png)、[分区](emulator/api35-145b2c25-new-all-restored.png)和两端进度均为 20。 |

横屏下继续阅读卡原先将书名挤出首屏。-90 将封面放在左侧，右侧并排展示书目、页码和同步状态。[字号 1.0](emulator/api35-16a727af-final-compare.png) 和 1.3 均能在首屏读到第 020 辑的书名、卷名、25 / 64 和 Progress conflict。

| -89 旧布局 | -90 大字 |
| --- | --- |
| ![原续读卡](emulator/api35-145b2c25-new-compare.png) | ![横屏大字](emulator/api35-16a727af-final-large.png) |

## 同一书号与页数，换图后再开卷

合成卷 18-1 的页数和图片 URL 不变。用 `--edition 18-1:2` 只改变文件哈希和图内小版号。用 `python3 -B tools/check_qa_chart.py <PNG> 18-1 8 --edition 2` 校对整页，另核对页脚、请求和进度。图中小数字表示版本，大数字表示页号。

| -87 刷新后仍为第一版 | -89 旧缓存升级后为第二版 |
| --- | --- |
| ![旧图](device/air3pro-cff0047e-before-ed2.png) | ![新图](device/air3pro-145b2c25-after-ed2.png) |

1. -87 先缓存[第一版第 8 页](device/air3pro-cff0047e-before-ed1.png)，换版后[刷新系列](device/air3pro-cff0047e-before-series.png)再开。未重新请求图片，仍见小数字 1。-89 保留缓存安装，重新取页表和 8、9、10、7 页。小数字为 2，离线第 9 页可读。
2. -90 设置 `--edition 18-1:3 --page-list 18-1:duplicate`。[旧版第 9 页](device/air3pro-16a727af-final-stale.png)和[第 10 页](device/air3pro-16a727af-final-old10.png)可读，第 11 页未缓存，缺页时不取新版图片，两端停在 10。用 `--page-list off` 恢复，重试后拿到[第三版第 11 页](device/air3pro-16a727af-final-recovered.png)，两端为 11。
3. -91 同样切换到第四版并返回重复页码。[从第三版第 11 页](device/air3pro-f701b806-retry-start.png)回翻至 8，未缓存的第 8 页仅显示重试，提示中有目标页，页脚及本机和服务器仍为 9。解除故障后原地重试，查看[第四版第 8 页](device/air3pro-f701b806-retry-recovered.png)，再翻到[第 9 页](device/air3pro-f701b806-retry-new9.png)，[回主页](device/air3pro-f701b806-retry-home.png)再[重开](device/air3pro-f701b806-retry-reopen.png)。三次图内校验通过，最终两端为 9。重开无页表或图片 GET。
4. -91 模拟器英文条漫 20-1，在[第 36 页失败](emulator/api35-f701b806-retry-missing.png)时两端为 35。恢复页表重试，[新版开始出现](emulator/api35-f701b806-retry-recovered.png)，向下滚动[第 36 页](emulator/api35-f701b806-retry-36.png)，版号 4，两端为 36。

| -90 页面暴露异常类名和旧图链接 | -91 提示失败页和恢复方式 |
| --- | --- |
| ![旧错误页](device/air3pro-16a727af-final-missing.png) | ![重试页](device/air3pro-f701b806-retry-error.png) |

以 fileHash 优先，其次看可比较的文件修改时间和大小。阅读进度变更不触发换版。已知换版时旧缓存只读，同页数需目标图传输成功再保存新页表。没有可靠版本信号时无法识别所有替换。页数变化或已经拆分为半页时可能需要退回重开。尚未证明每个标称图片的坏响应都能在切换前完整解码。

## 实际阅读和进度差异

- Air 从第 2 页用菜单切到下一卷，目标首页延迟 20 秒，未显示就返回。-87 [19-2](device/air3pro-cff0047e-before-menu.png) → [19-3 等待](device/air3pro-cff0047e-before-next.png)，返回后 19-2 本机页索引 1、服务端 2，缺失历史。-89 [19-5](device/air3pro-145b2c25-after-menu.png) → [19-6 等待](device/air3pro-145b2c25-after-next.png) → [返回](device/air3pro-145b2c25-after-next-return.png)，只读核对合成卷，19-5 索引 1、历史 1 条、12960 ms，19-6 历史 0、时长 0、两端无进度。按最后实际显示卷计时，等待期间未切给下一卷，不补造旧历史。
- Air 19-7 [预载目录](device/air3pro-145b2c25-after-toc.png)，19-8 无本机进度或历史。另一客户端设为 6 后首次打开 19-8，首先请求第 6 页，再预取 7、8、5，未 PATCH。[图和页脚为 6](device/air3pro-145b2c25-after-neighbor.png)，触控提示遮住部分图案，自动像素检查未通过，此帧只作目视证据。[退出](device/air3pro-145b2c25-after-neighbor-end.png)后页索引 5、历史 1 条、两端 6。
- 模拟器条漫 20-1 两版均能从 18 跳至 20 再回 18。屏外旧布局坐标的边界只由单测覆盖。两端 20 时服务器改为 25，延迟目标图 20 秒，[选服务器](emulator/api35-145b2c25-new-conflict.png)后[仍显示 20](emulator/api35-145b2c25-new-wait.png)，[中途退出](emulator/api35-145b2c25-new-exit.png)本机保留 20 和冲突 25。退出后强停调试进程再启动，[仍可选择](emulator/api35-145b2c25-new-again.png)，恢复后[两端 25](emulator/api35-145b2c25-new-25.png)。随后服务端设为 33，-90 [确认差异](emulator/api35-16a727af-final-conflict.png)后[实际显示 33](emulator/api35-16a727af-final-33.png)，两端及[主页](emulator/api35-16a727af-final-home.png)均为 33。未模拟系统在阅读中回收进程。

## 翻页采样与限制

同一 Air 3 Pro 和 USB 连接，黑白竖屏，两个未开过的 64 页合成卷。每轮从书库开卷，发 12 次 PAGE_DOWN、12 次 PAGE_UP。按图内卷号、页号、位置标记逐帧检查 1 → 13 → 1，每 6 次另核对页脚和进程 PSS。两轮均为 25/25 张图正确，5/5 处页脚正确，两端最后为 1。剔除合成控制请求后每轮 27 次 GET 200（含 15 张不同图片），5 次 PATCH 204，失败 0。

| 原始记录 | 开卷 ms（各 1 次） | ready-turn 次数 | 中位 ms | P95 ms | 最小至最大 ms | PSS 中位 KiB（各 5 次） |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [-87 · 19-4](air3pro-cff0047e-turns.csv) | 643 | 24 | 35.5 | 70 | 23–74 | 553697 |
| [-89 · 19-7](air3pro-145b2c25-turns.csv) | 838 | 24 | 48.5 | 61 | 30–94 | 421355 |

MinkonFrame 应用帧，P95 取升序第 23 个样本。操作间隔中位约 1.61 和 1.62 秒，含截图、读树和脚本开销。中位翻页慢了 13 ms，P95 低了 9 ms，最大值反而增加。进程运行时长和内存缓存不同，开卷各仅一次，不能据此断言性能改善或回退。应在签名构建按相同进程寿命重复多轮并分开冷开、命中、需加载和菜单。

[整机用电短测](power.md)另用 -90。实体刷新、残影、按键手感、深睡、实际断网、长时续航、TalkBack、真实 NAS 及签名升级仍待验证。脚本 23 项和版本链接检查通过。未重新跑 Lint，[上轮 6 项错误](../v0.7.0-flow/README.md#仍待处理)仍需处理。
