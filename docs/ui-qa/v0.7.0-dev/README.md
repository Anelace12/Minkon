# Minkon 0.6–0.7 开发验收

[0.5.2 体验复盘](../../releases/v0.5.2-review.md) · [开发说明](../../../release-notes/v0.7.0-dev.md) · [当前交接](../../air3pro-optimization-plan.md) · [1.0 差距](../../roadmap.md)

本轮只使用合成数据，未打开个人书目。以 0.5.2 的体验问题为起点，使用同一台 Air 3 Pro 验收。设备截图来自 Android 帧缓冲区，无法判断物理墨水屏残影、波纹方向和全刷观感。文中按安装包区分中途发现、修复及复测结果。

## 最终开发包复验

2026-12-13，代码 `7e0ff1b`，独立安装的 `app.minkon.reader.debug`，版本 `0.7.0-dev-79`（25），ARM64，最低 API 26，目标 API 36。APK SHA-256 为 `526241c20948eab59126e6a14f2c2b4e0cf1921d8141532d2402d7ecaf6fb767`。

- 本地重新执行 69 组、314 项单元测试，无失败、错误或跳过。阅读器和设置入口的 Debug 构建通过。另有 2 项文件历史 SQLite 测试、3 项发布文案测试，以及版本和链接校验通过。
- Air 3 Pro 上先核对调试签名，再覆盖升级。首次安装时间保持为 `2026-12-12 16:44:02`，设备上读回的 APK 摘要一致。打开[主页](device/air3pro-526241c2-home.png)的合成库 B，第 12 卷显示 [32/64](device/air3pro-526241c2-page.png)，[工具栏](device/air3pro-526241c2-menu.png)和[阅读设置](device/air3pro-526241c2-settings.png)均对应这一卷。退出后切回原来源，原连接配置摘要不变。移除测试端口映射并关闭本机模拟服务。正式安装未变。
- API 35 模拟器保持黑白模式，英文界面，130% 字号，320 dpi。用同一本第 04 卷切换窗口宽度和方向，确认[竖屏阅读菜单](emulator/api35-526241c2-toolbar.png)、[页眉与页脚](emulator/api35-526241c2-hud.png)、[阅读设置](emulator/api35-526241c2-settings.png)和[横屏菜单](emulator/api35-526241c2-land-toolbar.png)的入口与返回路径。结束后复原分辨率、密度、字号与自动旋转。

| 窄屏复测 | 修正前 · `bc71768` | 修正后 · `7e0ff1b` |
| --- | --- | --- |
| 320 dp 宽 · 最近 | [「沉没的月台」最后一字另起一行](emulator/api35-f827061d-recent-before.png) | [卷号和副标题分行](emulator/api35-526241c2-recent.png)，[380 dp 时同一行](emulator/api35-526241c2-medium.png)。界面树仍保留完整标题。320 dp 下页码和未下载状态的文字区域中心均为 y = 544 px。 |
| 320 dp 高 · 阅读设置 | [仅能看到半行阅读模式标题](emulator/api35-f827061d-short-before.png) | [继承状态及首排方向选项完整可见](emulator/api35-526241c2-land-settings.png)。继承项文字边界为 y = 483–537 px，首屏无需滚动。 |

下面按构建保留开发过程中的发现与复测。前序构建覆盖的故障注入场景未在最终包上逐项重跑。

## Air 3 Pro 端到端复查

代码 `bc71768`，独立调试包 `0.7.0-dev-78`，SHA-256 为 `f827061d3ee9661616da15b57ef6e044001d088eb1c9792fc795836dc5e7be60`。黑白模式，合成库 B，有 28 个系列，每套 32 卷，每卷 64 页。以下图片来自同一构建。各项操作通过重新读取界面定位，书架上的测试封面数字只用于对照。

| 入口 | 实际结果 |
| --- | --- |
| [主页](device/air3pro-f827061d-home.png) → [库](device/air3pro-f827061d-library.png) | 主页可直接区分第 12 卷和第 01 卷。库中同名的第一部、第二部和番外集各有独立一行。 |
| [系列](device/air3pro-f827061d-series.png) → [定位](device/air3pro-f827061d-locate.png) | 竖屏改用四列。顶部为 1 已读、2 在读、29 未读，底部为 12/32 卷和 32/64 页。点定位后能看到第 12 卷的描边及「当前卷」。 |
| [长按第 12 卷](device/air3pro-f827061d-selected.png) → [清空选择](device/air3pro-f827061d-zero.png) | 卷名、页码与封面仍可辨认。再次点选后，界面树中四个底部操作均为 `enabled=false`。 |
| [继续阅读](device/air3pro-f827061d-page.png) → [阅读菜单](device/air3pro-f827061d-menu.png) | 退出选择并继续，书页大号数字、页脚和滑块均为第 32 页。 |
| [阅读设置](device/air3pro-f827061d-settings.png) → [显示](device/air3pro-f827061d-display.png) → [页眉与页脚](device/air3pro-f827061d-hud.png) | 可直接看到本册和继承项。编辑器的「时间、页数、Wi-Fi 和电量」有对应位置。逐层返回后仍在同一系列。 |

## 书架与搜索

| 原有问题 | 操作与实测 |
| --- | --- |
| 搜索只能看到前 100 套 | Air 3 Pro 搜索 SERIES，首批 100/201。故意让下一批返回 503，保留[前 100 套和重试入口](device/air3pro-82eeb9f4-search-error.png)。重试后[加载至 200 套](device/air3pro-82eeb9f4-search-retry.png)，继续加载后进入第 201 套，[返回仍在第 9 屏](device/air3pro-82eeb9f4-return-201.png)。另一次从首屏连续左划 8 次，全程未点加载更多，[自动到 9/9](device/air3pro-0d0f359f-auto-201.png)。 |
| 同源故障显示四个重试 | 已有缓存时让主页多个请求同时返回 503，顶栏[只出现一次重试连接](device/air3pro-82eeb9f4-retry-home.png)，缓存和各分区仍在。恢复服务再点一次，[各栏恢复](device/air3pro-82eeb9f4-recovered.png)。无缓存、认证失败等场景仍应保留具体提示。 |
| 系列的在读卷与定位 | 32 本合成书的[第 12 卷有标记](device/air3pro-0d0f359f-locate-before.png)，1 已读、2 在读、29 未读。发现两条服务器时间仅相差几微秒时会选错卷，现保留原时标精度并增加单测。另发现[长按后卷名突然盖住封面](device/air3pro-0d0f359f-selection-before.png)，后续修正选择布局。 |
| 新用户找不到下一步 | Android 15 模拟器，英文，320 dp。在[首屏](emulator/api35-82eeb9f4-first.png)看见三种模式，选黑白后进入[来源页](emulator/api35-82eeb9f4-source.png)。跳过后[直接读本地或添加书库](emulator/api35-82eeb9f4-empty.png)。连接测试成功后编辑服务器信息，旧成功状态消失。 |

## 真机阅读与同步

- Air 3 Pro，NAV B 的第 12 卷。第 31 页时断开合成服务连接，翻到第 32 页，服务器仍为 31。打开菜单显示[待同步及立即同步](device/air3pro-82eeb9f4-pending.png)。恢复服务后点击，[待传提示消失](device/air3pro-82eeb9f4-synced.png)。服务返回 PATCH 204，回读 32，本机已确认 32 且无待传记录。
- 从菜单打开的第 32 页开始，每次间隔至少 1.2 秒，通过 Android 注入 5 次 PAGE_DOWN 和 5 次 PAGE_UP。逐次读取本机进度为 [33](device/air3pro-0d0f359f-page-33.png)、34、35、36、[37](device/air3pro-0d0f359f-page-37.png)、36、35、34、33、[32](device/air3pro-0d0f359f-page-32.png)。退出后服务器也为 32，未留下待传记录。未实按物理键。

## 跨设备、下载与慢页

下列步骤在 ARM64 模拟器完成。书目有 64 页。横屏按从右到左阅读，屏内大号数字即实际页码，不能单靠工具栏推断图片已出现。

| 场景 | 判据及观察 |
| --- | --- |
| 退出慢加载的跳转 | 第 8 卷从本机第 1 页选择服务器第 6 页，将第 6 页延迟 6.2 秒。[等待中](emulator/api35-884bdf36-interrupted.png)退出，待处理的 1 与 6 仍在。[重开仍能选择](emulator/api35-884bdf36-reopened.png)，确认后等到[第 5–6 页出现](emulator/api35-884bdf36-spread-5-6.png)，本机才确认 6。测试也暴露出未打开的卷被当作本机读过第 1 页的问题。 |
| 目录预载和实际阅读 | 保留旧版目录预载的未读记录，将第 9 卷服务器设为 6。升级调试包后，[最近为 6/64](emulator/api35-0d0f359f-old-cache.png)，首次进入[实际第 6 页](emulator/api35-0d0f359f-page-6.png)，不再报虚假冲突。 |
| 已读过再遇到差异 | 将同卷服务器改为 18，[本机 6 与服务器 18 分列](emulator/api35-0d0f359f-remote-18.png)。选稍后，[菜单保留复查入口](emulator/api35-0d0f359f-deferred.png)，转为横屏未再弹出。选用服务器后，第 18 页延迟 7 秒，[画面仍为 6–7](emulator/api35-0d0f359f-waiting.png)，本机仍待处理 6 和 18。等到[显示 18–19](emulator/api35-0d0f359f-spread-18-19.png)后本机确认 18，服务回读 18。 |
| 下载后冷启动 | [第 3 卷下载完成](emulator/api35-0d0f359f-download.png)后关闭调试进程，断开合成连接，再覆盖安装下一调试包。由[下载列表](emulator/api35-3fcf78e1-offline-list.png)打开从未在线读过的该卷，能读[第 1–2 页](emulator/api35-3fcf78e1-offline-read.png)。翻到 5–6，[本机待传 5](emulator/api35-3fcf78e1-offline-pending.png)。恢复后手动补传并[确认 5](emulator/api35-3fcf78e1-offline-synced.png)。继续翻页至 13–14 后退出，服务器回读 13。按键平移开启时，超出视口的宽图先平移再换页，截图与记录应一起判断。 |
| 320 dp、130% 字号 | [书架标题分行](emulator/api35-3fcf78e1-compact-recent.png)，[下载状态与定位入口](emulator/api35-3fcf78e1-download-state.png)保留。在页眉页脚编辑器中[隐藏页码](emulator/api35-0d0f359f-hide.png)，[撤销](emulator/api35-0d0f359f-undo.png)后页脚中间恢复原字段。 |

## 批量操作与旧进度

在模拟器中，先让第 3 卷实际读到第 13 页并完成同步。旧逻辑对该卷标记未读，服务端 DELETE 成功，重新请求系列目录却[仍显示第 13 页](emulator/api35-3fcf78e1-stale-unread.png)。

修正后用同一卷复测。所选卷已有下载时，[下载按钮不可点击](emulator/api35-21423fbc-download-disabled.png)。标记未读，[第 3 卷恢复未读](emulator/api35-21423fbc-unread.png)，本机记录与服务器一致。再[标记已读](emulator/api35-21423fbc-read.png)，服务端已完成 64/64。随后发现[再点开会提示 13 与已读冲突](emulator/api35-21423fbc-incorrect-reopen.png)。原因是阅读器又使用了旧章节内的页码。

再以[第 4 卷实际读到第 8 页](emulator/api35-21423fbc-first-read.png)作为独立复测。标记为已读，覆盖安装修复包后手动开卷，[直接显示第 64 页](emulator/api35-d0344e0f-completed-reopen.png)，没有过期冲突，服务器进度和时间戳未变。标记未读后再次点开，[从第 1 页开始](emulator/api35-d0344e0f-unread-reopen.png)。冷启动自动续读仍排除已读完的卷。

单测同时覆盖翻页与批量标记并发、跨账号同 ID、网络失败，以及打开第 6 页至实际显示期间目录更新为第 18 页。此时服务器仍为 18 会保留冲突并禁止 PATCH，服务器也是 6 才能直接确认。

## 备份和清理

在隔离模拟器配置[本机 WebDAV 服务](../../../tools/qa_webdav.py)，全部内容只在内存中保留。先验证[空目录恢复给出明确失败](emulator/api35-82eeb9f4-empty-dav.png)。连续推送、恢复，再覆盖升级调试包后继续推送。新版日志按顺序出现临时上传、回读、目录复核、MOVE、回读、目录复核。轮转后保留两份新格式副本及两份旧格式副本，临时文件数为零。取消选择来源配置后再次推送，[明确阻止覆盖](emulator/api35-884bdf36-protected-dav.png)，服务只收到 PROPFIND 和 GET，无写入或删除。选回原范围后[拉取成功](emulator/api35-884bdf36-restored-dav.png)。测试结束关闭模拟器同步并移除本轮临时连接。

历史清理的 [SQLite 隔离测试](../../../tools/test_history_scope.py)直接执行正式 SQL，核对未选、已更新、异源和复用 ID 的记录不变，保留阅读时长与章节页码。没有在个人书库执行删除操作。

## 复现和版本标识

从[原复现步骤](../../releases/v0.5.2-review.md#用合成库复查)启动 A、B 两组服务。仅对测试机的 Debug 安装做端口映射，测试完成后移除本次添加的映射。下面的参数只改变模拟服务，不改设备网络。

```sh
python3 tools/qa_komga.py --port 25621 --label B --series 28 --books 32 --pages 64 --long-titles --page 1-12:32
# 在另一终端操作。先在本机打开过同系列其他卷，确保已预载目录。
python3 tools/qa_komga.py --port 25621 --control --page 1-9:6 --delay-page 1-9:6:4200
# 本机显示 6 后退出，改变服务端，再从最近开卷，复查稍后与手动跳转。
python3 tools/qa_komga.py --port 25621 --control --page 1-9:18 --delay-page 1-9:18:7000
python3 tools/qa_komga.py --port 25621 --control --delay-page off
python3 tools/qa_webdav.py --port 25630
```

Air 3 Pro 为 Android 14、API 34、固件 UP1A.231005.007、1440 × 1920、320 dpi。模拟器为 Android 15、API 35，覆盖 640 × 1280、1440 × 1920 及横屏，320 dpi。均为 ARM64，主要使用黑白墨水屏模式。各图名中的八位字符指向对应 APK 的 SHA-256 前缀。下表为中间构建，均在 0.5.2 基线上以独立 Debug 包验证。

| 对照阶段 | SHA-256 |
| --- | --- |
| 首轮端到端 | `82eeb9f4416e9487aba02e48f18d85ec112ea691359825339bbfc5f23ead2ccf` |
| 上传保护、冲突退出 | `884bdf362b8addb1bf6fed79d7e3e2f0f08222aa081b9bf4cc722d64263a4d10` |
| 目录预载、慢页、实体键映射 | `0d0f359fc1dea8b344ecbdcd2fe31b2d565eb978e6905391cec934559bb8b960` |
| 下载、近期书目和选择布局 | `3fcf78e1729f3f25ba50438c7bdd055b59ca2812fbcd437c846ac31270c34ad0` |
| 批量标记、复现旧章节冲突 | `21423fbc7c955dc5ae131ea255e98a5c786431042eddfd12c7718b3e1fa912f6` |
| 已读、未读重开复测 | `d0344e0fca88c68df152a012235d71138c7f11194c6ec8cc68a7f442da574756` |

## 仍需补证

真实 WebDAV、SMB、多账号同址、非掌阅设备、彩墨面板、TalkBack、长时间深睡及硬件全刷需要专门复测。尚未以签名 Release 同条件测启动、长篇连续翻页、峰值内存和静置耗电。此处是开发验证记录，正式候选另做签名、升级、干净安装和附件核查。
