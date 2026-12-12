# 0.7.0-dev 阅读、书架与数据复验

[当前交接](../../air3pro-optimization-plan.md) · [开发说明](../../../release-notes/v0.7.0-dev.md) · [上一轮](../v0.7.0-dev/README.md) · [1.0 仍须验证的项目](../../roadmap.md)

本轮从 `be9df70` 接续。所有变更仅在本地，公开版仍为 0.5.2。**优先修复能让读者丢失位置、误报读完、覆盖列表或丢失离线副本的问题。** 下面用截图文件名中的 APK 摘要区分基线、中间包和复验包。中间包的专项测试与复验包实测分别列出。

## 先看这几项

| 日常操作 | 修复与查验 |
| --- | --- |
| 别的设备读过相邻一卷 | [预载、开卷和书签](#邻卷目录和书签)核对图中卷页、书签和双方进度。[进度选择](#进度不同的处理)覆盖中途退出和恢复。 |
| 替换同一卷的文件 | [4 页换成 64 页](#书目没变页数从-4-变成-64)后旧版把第 4 页当作读完，另有一项[图像顺序核对](#图片顺序与目录校验)。 |
| 管理相似书库 | [多账号与旧页面](#多账号与旧页面)核对新来源、旧详情、删除操作。[列表与多选](#列表与多选)检查多人同时编辑和回执丢失。 |
| 断网后使用文件 | [下载管理](#断网损坏与下载管理)核查坏图、旧副本和逐卷删除。[存储清理](#缓存清理与暂存)核对实际释放量及保留文件。 |
| 唤醒后下一页加载失败 | [保留画面与误触](#休眠唤醒与保留画面的误触)比较两个包的菜单、重试、长按和进度。 |
| 验收开发包 | [版本与界面](#开发包复验) · [跨卷连续翻页](#跨卷连续翻页) · [仍待处理](#仍待处理) |

## 验收范围

- 2026-12-13。Air 3 Pro，Android 14 / API 34，`UP1A.231005.007 release-keys`，ARM64。黑白墨水屏模式，简体中文，1440 × 1920，320 dpi，字号 1.0。原正式包独立保留，使用保留数据升级的 `app.minkon.reader.debug`。没有打开个人书目。在「最近」仅动态定位来源，进入合成库后才按界面树匹配书目。页面截图来自 Android 帧缓冲区，无法据此评价墨水屏残影和波纹方向。
- 隔离的 Android 15 / API 35 ARM64 模拟器。英文黑白模式，字号 1.3。重点用 640 × 1280 和 1280 × 640 像素、320 dpi 验证 320 dp 短边，按原始 PNG 尺寸区分。模拟器的安装目录、账号及临时文件均与真机隔离。
- 最低版为 Android 8.0 / API 26，`OSR1.180418.028.A2`，系统未安装 WebView。另测 Android 12L / API 32，`SE1B.240122.005`。均为隔离 ARM64 模拟器，系统英文，1080 × 1920，420 dpi，默认字号。API 26 用彩墨界面，API 32 用标准模式，两者都没有实体墨水面板。
- [合成服务](../../../tools/qa_komga.py)使用回环地址和 adb 反向端口。A 含 201 个系列。B 常规为 28 个系列，每系列 32 卷，每卷 64 页，长标题，`--tagged` 时包含来源标签。书单边界用 `--lists --books 201`，换版对照用同一来源的 `--pages 4` 和 `--pages 64`。图上方为系列与卷号，中部为页码。故障仅注入合成服务。未切换设备系统网络或在真实服务器写入。
- 旧包 `526241c2` 是 `7e0ff1b` 构建的 0.7.0-dev-79。中间包包括 -80、-81、-82、-84，跨卷复验包为 -85，误触修复后的包为 -86，离线书架修复后的包为 -87，基于同一分支按功能逐步集成，版本号重复时以 SHA-256 为准。中间包 `305e8cc9` 和 `a77a4036` 的临时 APK 后来被覆盖，这两组截图沿用采集时登记的摘要。全部为 ARM64 Debug，versionCode 25，调试证书 SHA-256 为 `b54cd854b7ee2955835ff20b3c62e1300eec2fb7835cc9094e8e12e51174838b`。

## Air 3 Pro 上的阅读与写回

### 书目没变，页数从 4 变成 64

同一账号、相同书号和图片地址。先把第 007 辑的前三卷放在第 3 页，打开前两卷后返回，保留缓存。再将相同端口映射到每卷 64 页的副本。本机存储、书架和服务器三处都应保留实际读到的页码。

| 操作 | 结果和证据 |
| --- | --- |
| 旧版页表 | [4 页版目录](device/air3pro-03dfef23-confirm-four-series.png)，[第 1 卷](device/air3pro-03dfef23-confirm-four-one.png) 和 [第 2 卷](device/air3pro-03dfef23-confirm-four-two.png) 都显示 3/4。 |
| 复现错误 | 第 1 卷的[系列页已是 3/64](device/air3pro-03dfef23-confirm-expanded-series.png)，阅读器仍为 [3/4](device/air3pro-03dfef23-confirm-stale-pages.png)。翻到 [4/4](device/air3pro-03dfef23-confirm-stale-last.png) 后回书架[显示已读](device/air3pro-03dfef23-confirm-wrong-mark.png)。本机记作 4 并标完成，一次 PATCH 后服务器记作 64 已读。 |
| 保留旧缓存覆盖升级 | 第 2 卷重新请求页表和第 3、4 页等图片。依次为 [3/64](device/air3pro-42dcc086-cache-three.png)、[4/64](device/air3pro-42dcc086-cache-four.png)、[5/64](device/air3pro-42dcc086-cache-five.png)。[回到系列页](device/air3pro-42dcc086-cache-after.png) 后本机和服务端均为第 5 页，未完成。模拟 503 时[重开仍在第 5 页](device/air3pro-42dcc086-cache-offline-reopen.png)。 |
| 处理先前误标 | 合成服务把第一卷纠正至第 4 页。[差异提示](device/air3pro-42dcc086-cache-old-conflict.png) 中主动选择服务器后，[实际显示第 4 页](device/air3pro-42dcc086-cache-accepted-four.png)，[书架恢复](device/air3pro-42dcc086-cache-corrected-series.png)。两端均为 4、未完成。没有批量修改历史已读状态。 |

页数不一致时只采纳与新信息匹配的页表。新页表与图片缓存标识一起写入，磁盘单测覆盖 4 → 16 → 4、相同地址与重复打开。获取失败时保留旧缓存。已有更长版本证据时，旧末页不能作为整卷完成凭据。长版位置超出新版范围时保留待处理记录，避免硬截断后上传。页数相同且服务端没有版本标识的内容变化仍可能命中旧图。

### 图片顺序与目录校验

测试条件为第 012 辑、4 页、保留同一书号。通过 `--page-list` 仅修改返回的页表，图片和服务器总页数保持不变。

| 操作 | 结果 |
| --- | --- |
| 第 1 卷 `12-1:duplicate` | [书架 3/4](device/air3pro-5dba0f82-stop-twelve.png)。服务器页号为 1、2、3、3。[第 3 页](device/air3pro-5dba0f82-stop-duplicate-start.png) 前进一次，[同一张第 3 页图被当作 4/4](device/air3pro-5dba0f82-stop-duplicate-end.png)，请求记录有两个第 3 页、没有第 4 页。[误标整卷已读](device/air3pro-5dba0f82-stop-duplicate-back.png)。PATCH 204 后服务器与本机均为 4、已完成。 |
| 不清缓存升级 | [原记录保留](device/air3pro-84178dfd-table-series.png)。重开时拒绝旧页表，再取的页码仍重复，[显示失败原因](device/air3pro-84178dfd-table-old-error.png)。没有将旧图重新关联到新索引，也未另发写入。保留已有完成状态供读者本人核对。 |
| 第 1 卷 `12-1:swap` | 返回顺序改为 1、2、4、3。在原界面重试，[图与页脚同为第 4 页](device/air3pro-84178dfd-table-ordered-four.png)，向前回翻[同为第 3 页](device/air3pro-84178dfd-table-ordered-three.png)。[返回书架](device/air3pro-84178dfd-table-ordered-back.png)，这次移动后只发一次 PATCH，两端均为 3、未完成。 |
| 第 6 卷 `12-6:short` | 无缓存，远端进度 3，仅返回 1、2、3。再读书本记录仍为 4 页，[保留重试](device/air3pro-84178dfd-table-short-error.png)，无图片请求和进度写入。本机只缓存了目录。解除故障后[第 3 页恢复](device/air3pro-84178dfd-table-recover-three.png)，[回到系列](device/air3pro-84178dfd-table-recover-shelf.png)。本机转为实际阅读，两端均为 3，无 PATCH。 |
| 第 5 卷 `12-5:duplicate` | [第 2 页开始](device/air3pro-b8fd843a-panel-series.png)。先前只有重试按钮，首次开卷失败时没有工具栏。改为[返回和重试并列](device/air3pro-b8fd843a-panel-bad-pages.png)，各 48 dp 高。[点返回恢复原系列](device/air3pro-b8fd843a-panel-bad-back.png)，本机仍是预载状态，服务器仍为 2、未完成。 |

单测另覆盖重复、缺号、零号、错误账号路径、不同书号及旧缓存图像索引。双页位移后仅画出末尾跨页的前半张时，如初始位置已超出该短版范围，不能先写预览位置，再将短版标为读完。该组合有单测，尚未完整复现实机位移时序。

### 邻卷、目录和书签

| 路径 | 改前 | 改后 |
| --- | --- | --- |
| 第 6 卷先入库，再打开第 5 卷点下一章 | [目录顺序为 6、1、2、3、4、5、7](device/air3pro-526241c2-before-toc.png)。[第 5 卷](device/air3pro-526241c2-before-five.png) 直接[跳到第 7 卷](device/air3pro-526241c2-before-next.png)。 | [目录恢复系列顺序](device/air3pro-5921aa09-pilot-toc.png)。[第 5 卷](device/air3pro-5921aa09-pilot-five.png) 正确到达[第 6 卷](device/air3pro-5921aa09-pilot-next.png)。 |
| 当前页有书签，另一卷首图延迟约 20 秒 | [切卷时保留旧标记](device/air3pro-526241c2-before-wait10.png)，[仍可操作旧位置](device/air3pro-526241c2-before-wait10-list.png)。 | [目标页未显示](device/air3pro-5921aa09-pilot-wait11.png) 时[暂停写书签并说明原因](device/air3pro-5921aa09-pilot-wait11-list.png)，[首图后恢复](device/air3pro-5921aa09-pilot-list11.png)。已撤销本轮测试书签。[展开菜单时发 PAGE_DOWN](device/air3pro-5921aa09-pilot-key-down-bar.png) 到第 2 页，隐藏后 PAGE_UP 回第 1 页。 |
| 预载相邻卷，另一设备改到第 6 页，首次打开 | [本机没有实际读过相邻卷](device/air3pro-f9d62980-flow-6-6-toc.png)，[弹出虚假差异](device/air3pro-f9d62980-flow-6-7-first.png)。 | [第 7 卷预载第 8 卷](device/air3pro-fd02cf2c-resume-preloaded.png) 后改远端，第 8 卷[首张请求即第 6 页](device/air3pro-fd02cf2c-resume-eight-first.png)。本机基线为 6，没有发出覆盖进度的 PATCH。 |
| 直接从书架进新卷 | [旧缓存未跟进远端](device/air3pro-fd02cf2c-resume-shelf-five.png)。[页面正确后](device/air3pro-305e8cc9-shelf-five-first.png) 仍先请求了第 1、2 页。 | 第 6 卷[首张请求为第 6 页](device/air3pro-088d0190-anchor-six.png)，随后预取 7、8、5。从[目录](device/air3pro-088d0190-anchor-toc6.png) 切到[第 7 卷](device/air3pro-088d0190-anchor-seven.png) 也从 6 开始。[离线切回](device/air3pro-088d0190-anchor-offline6.png) 仍为 6。 |
| 新卷元数据延迟 7.5 秒，未看到首图就退出 | 预期不制造阅读记录。 | [打开中](device/air3pro-088d0190-anchor-opening8.png) → [退出](device/air3pro-088d0190-anchor-exit8.png)。当时第 8 卷既没有图像 GET，也没有进度写入。本机和服务端记录均为空。 |

### 进度不同的处理

旧弹窗把位置和操作后果放进同一段文字。英文 1.3 倍字号下，[竖屏页码换行](emulator/api35-42dcc086-cache-conflict-port.png)，旋转至[短横屏](emulator/api35-42dcc086-cache-conflict-land.png) 后三个按钮顺序也变了。现在每个选项将对应位置和操作说明放在一起，两个方向都先显示本机，再显示服务器。系统返回和「稍后」保留选择。位置超出本册范围时仍显示服务器进度，但禁止跳转。

- 真机先前的第 6 辑第 8 卷在第 6 页实际阅读过。将服务器改为 18，[选择服务器](device/air3pro-fd02cf2c-resume-real-conflict.png)，目标页延迟 20 秒，[仍在第 6 页时退出](device/air3pro-fd02cf2c-resume-wait18.png)，[按原页保留冲突](device/air3pro-fd02cf2c-resume-conflict-return.png)。[重新开卷](device/air3pro-fd02cf2c-resume-reopen18.png) 后再次选择，[看到第 18 页](device/air3pro-fd02cf2c-resume-accepted18.png) 才消除差异。
- 同一套验证在新界面改用第 007 辑第 2 卷。本机 5，服务器 18。[点「稍后」](device/air3pro-a8b30e49-compare-conflict.png)，从[阅读菜单](device/air3pro-a8b30e49-compare-menu.png) 再[处理进度](device/air3pro-a8b30e49-compare-reopen.png)。选服务器并将目标图片延迟 18 秒，[等待中](device/air3pro-a8b30e49-compare-wait.png) 退出。[返回系列页](device/air3pro-a8b30e49-compare-back.png) 后，基线 5、待处理 5、冲突 18、服务器 18。
- 模拟器对比本机 16 和服务器 25。[横屏大字](emulator/api35-a8b30e49-compare-conflict-land.png) 直接旋转至[竖屏](emulator/api35-a8b30e49-compare-conflict-port.png)，没有提交任何选择。点「Keep local」后[留在 16/64](emulator/api35-a8b30e49-compare-local.png)，一次 PATCH 204，重新读取两端都为 16、未完成。
- 解除延时，[重新选择](device/air3pro-a8b30e49-compare-retry.png) 后，[第 18 页实际出现](device/air3pro-a8b30e49-compare-resolved.png)，[书架回到 18/64](device/air3pro-a8b30e49-compare-restored.png)。本机基线为 18，冲突和待传已清除，服务仍为 18，无反向 PATCH。
- 模拟器保留 64 页下载，本机第 16 页，同一书号在服务器为 112/128。旧提示[仍像可点的按钮](emulator/api35-a8b30e49-compare-bounds.png)，[点按无反应](emulator/api35-a8b30e49-compare-bounds-tap.png)，[选稍后](emulator/api35-a8b30e49-compare-bounds-later.png)。新版只显示[服务器位置和本册总页数](emulator/api35-5dba0f82-stop-bounds.png)，可操作的是「稍后」或「保留本机」。点稍后退出，恢复服务器 16/64，[重开在第 16 页](emulator/api35-5dba0f82-stop-same.png)。两端均为 16、未完成。

### 批量标记与来源隔离

| 操作 | 复现与通过条件 |
| --- | --- |
| 第 4 辑第 2、3、4 卷批量标已读，第一条成功后模拟 503 | [原始选择](device/air3pro-526241c2-before-multi.png) → [三卷仍被选中](device/air3pro-526241c2-before-partial.png)。另一设备写第 2 卷至第 6 页，原版[重试](device/air3pro-526241c2-before-retry.png) 又把进度写为 64。 |
| 同样三卷反向标未读 | [开始](device/air3pro-5921aa09-pilot-multi.png) → [只保留两卷](device/air3pro-5921aa09-pilot-partial.png)。另一设备写第 2 卷至第 6 页，[重试](device/air3pro-5921aa09-pilot-partial-retry.png) 只 DELETE 第 3、4 卷的进度。第 2 卷仍为 6。 |
| 第 6 辑连续三卷中间一条写入后断线 | 第 2 卷收到 204，第 3 卷只记录一次 APPLIED_DROP。[1 项已确认，1 项待核对，1 项仍勾选](device/air3pro-f9d62980-flow-lost.png)。第 3 卷改到第 6 页后[再试](device/air3pro-f9d62980-flow-lost-retry.png) 仅 PATCH 第 4 卷，第 3 卷保留 6/64。 |
| 整个系列的写入未回执 | [在库中勾选第 8、9 辑](device/air3pro-a8b30e49-compare-series-multi.png)。第 8 辑 POST 已应用后断开，[第 8 辑待核对，仅第 9 辑仍勾选](device/air3pro-a8b30e49-compare-series-lost.png)。另一端把第 8 辑第 1 卷改至第 6 页，[再次标记](device/air3pro-a8b30e49-compare-series-retry.png) 仅提交第 9 辑，未覆盖第 6 页。 |
| 目录读取慢时取消 | 对两辑标记时让目录请求延迟 12 秒。修正前停在[正在停止](device/air3pro-a8b30e49-compare-mark-stopping.png)，最后[仅显示已确认数](device/air3pro-a8b30e49-compare-mark-stopped.png)。改后改用第 10、11 辑，在点击取消后约 5 秒内已采到[明确的停止提示，仍勾选两项](device/air3pro-5dba0f82-stop-mark-cancel.png)。时间包含 adb 操作、控件树获取与截图。仅第 10 辑有一次目录 GET，等待超过原延时后仍无进度写请求，本机和服务器首尾卷均未读。 |
| 相同 ID 的两个来源 | [B 的奇数标签 14/28](device/air3pro-5b22f638-core-filtered.png) → 切至[A 的 201 套书](device/air3pro-5b22f638-core-filter-a.png)，首屏显示 24 套，不沿用 B 标签。[切回 B](device/air3pro-5b22f638-core-unfiltered-b.png) 后也没有残留筛选。 |

新单测另核对取消时正在等待的命令、在目录加载中断时保留勾选、旧系列成员移出、旧漫画下的待传记录、200 登录页和 202 尚未落盘的响应。取消时只等已经发出的写入。系列标记以当前服务器目录确定成员，未阅读且无本机记录的普通成员无需新建日志。

### 继续阅读的最后一卷

隔离模拟器上将「继续阅读」限制为一卷。标为已读后，GET 刷新延迟 12 秒。旧版[选择第 14 辑第 2 卷](emulator/api35-84178dfd-table-section-selected.png)，[已确认 1/1](emulator/api35-84178dfd-table-section-refresh.png)，对尚未刷新的[旧条目再次长按](emulator/api35-84178dfd-table-section-stale.png) 并标未读。[操作中](emulator/api35-84178dfd-table-section-busy.png) 时先前的刷新返回空列表，[停止按钮消失](emulator/api35-84178dfd-table-section-hidden.png)。请求顺序为 PATCH 204、GET 200、DELETE 204、GET 200，第二次写入发生在界面清空之后。

换同系列第 3 卷再试。[初始选择](emulator/api35-b8fd843a-panel-section-selected.png)，[刷新中保留可读内容和加载状态](emulator/api35-b8fd843a-panel-section-refresh.png)，[长按旧行不再进入写操作](emulator/api35-b8fd843a-panel-section-guard.png)，随后[显示空列表](emulator/api35-b8fd843a-panel-section-empty.png)。只有一次 PATCH 204 和一次 GET 200。

## 列表与多选

| 路径 | 问题 | 验证与证据 |
| --- | --- | --- |
| 分开加载 | [阅读列表返回 503 时，收藏也进不去](emulator/api35-a3036a15-wide-lists-blocked.png)。此前收藏[首次失败](emulator/api35-a3036a15-wide-collection-failed.png) 后即使接口恢复，[重试仍显示空白](emulator/api35-a3036a15-wide-collection-empty.png)。 | 同一故障时[收藏可以打开](emulator/api35-4f1f9494-lists-isolated.png)。[阅读列表失败](emulator/api35-4f1f9494-lists-readlist-fail.png) 后[恢复](emulator/api35-4f1f9494-lists-readlist-restored.png)。两个分区分别请求和重试。 |
| 部分系列缺失 | 三个详情中一个返回 503，[只显示两项，未说明遗漏](emulator/api35-a3036a15-wide-collection-partial.png)。 | [完全失败](emulator/api35-4f1f9494-lists-collection-failed.png)、[两项可读并提示缺项](emulator/api35-4f1f9494-lists-collection-partial.png)、[恢复三项](emulator/api35-4f1f9494-lists-collection-restored.png)。重取一次元数据和三个系列，没有用残缺成员替换远端。 |
| 201 卷加入阅读列表 | 分两批取卷，写入后断开。重试不能再创建同名列表。 | [选择系列](emulator/api35-2f256a2a-edit-selected.png) → [新建 Night201](emulator/api35-2f256a2a-edit-new-keyboard.png) → [结果未确认](emulator/api35-2f256a2a-edit-new-lost.png) → [重新读取](emulator/api35-2f256a2a-edit-new-recover.png)。第 4 辑的目录 GET 两次，仅一次 POST，回读 4-1 至 4-201 顺序与数量完全一致。 |
| 短横屏新建收藏 | [选中时可见区域过小](emulator/api35-2f256a2a-edit-wide-library.png)，[输入法挤压操作](emulator/api35-2f256a2a-edit-collection-wide-keyboard.png)。 | [多选时收起常规导航](emulator/api35-2322426f-fit-wide-library.png)，[空输入](emulator/api35-2322426f-fit-collection-wide.png)，[打开输入法](emulator/api35-2322426f-fit-collection-wide-keyboard.png)。[创建回执缺字段](emulator/api35-2322426f-fit-wide-missing.png) 后[刷新](emulator/api35-2322426f-fit-wide-reload.png) 只读。[退出多选恢复导航](emulator/api35-2322426f-fit-return-library.png)。 |
| 旧的删除确认 | [打开确认](emulator/api35-2322426f-fit-wide-confirm.png) 后另一设备修改成员。[拒绝发送，但刷新在屏外](emulator/api35-2322426f-fit-wide-stale.png)。 | 新版[显示名称及 2 个系列](emulator/api35-03dfef23-confirm-wide-delete.png)。另一端加到 3 个后，[旧确认拒绝写入，刷新可达](emulator/api35-03dfef23-confirm-wide-stale.png)。[刷新](emulator/api35-03dfef23-confirm-wide-restored.png)，[重新确认 3 项](emulator/api35-03dfef23-confirm-wide-final-delete.png)，才发出一次 DELETE 204，[原有收藏仍在](emulator/api35-03dfef23-confirm-wide-removed.png)。 |
| 只改名不改成员 | [以 Night201 名义确认](emulator/api35-03dfef23-confirm-night-remove.png) 前，另一端改名为 Revised201。[旧名称下仍能删除首卷](emulator/api35-03dfef23-confirm-night-rename.png)，服务实际从 201 变为 200。 | 恢复原顺序后，[重复相同动作](emulator/api35-3fa58b0c-name-night-remove.png)。[提示列表变动](emulator/api35-3fa58b0c-name-night-rename.png)，仅 GET，保留全部 201 卷。[重新加载](emulator/api35-3fa58b0c-name-night-restored.png) 后[确认名称已更新](emulator/api35-3fa58b0c-name-night-updated.png)，一次 PATCH，[剩余 200 卷](emulator/api35-3fa58b0c-name-night-removed.png) 顺序正确。 |
| 真机多选加入收藏 | 写入已生效但响应不含完整成员时不能重复追加。 | [多选第 4 辑](device/air3pro-a77a4036-guard-multi.png) → [选择收藏](device/air3pro-a77a4036-guard-picker.png) → [回执缺字段](device/air3pro-a77a4036-guard-lost.png) → [重载](device/air3pro-a77a4036-guard-reloaded.png)。再次选择同一收藏只读，[目录为 4 项](device/air3pro-a77a4036-guard-collection-index.png)。 |
| 真机长标题和单项移除 | [收藏](device/air3pro-a77a4036-guard-collection.png) 和 [阅读列表](device/air3pro-a77a4036-guard-read.png) 的长卷名挤掉末尾标识。长按后出现[远离目标且仅一项的菜单](device/air3pro-2322426f-fit-collection-actions.png)。 | [分行保留版本后缀](device/air3pro-2322426f-fit-collection.png)，[单独显示卷名与系列](device/air3pro-2322426f-fit-reading.png)。长按直接[核对系列和收藏名](device/air3pro-03dfef23-confirm-member.png)，[取消不修改](device/air3pro-03dfef23-confirm-cancel.png)。 |
| 真机确认期间成员变动与断线 | [确认移除第 4 辑](device/air3pro-2322426f-fit-confirm-remove.png) 前，另一端追加第 5 辑。 | [拒绝旧操作](device/air3pro-2322426f-fit-stale.png)，[重新取回 5 项](device/air3pro-2322426f-fit-stale-reloaded.png)。确认后一次 PATCH 已落地但断开。[未擅自判成功](device/air3pro-2322426f-fit-remove-unconfirmed.png)，刷新[确认第 4 辑已移除](device/air3pro-2322426f-fit-removed.png)，[索引计数 4](device/air3pro-2322426f-fit-index-refreshed.png)。移除本轮第 5 辑后[恢复 3 项](device/air3pro-03dfef23-confirm-clean-index.png)。 |

操作始终使用选择时的来源与成员顺序。写入前核对名称、成员、筛选状态和分页完整性。服务端给出强 ETag 时发送 If-Match。未实现条件写入的服务器仍有最后一次 GET 和实际修改之间的时间窗口，需用实际部署再测。

## 断网、损坏与下载管理

英文模拟器保留原有下载和阅读位置。以第 1 辑第 3 卷的一份合成 CBZ 为对照。哈希指下载文件，和截图清单中的 APK 哈希分开。

| 操作 | 问题或旧行为 | 结果 |
| --- | --- | --- |
| 展开已下载系列 | [显示 1/1](emulator/api35-526241c2-old-downloads-expanded.png)，实际系列共 32 卷。旧目录[提供删除菜单](emulator/api35-526241c2-old-misleading-menu.png)，点后实际发出 GET 文件请求。 | 旧记录[仅显示已知的 1 本](emulator/api35-5921aa09-pilot-legacy-downloads.png)。从[目录](emulator/api35-5921aa09-pilot-dl-toc.png) 进入[重新下载确认](emulator/api35-5921aa09-pilot-redownload.png)。有效文件替换并取得总数后[显示 1/32](emulator/api35-5921aa09-pilot-replaced-count.png)。 |
| 响应是 HTML、空压缩包、半截文件或第二张图损坏 | 失败时不得覆盖唯一可读副本。 | [提示校验失败](emulator/api35-5921aa09-pilot-corrupt.png)。四次失败后都保留原哈希 `982bc6e9e2c86e134e1b4864e4b59bdfb2ee3b402f5abca53364c0d6d5b593da`，无残余 .part。恢复有效 CBZ 后才换到 `eb173732f1cb694f8dbe62c0060fea8a596e5efc82c54d059635b45859d18f63`。 |
| 离线文件缩成一张图 | 保留测试索引，临时放入 11,299 字节的单页包。修复前[打开在 1/1](emulator/api35-5921aa09-pilot-short-open.png)。窄屏下[分页标题被截断](emulator/api35-5921aa09-pilot-320-expanded.png)。 | [发现长度变化并保留修复入口](emulator/api35-5b22f638-core-320-changed.png)，三个分页标题能在 320 dp 宽度读完。单页包 SHA-256 为 `7f3a01b03bdfaecca201900cf555df162f68639d71a2c4205cdf598889936536`。 |
| 用填充数据伪装成原大小 | 将单页补至 801,739 字节，哈希 `73d0e80692717eee27dc067accf85504707aff2bd38b3d3c0e9915938e99e08a`。 | [因页数异常拒绝开卷](emulator/api35-f9d62980-flow-padded-error.png)，[显示 0 本可用、1 本不可用](emulator/api35-f9d62980-flow-padded-status.png)。[修复后](emulator/api35-f9d62980-flow-repaired.png) 文件哈希为 `a7ed159f4a92ca78b83876bd5984057fc00c4cc77a72d1575ba00f650c41e43e`，[断网能开至第 64 页](emulator/api35-f9d62980-flow-offline-open.png)，[回到原系列](emulator/api35-f9d62980-flow-return-list.png)。 |
| 等长但压缩包目录损坏 | 写入同样长度的全零测试文件，哈希 `53805bbcc1b17b1f5f43f1a38073b463226e7be0c57e80cbf566485d0ff51ec9`。 | [返回后仍提示不可用](emulator/api35-3204db36-jump-bad-zip-status.png)，[重下修复](emulator/api35-3204db36-jump-repaired.png) 至 `748bd112a1cc1eea8359226ff970f2a90b767ed986759dd9d3e9c814ce62b486`。 |
| 服务器返回 HTTP/1.0 后延迟断开 | 两次[下载失败](emulator/api35-4f1f9494-lists-corrupt-download.png) 和[再试](emulator/api35-c969827f-fresh-corrupt.png) 均没有收到文件 GET，不计入坏图测试。单测复现跨客户端连接复用问题。 | 修正后 GET 文件 200，[明确报告第二张图损坏](emulator/api35-93b279a9-pool-corrupt.png)。延迟 12.5 秒，[传输开始](emulator/api35-93b279a9-pool-download-active.png) 时有空 .part，切到库再回到[下载列表](emulator/api35-93b279a9-pool-cancelled.png)，临时文件已清理，原哈希不变。 |
| 逐卷删除 | [另下第 4 卷](emulator/api35-93b279a9-pool-four-downloaded.png)，[同系列两卷可用](emulator/api35-93b279a9-pool-two-books.png)。 | [确认范围为第 4 卷](emulator/api35-93b279a9-pool-confirm-four.png)。[取消保留两卷](emulator/api35-93b279a9-pool-cancel-four.png)，再确认后[仅移除第 4 卷](emulator/api35-93b279a9-pool-single-removed.png)。该文件原哈希 `53d327544c1a633c8d409d087631a6ae65ab3b7750d2b0635b68aa72794b036f`，第 3 卷哈希与 16/64 位置均保留。 |
| 未确认时离开应用 | 打开[删除](emulator/api35-42dcc086-cache-delete-pending.png) 或[重下](emulator/api35-42dcc086-cache-replace-pending.png) 弹窗，然后切到系统设置再返回。 | [删除确认已撤销](emulator/api35-42dcc086-cache-delete-paused.png)，[重下确认也已撤销](emulator/api35-42dcc086-cache-replace-paused.png)。文件仍为 `748bd112` 开头的原副本。 |
| 再次替换与阅读器内修复 | [有效副本替换](emulator/api35-42dcc086-cache-replaced.png) 后校验压缩包目录、图像和长度，文件哈希 `3333282f70d11bc847eb405c95d66e19450542835d806388fd66919bfa8210d2`。再发[坏包](emulator/api35-42dcc086-cache-bad-replacement.png)。 | [失败保留原文件](emulator/api35-42dcc086-cache-after-error.png)，16/64 和哈希不变，无 .part。再从[阅读器](emulator/api35-42dcc086-cache-from-reader.png) 发起[有效替换](emulator/api35-42dcc086-cache-repair-reader.png)，[返回下载页无过期错误](emulator/api35-42dcc086-cache-from-reader-back.png)。最终文件为 `3e981b346331c09337086bde129937eeebbb864d1e6ff617dc14adc1bfe297f9`。 |

以上只操作临时模拟器的合成文件。未知原始页数的老记录无法单靠字节数检出所有截短。对实际存储提供程序、剩余空间耗尽、拔出存储和断电仍需专项验收。

## 320 dp 短边与英文大字

- 跳页对话框在[横屏开启软键盘](emulator/api35-f9d62980-flow-landscape-jump.png) 后遮住操作。调整后输入[第 89 页](emulator/api35-3204db36-jump-landscape-invalid.png) 时禁止越界，可以取消。输入合法的 12 后通过键盘完成，[显示 12–13](emulator/api35-3204db36-jump-done.png)。竖屏[输入 95](emulator/api35-3204db36-jump-port-error.png) 再纠正，[到 16/64](emulator/api35-3204db36-jump-port-result.png)。
- 阅读界面另留[竖屏菜单](emulator/api35-f9d62980-flow-320-menu.png)、[竖屏书签](emulator/api35-f9d62980-flow-320-bookmarks.png)、[横屏菜单](emulator/api35-f9d62980-flow-landscape-menu.png)、[页码预览](emulator/api35-f9d62980-flow-landscape-preview.png)、[目录](emulator/api35-f9d62980-flow-landscape-chapters.png)、[书签](emulator/api35-f9d62980-flow-landscape-bookmarks.png)，核对按钮、当前卷与页码可达。
- 第 5 辑第 1 卷写入断开后[旋转仅剩标题附近的空间](emulator/api35-3204db36-jump-batch-rotate.png)。[分栏初版](emulator/api35-ade3a6cc-mini-series.png) 仍有[封面和标题被挡](emulator/api35-ade3a6cc-mini-located.png)、[深底文字难辨](emulator/api35-ade3a6cc-mini-batch-return.png)。[调整后可辨认定位卷](emulator/api35-a3036a15-wide-located.png)。第 3 卷模拟回执丢失，[可阅读处理结果](emulator/api35-a3036a15-wide-result.png)，[关闭后保留未提交的一卷](emulator/api35-a3036a15-wide-result-dismiss.png)。
- [退出多选时网格定位不稳](emulator/api35-a3036a15-wide-restored.png)。修复后从[当前网格](emulator/api35-4f1f9494-lists-before-selection.png) 开始，[核对第 3、4 卷](emulator/api35-4f1f9494-lists-selected.png)，[退出后恢复原位置](emulator/api35-4f1f9494-lists-grid-restored.png)。

## 最低系统和图像设置

### Android 8.0 缺少 WebView

`dumpsys webviewupdate` 给出 `Current WebView package is null` 和 `Any WebView package installed: false`。保留该环境，未安装或启用浏览器。

- 旧包[启动即退出](emulator/api26-b8fd843a-panel-welcome.png)，两次崩溃均在创建 `NetworkHelper` 时进入 `AndroidCookieJar` 获取系统 Cookie，抛出 `MissingWebViewPackageException`。
- 更改后的首次启动见[显示模式](emulator/api26-3f98dc0d-provider-welcome.png) → [选择彩墨](emulator/api26-3f98dc0d-provider-color.png) → [添加来源](emulator/api26-3f98dc0d-provider-start-source.png)。仅添加合成服务。[库](emulator/api26-3f98dc0d-provider-library.png) → [32 卷](emulator/api26-3f98dc0d-provider-series.png) → [首图](emulator/api26-3f98dc0d-provider-start.png) → [工具栏](emulator/api26-3f98dc0d-provider-menu.png)。无 WebView 时不额外持久化 Cookie，系统组件暂时不可用时限制重复探测。网页登录仍需 WebView。
- 原来[一级和二级控件都叫 Image](emulator/api26-3f98dc0d-provider-image.png)。新版在[图像页](emulator/api26-2dcb19b4-languages-image.png)明确区分滤镜和[Enhance](emulator/api26-2dcb19b4-languages-enhance.png)。升级保留来源，从[第 1 页](emulator/api26-2dcb19b4-languages-page.png) 用 PAGE_DOWN 到[第 2 页](emulator/api26-2dcb19b4-languages-two.png)，PAGE_UP [回到第 1 页](emulator/api26-2dcb19b4-languages-back.png)。卷号 5-1，图内数字与 HUD 相同。
- Android 8.0 和 8.1 读取图像增强插件签名时不再访问 Android 9 才有的字段。模拟器可进入 CPU 增强设置，未安装第三方模型，未实测 NPU。

### Android 12L 伽马

[初次启动](emulator/api32-b8fd843a-panel-welcome.png)，选择标准模式，[添加来源](emulator/api32-b8fd843a-panel-start-source.png)，从[书库](emulator/api32-b8fd843a-panel-library.png)进入[第 5 套系列](emulator/api32-b8fd843a-panel-series.png)，打开 5-1 第 1 页。使用同一份灰阶图。第 1590 行的 16 个色块按 `x = floor((i + 0.5) × 1080 / 16)` 取中点，`i` 为 0 至 15。

| 操作 | 实际读数 |
| --- | --- |
| [原图](emulator/api32-b8fd843a-panel-neutral.png)，[伽马调到 1.98](emulator/api32-b8fd843a-panel-gamma-high.png)，关闭设置后[看本页](emulator/api32-b8fd843a-panel-adjusted.png)、[翻到下一页](emulator/api32-b8fd843a-panel-gamma-next.png) | 三张都是 0、17、34、51、68、85、102、119、136、153、170、187、204、221、238、255。旧实现过早进入 Android 13 的实时渲染分支。 |
| 保留数据升级，[确认原值和生效时机](emulator/api32-bf909304-curve-controls.png)，[第 2 页](emulator/api32-bf909304-curve-next.png)、[回到第 1 页](emulator/api32-bf909304-curve-back.png) | 两张均为 0、1、5、11、19、29、42、56、73、93、114、138、164、192、222、255。逐档符合 `round(255 × (v / 255)^1.98)`。 |
| [取消伽马](emulator/api32-bf909304-curve-disabled.png)，[再次翻页](emulator/api32-bf909304-curve-neutral-next.png)和[回翻](emulator/api32-bf909304-curve-neutral-back.png) | 两张都恢复全部 16 个原值。API 26 至 32 在解码时应用曲线，API 33 起用实时着色器。 |

## 应用语言与预览图

- 在英文系统的 API 35 模拟器关闭进程，系统应用语言改成繁中，读回 `[zh-TW]`。旧包[冷启动仍为英文](emulator/api35-b8fd843a-panel-os-tw.png)，系统读回变成空列表。修复后[首页为繁中](emulator/api35-2dcb19b4-languages-os-tw.png)，[設定](emulator/api35-2dcb19b4-languages-settings-tw.png)与[應用語言](emulator/api35-2dcb19b4-languages-appearance-more-tw.png)一致，系统保留 `[zh-TW]`。运行中改为[简中](emulator/api35-2dcb19b4-languages-live-cn.png)，[应用内切换](emulator/api35-2dcb19b4-languages-select-cn.png)后得到 `[en]`。关闭进程后清除平台选项，[重启仍跟随系统](emulator/api35-2dcb19b4-languages-follow.png)。
- 旧包[预览图占用](emulator/api35-2dcb19b4-languages-preview-settings.png) → [确认清理](emulator/api35-2dcb19b4-languages-preview-confirm.png) → [显示 0 B](emulator/api35-2dcb19b4-languages-preview-cleared.png) → [回到书库](emulator/api35-2dcb19b4-languages-preview-reload.png)。预览图目录出现 6 对数据文件，Coil 的 journal 已经不存在。
- 新包[按当前索引显示大小](emulator/api35-89bc9194-journal-preview-settings.png) → [说明清理范围](emulator/api35-89bc9194-journal-preview-confirm.png) → [回读为零](emulator/api35-89bc9194-journal-preview-cleared.png)。原来 11 对条目清理后仅余 journal。[回到书库](emulator/api35-89bc9194-journal-preview-shelf.png)新增 6 对条目，[冷启动再进入](emulator/api35-89bc9194-journal-cold-reload.png)有 9 对，两次索引均在。不据此推断所有封面均命中缓存或无需网络。
- 在「外观」内切换语言，[旧包退回设置首页](emulator/api35-2dcb19b4-languages-selected-en.png)。[只去掉重复重建](emulator/api35-930f9ecf-locale-after.png)仍会退回。保留设置页状态和卷动位置后，从同一入口依次选择[英文](emulator/api35-d9d45906-storage-en.png)、[繁中](emulator/api35-d9d45906-storage-tw.png)、[简中](emulator/api35-d9d45906-storage-cn.png)和[跟随系统](emulator/api35-d9d45906-storage-follow.png)，都停在语言选项附近。备份只在选择显示偏好时恢复受支持的语言值，显式跟随系统也保留。
- 在 API 26 的彩墨界面复查[存储设置](emulator/api26-d9d45906-storage-minimum.png)和[外观](emulator/api26-d9d45906-storage-appearance-min.png)。[改为简中](emulator/api26-d9d45906-storage-cn-min.png)后关闭进程，[重新启动](emulator/api26-d9d45906-storage-cold-cn-min.png)、[进入系列](emulator/api26-d9d45906-storage-series-cn-min.png)、[打开阅读菜单](emulator/api26-d9d45906-storage-book-cn-min.png)及[调出图像选项](emulator/api26-d9d45906-storage-image-cn-min.png)。常用页未再出现英文按钮夹杂在简中界面中。未验证所有第三方库的文案。
- Air 3 Pro 改动前的[设置首页](device/air3pro-b8fd843a-panel-settings-home.png)、[存储](device/air3pro-b8fd843a-panel-settings-usage.png)和[外观](device/air3pro-b8fd843a-panel-settings-display.png)用作简中对照。Android 语言偏好、切换和备份异常测试均在隔离环境进行。

## 缓存清理与暂存

在 API 35 测试包私有目录造样。4 个远程缓存目录内的成品分别为 1、2、4、8 KiB，5 个封面目录包括 SMB 的两种入口，每个 1 KiB。另放 4 个写入中的文件和两份临时文件或元数据，共 15 KiB。下载卷位于独立目录。

| 阶段 | 观察与复查 |
| --- | --- |
| 最初实测 | [标为 18.0 KB 和 6.0 KB](emulator/api35-89bc9194-journal-storage-old-scroll.png)。[清理远程缓存](emulator/api35-89bc9194-journal-remote-confirm.png)后[声称释放 24.0 KB](emulator/api35-89bc9194-journal-remote-cleaned.png)，与原先显示的占用不符。[封面报 6.0 KB](emulator/api35-89bc9194-journal-covers-cleaned.png)。检查目录，临时文件及页面元数据已被删，SMB 浏览封面仍在。 |
| 同样造样，另保留原来漏掉的 1 KiB 封面 | [显示 15.0 KB 和 6.0 KB](emulator/api35-d9d45906-storage-counts.png)。[确认远程范围](emulator/api35-d9d45906-storage-remote.png)后[实际释放 15.0 KB](emulator/api35-d9d45906-storage-remote-cleared.png)，[确认封面范围](emulator/api35-d9d45906-storage-covers.png)后[实际释放 6.0 KB](emulator/api35-d9d45906-storage-covers-cleared.png)。6 个受保护文件仍完整，共 15 KiB。第 3 卷 SHA-256 仍为 `3e981b346331c09337086bde129937eeebbb864d1e6ff617dc14adc1bfe297f9`。 |

单测检查符号链接、扫描后换文件和并发清理。两次清理同时看到 7 B 旧页和 8 B 新页，上限 10 B，先完成的操作淘汰旧页，后一个操作释放 0 B 并保留新页。WebDAV 与 115 整本回退及远程页缓存使用独立临时文件。已知长度的响应在替换前核对字节数，传输中断或校验失败保留旧副本。未声明长度且正常结束的非空截断仍可能漏检。115 和 WebDAV 并发用模拟响应，未接真实 NAS 或网盘。

## 多账号与旧页面

API 35 使用三个独立的合成连接。Harbor 返回 28 套、每套最多 201 卷，HarborArchiveWest02 返回 201 套，HarborAnnex03 用于验证新建和删除。切换过程中同时读回激活连接和当前浏览来源，只记录是否指向预期账号。未向真实服务器发送编辑请求。

| 检查 | 复现 | 修复后 |
| --- | --- | --- |
| 新增后选中 | 从[单账号的库](emulator/api35-d9d45906-storage-single-library.png)、[列表](emulator/api35-d9d45906-storage-single-lists.png)进入来源管理，保存第二个账号。激活项变成新账号，浏览项仍是旧账号。[主页仍为 Harbor](emulator/api35-d9d45906-storage-home-before.png)，[库仍是 28 套](emulator/api35-d9d45906-storage-multi-library.png)，[列表](emulator/api35-d9d45906-storage-multi-lists.png)和[收藏](emulator/api35-d9d45906-storage-multi-collection.png)看不到当前来源。 | 保留相同数据升级后，[库为 201 套](emulator/api35-fdd94d7f-source-multi-library.png)，[列表](emulator/api35-fdd94d7f-source-multi-lists.png)与[主页](emulator/api35-fdd94d7f-source-home.png)一致。长名称在窄顶栏保留首尾，两项偏好同时指向新账号。[手动切回](emulator/api35-fdd94d7f-source-picker.png)后两项均为 Harbor。由[本地入口](emulator/api35-fdd94d7f-source-local.png)添加第三个 Komga 账号，[新库立即生效](emulator/api35-fdd94d7f-source-added.png)，两项偏好都同步。 |
| 编辑前核对账号 | [收藏详情](emulator/api35-d9d45906-storage-old-detail.png)与[删除整组的确认框](emulator/api35-d9d45906-storage-delete-before.png)没有交代同名收藏属于哪个账号。 | [入口](emulator/api35-fdd94d7f-source-collections.png)、[删除整组](emulator/api35-fdd94d7f-source-confirm.png)和[移除单项](emulator/api35-fdd94d7f-source-one-confirm.png)显示 Harbor。[短横屏](emulator/api35-fdd94d7f-source-short-list.png)和[删除确认](emulator/api35-fdd94d7f-source-short-dialog.png)保留操作按钮。这里只确认文案和可达性，均取消。 |
| 大字管理来源 | [名字被挤成 5 行](emulator/api35-fdd94d7f-source-tight-management.png)。 | [操作移至第二行](emulator/api35-d0663b3e-scoped-management.png)，[两个相似来源](emulator/api35-d0663b3e-scoped-annex-management.png)可读全名，编辑、删除和拖动不再挤占名称宽度。 |
| 已移除账号的旧页面 | 从[测试收藏](emulator/api35-fdd94d7f-source-annex-list.png)进系列，点标签打开[第二个库](emulator/api35-fdd94d7f-source-old-odd.png)，换回 Harbor，[只删除刚创建的测试连接](emulator/api35-fdd94d7f-source-remove-annex.png)。返回后[旧系列](emulator/api35-fdd94d7f-source-back-one.png)和[旧收藏](emulator/api35-fdd94d7f-source-back-two.png)仍在。长按还能[发起移除确认](emulator/api35-fdd94d7f-source-invalid-confirm.png)，未提交。全部返回后[导航误落到文件来源](emulator/api35-fdd94d7f-source-after-stack.png)。 | 从[重建的测试收藏](emulator/api35-d0663b3e-scoped-annex-list.png)走到[标签筛选](emulator/api35-d0663b3e-scoped-odd.png)，再[删除非激活测试来源](emulator/api35-d0663b3e-scoped-remove-annex.png)。返回后[旧详情自动退出](emulator/api35-d0663b3e-scoped-back-one.png)，[回到 Harbor 的下载页](emulator/api35-d0663b3e-scoped-back-root.png)。系统活动栈只剩主界面，下载卷仍在。确认时也会再查原账号，缺失时中止。 |

## 开发包复验

- Air 3 Pro 的[旧库](device/air3pro-b8fd843a-panel-last-library.png)、[旧下载页](device/air3pro-b8fd843a-panel-downloads-source.png)、[旧收藏](device/air3pro-b8fd843a-panel-collections-source.png)均缺少来源。安装 `8da550f` 对应的 `0.7.0-dev-84`，[新库](device/air3pro-afeb1c46-final-library.png)、[下载](device/air3pro-afeb1c46-final-downloads.png)、[收藏](device/air3pro-afeb1c46-final-collections.png)顶栏在原高度显示 NAV B。长按收藏打开[删除确认](device/air3pro-afeb1c46-final-delete.png)，账号、名称、数量和取消均可见，取消后仍能进入书库。API 35 也核对了[库](emulator/api35-afeb1c46-final-library.png)、[下载](emulator/api35-afeb1c46-final-downloads.png)和[收藏](emulator/api35-afeb1c46-final-collection.png)。
- [存储选项](emulator/api35-d0663b3e-scoped-storage.png)分别解释缓存上限和大文件询问。[限额输入](emulator/api35-d0663b3e-scoped-limit-dialog.png)填入 1200000，超过 1048576 MB，[竖屏显示范围](emulator/api35-d0663b3e-scoped-limit-high.png)，切换[短横屏](emulator/api35-d0663b3e-scoped-limit-short.png)后保留输入、错误和取消。[尝试按确认后对话框仍在](emulator/api35-afeb1c46-final-limit-invalid.png)，[取消后保持原值](emulator/api35-afeb1c46-final-limit-old.png)。另一项[大文件确认](emulator/api35-afeb1c46-final-before-threshold.png)从 300 MB 改为 0，[读回不再询问](emulator/api35-afeb1c46-final-off.png)后[恢复 300 MB](emulator/api35-afeb1c46-final-300.png)。对需要暂存的 PDF 区分空间不足、超限和传输不完整。该错误分支有预算单测，未在真机填满存储。
- API 35 在 6 个旧版封面工作目录各放一份临时副本或解包图片，大小依次为 1、2、4、8、16、32 KiB，另用 9 KiB 模拟正在处理的封面、阅读页及封面临时文件。`afeb1c46` 版[显示 0 B](emulator/api35-afeb1c46-final-cover-scope.png)，[确认](emulator/api35-afeb1c46-final-cover-before.png)和[清理](emulator/api35-afeb1c46-final-cover-missed.png)后仍有 63 KiB。保留现场安装 `f061b1cc` 后，[显示 63.0 KB](emulator/api35-f061b1cc-workcheck-cover-scope.png)，[说明将清除旧副本](emulator/api35-f061b1cc-workcheck-cover-before.png)，[清理](emulator/api35-f061b1cc-workcheck-cover-count.png)后[回读 0 B](emulator/api35-f061b1cc-workcheck-cover-cleared.png)。6 份文件均已移除，9 KiB 全部保留，下载卷摘要仍为 `3e981b34` 开头。新建封面时临时副本按请求隔离，用完清理。进程被系统强停时仍可能留下工作目录。

### 从 61c958c 构建的跨卷复验包

版本 `0.7.0-dev-85`，SHA-256 为 `31c6a0286eded7af114fd3052b4f103c284987e375329ab65ee8987e74a8a40e`。Android 8.0、14 和 15 都从已有调试包保留数据升级并回读相同摘要。

- Air 3 Pro 打开[库](device/air3pro-31c6a028-verified-library.png)和[系列](device/air3pro-31c6a028-verified-series.png)，能看到上一个包留下的第 11 卷 8/64。点[定位](device/air3pro-31c6a028-verified-locate.png)，第 11 卷有边框，下面的目录序号、页码和书名吻合。
- API 26 仍无 WebView，[冷启动](emulator/api26-31c6a028-verified-cold.png)为简中。通过[单账号书库](emulator/api26-31c6a028-verified-library.png)进入[系列](emulator/api26-31c6a028-verified-series.png)，点继续阅读。[卷 1 第 1 页](emulator/api26-31c6a028-verified-open.png) → [第 2 页](emulator/api26-31c6a028-verified-next.png) → [第 1 页](emulator/api26-31c6a028-verified-back-page.png) → [退出](emulator/api26-31c6a028-verified-return.png)。三张整页截图均用图内数字和页脚双重核验。
- API 35 在[下载](emulator/api35-31c6a028-verified-downloads.png)、[收藏](emulator/api35-31c6a028-verified-collections.png)和[删除确认](emulator/api35-31c6a028-verified-confirm.png)核对同一账号。取消后查看[来源管理](emulator/api35-31c6a028-verified-management.png)。将大文件缓存确认设为 0，[看到关闭提示](emulator/api35-31c6a028-verified-off.png)，保持启动清理的设置不变，再[恢复 300 MB](emulator/api35-31c6a028-verified-restored.png)。
- 将 API 35 的合成服务切成 503。从[已下载的系列](emulator/api35-31c6a028-verified-available.png)展开[第 3 卷](emulator/api35-31c6a028-verified-offline-list.png)，整页核对[第 16 页](emulator/api35-31c6a028-verified-offline-open.png) → [第 17 页](emulator/api35-31c6a028-verified-offline-next.png) → [回到 16](emulator/api35-31c6a028-verified-offline-back.png)。[退出](emulator/api35-31c6a028-verified-offline-return.png)时有待传第 16 页，服务器原值也是 16。恢复服务再打开，[第 16 页](emulator/api35-31c6a028-verified-offline-recovered.png)、本机和服务器一致，待传标记消失。该次日志显示 GET 200，没有多发 PATCH。文件摘要仍为 `3e981b34` 开头。

## 跨卷连续翻页

两轮都在 Air 3 Pro 同一个合成账号的「光线事务所」系列进行。每轮前 3 卷各读 64 页，第四卷读 8 页。从系列打开第 1 页，连续发送 196 次 `KEYCODE_PAGE_DOWN`，每到末页点菜单中的「下一章」，共跨卷 3 次。测试前确认所选 4 卷均无本机和服务端进度，服务日志中尚无这些卷的页面 GET。单页竖屏、正色、无裁切，Wi-Fi 开启，USB 连接，电池服务报告未外接供电。服务端经反向端口提供，未模拟公网延迟。

1. 逐页核对顶部卷号、中间页号像素和下方位置标记，像素核对方法见[核对脚本](../../../tools/check_qa_chart.py)。另在每卷首页及 8 的倍数读取 Android 可访问性树核对页脚。每轮共 29 次页脚和内存抽样。保留 8 张首尾原图，其余记录 SHA-256。CSV 中的 `relative_s` 是采样操作的相对时间，包括界面树读取、截图和卷间核对的开销。
2. 使用当前调试进程的 `MinkonFrame` 标签，将重复采集的日志按时间、事件类型和耗时去重。对应页面切换到提交帧的应用内时长，排除操作脚本和截图耗时。单独列出开卷、预取命中翻页和跨卷加载。中位数取排序后的中间值，P95 取第 ⌈0.95 × n⌉ 个值。不用这些数据推断墨水屏物理刷新完成时间。
3. 以点卷前和回到系列后的服务日志行为界，页面 GET 含预取，统计进度写回和其余请求。退出后分别核对本机日志和合成服务的页码、完成状态及待传项。

### 第一轮

`8da550f`，[逐页记录](air3pro-afeb1c46-turns.csv)。[漫画目录](device/air3pro-afeb1c46-final-series.png) → [打开第 8 卷](device/air3pro-afeb1c46-final-begin.png)。系统全局日志阈值为 Info，第 1 页至第 39 页没有调试计时。其后仅为 MinkonFrame 标签启用 Debug，未调整全局日志。每页图像检查均通过，全部在第 1 次采集匹配。

| 卷 | 起点 | 终点 | 本机与服务器 |
| --- | --- | --- | --- |
| 8 | [第 1 页](device/air3pro-afeb1c46-final-vol8-p1.png) | [第 64 页](device/air3pro-afeb1c46-final-vol8-p64.png)，[菜单](device/air3pro-afeb1c46-final-end8.png) | 64/64，已读 |
| 9 | [跨卷](device/air3pro-afeb1c46-final-start9.png)，[第 1 页](device/air3pro-afeb1c46-final-vol9-p1.png) | [第 64 页](device/air3pro-afeb1c46-final-vol9-p64.png)，[菜单](device/air3pro-afeb1c46-final-end9.png) | 64/64，已读 |
| 10 | [跨卷](device/air3pro-afeb1c46-final-start10.png)，[第 1 页](device/air3pro-afeb1c46-final-vol10-p1.png) | [第 64 页](device/air3pro-afeb1c46-final-vol10-p64.png)，[菜单](device/air3pro-afeb1c46-final-end10.png) | 64/64，已读 |
| 11 | [跨卷](device/air3pro-afeb1c46-final-start11.png)，[第 1 页](device/air3pro-afeb1c46-final-vol11-p1.png) | [第 8 页](device/air3pro-afeb1c46-final-vol11-p8.png)，[退出](device/air3pro-afeb1c46-final-after-turns.png) | 8/64，在读，无待传 |

- 158 次卷内翻页有回调，全部为已准备页，中位数 48 ms，P95 为 81 ms。跨卷 3 次为 289、223、240 ms。操作采样间隔中位数 1899 ms，含截图等开销。
- 共 277 次请求，246 次 GET 200，31 次 PATCH 204。页面请求 202 次且没有重复路径，最后 2 页为预取。PSS 中位数 407150 KiB，P95 为 409763 KiB，最大 413727 KiB。电量 54% 至 52%。
- 进程累计图形统计显示 896 帧中有 650 帧被系统标为卡顿，P50 为 46 ms，P95 为 150 ms。统计包含启动、书架和菜单，不能直接归因于翻页。该进程在读取日志时没有崩溃记录。

### 第二轮

`61c958c`，[逐页记录](air3pro-31c6a028-turns.csv)。从[第 12 卷](device/air3pro-31c6a028-verified-begin.png)开始。200 页的图像均在第 1 次采集通过，29 次页脚核对通过。退出后四卷的本机读数、完成状态均与服务端相符，没有待传项。

| 卷 | 起点 | 终点 | 本机与服务器 |
| --- | --- | --- | --- |
| 12 | [第 1 页](device/air3pro-31c6a028-verified-vol12-p1.png) | [第 64 页](device/air3pro-31c6a028-verified-vol12-p64.png)，[菜单](device/air3pro-31c6a028-verified-end12.png) | 64/64，已读 |
| 13 | [跨卷](device/air3pro-31c6a028-verified-start13.png)，[第 1 页](device/air3pro-31c6a028-verified-vol13-p1.png) | [第 64 页](device/air3pro-31c6a028-verified-vol13-p64.png)，[菜单](device/air3pro-31c6a028-verified-end13.png) | 64/64，已读 |
| 14 | [跨卷](device/air3pro-31c6a028-verified-start14.png)，[第 1 页](device/air3pro-31c6a028-verified-vol14-p1.png) | [第 64 页](device/air3pro-31c6a028-verified-vol14-p64.png)，[菜单](device/air3pro-31c6a028-verified-end14.png) | 64/64，已读 |
| 15 | [跨卷](device/air3pro-31c6a028-verified-start15.png)，[第 1 页](device/air3pro-31c6a028-verified-vol15-p1.png) | [第 8 页](device/air3pro-31c6a028-verified-vol15-p8.png)，[退出](device/air3pro-31c6a028-verified-after-turns.png) | 8/64，在读 |

- 开卷一次。点击至界面反馈为 728 ms，页表就绪为 839 ms，图片就绪为 1243 ms，首张图像的帧提交为 1262 ms。196 次卷内翻页均为已准备页，中位数 51.5 ms，P95 为 69 ms，范围 39 至 101 ms。3 次需要加载的跨卷为 335、215、270 ms。间隔中位数 1909 ms，有跨卷停顿，未覆盖快速连按。
- 共 275 次请求，245 次 GET 200，30 次 PATCH 204。页面请求 202 次，前 3 卷各 64 次，最后一卷 10 次，无重复路径。PSS 中位数 408478 KiB，P95 为 410961 KiB，最大 411717 KiB。第 12 至 14 卷末页分别为 403246、404239、405497 KiB。第 15 卷首页降至 368977 KiB。结束时电量 50%。
- 系统在进程累计 888 帧中标出 632 帧卡顿，P50 为 46 ms，P95 为 150 ms。当前进程的日志没有崩溃记录。两轮覆盖的卷和计时区间不同，不能据此比较版本快慢。下一步需分开记录书架、阅读器和菜单，用发行配置定位长帧。

## 休眠唤醒与保留画面的误触

### 在第 15 卷复现

1. `31c6a028` 返回系列后点继续阅读，[第 8 页](device/air3pro-31c6a028-verified-resume-eight.png)图中数字和页脚一致。此时第 9、10 页已预取，第 11 页没有缓存。只让合成服务返回 503，发送一次系统休眠键。状态由 Dozing 变为 Asleep，两次按键间隔约 24 秒，未验证长时间深睡。
2. 唤醒后仍是[第 8 页](device/air3pro-31c6a028-verified-awake-eight.png)。[第 9 页](device/air3pro-31c6a028-verified-awake-nine.png)和[第 10 页](device/air3pro-31c6a028-verified-awake-ten.png)都能显示。再翻一页，[顶部显示第 11 页加载失败](device/air3pro-31c6a028-verified-awake-miss.png)，保留的图和页脚仍为 10。本机基线与服务器均为 8，待传为 10。
3. 屏幕上只有顶部重试。压缩树也只有这一个。普通控件树还有一个位于中央的重试和下方的 WebView 按钮。点中央原本应打开阅读菜单，实际[仍是原画面](device/air3pro-31c6a028-verified-miss-center.png)，日志新增第 11 页 GET 503。长按保留画面的非按钮区还能打开[图片操作](device/air3pro-31c6a028-verified-miss-long.png)。只点了系统返回，[未执行任何图片操作](device/air3pro-31c6a028-verified-after-long.png)。
4. 解除 503 后先补传第 10 页。动态定位唯一可见的顶部重试，[第 11 页恢复](device/air3pro-31c6a028-verified-miss-retry.png)。回翻三次至[第 8 页](device/air3pro-31c6a028-verified-eight-back.png)退出，两端为 8/64，无待传。逐页核对了唤醒前后第 8 页、9、10、恢复后的 11 和退出前的 8。

### 第 16 卷验证触摸操作

`e2f812b` 对应 `0.7.0-dev-86`，摘要前缀 `2e5a776f`。保留数据升级。使用同一合成来源中未读过的卷，未提前请求过卷内图片。

1. 从[库](device/air3pro-2e5a776f-touch-library.png)进入[系列](device/air3pro-2e5a776f-touch-series.png)，[定位](device/air3pro-2e5a776f-touch-locate.png)到第 16 卷。服务端预置第 8 页，点继续阅读，[画面为 8](device/air3pro-2e5a776f-touch-eight.png)，首个图像请求为 8，随后为 9、10、7。服务返回 503，设备从 Dozing 进入 Asleep，约 20 秒后唤醒。
2. [唤醒仍在 8](device/air3pro-2e5a776f-touch-awake-eight.png) → [第 9 页](device/air3pro-2e5a776f-touch-awake-nine.png) → [第 10 页](device/air3pro-2e5a776f-touch-awake-ten.png)均通过像素校验。[翻到未缓存的第 11 页](device/air3pro-2e5a776f-touch-awake-miss.png)时仍显示第 10 页。两端基线为 8，待传为 10。普通控件树只剩一处重试，没有 WebView 按钮。
3. 在与上一轮相同的位置[长按 850 ms](device/air3pro-2e5a776f-touch-miss-long.png)，未出现图片操作。再[轻点中央](device/air3pro-2e5a776f-touch-miss-center.png)，菜单正常展开，滑块是 10，待同步和重试均可见。两次操作之间及菜单展开后没有新增请求。
4. 按系统返回退出阅读器。此时发现[系列页码仍是 8](device/air3pro-2e5a776f-touch-miss-closed.png)，[等待后仍为 8](device/air3pro-2e5a776f-touch-miss-shelf.png)，而点继续阅读实际进入[第 10 页](device/air3pro-2e5a776f-touch-miss-reopen.png)。两端基线仍为 8，本机另有待传 10。此问题的修复见下节。
5. 再向前翻到[失败提示](device/air3pro-2e5a776f-touch-miss-again.png)，按 PAGE_UP 退回[正常的第 10 页](device/air3pro-2e5a776f-touch-miss-up.png)。又一次[触发失败](device/air3pro-2e5a776f-touch-miss-repeated.png)后解除 503，[第 11 页可见](device/air3pro-2e5a776f-touch-available.png)。[返回系列](device/air3pro-2e5a776f-touch-after-recovery.png)后显示 11 和未同步。[再次检查](device/air3pro-2e5a776f-touch-shelf-sync.png)后从[第 11 页](device/air3pro-2e5a776f-touch-eleven.png)打开[阅读菜单](device/air3pro-2e5a776f-touch-actual-menu.png)，点立即同步。服务收到一次 PATCH 204，[状态清除](device/air3pro-2e5a776f-touch-manual-sync.png)，[回到系列](device/air3pro-2e5a776f-touch-synced-shelf.png)后双方均为 11，无待传。

### 第 17 卷验证离线返回

`3a6bd26` 对应 `0.7.0-dev-87`，SHA-256 为 `cff0047e24f99ef39a8278fd1eb9415532bb6206da30b46c866389b73c45bd6e`。在真机保留数据升级后回读摘要一致。这个包在请求服务器前，先用本机记录更新当前系列的完整目录。保留原来的服务器数据，避免把上一次临时显示的页码反复当作来源。按账号、系列、排序和筛选区分目录。没有完整目录时保留初次加载失败提示。

1. [书库](device/air3pro-cff0047e-return-library.png) → [系列](device/air3pro-cff0047e-return-series.png) → [定位第 17 卷](device/air3pro-cff0047e-return-locate.png)。同样由服务端预置第 8 页，事前没有图片 GET。打开[第 8 页](device/air3pro-cff0047e-return-eight.png)时依次请求第 8、9、10、7 页。
2. 保持设备唤醒，合成服务返回 503。[第 8 页](device/air3pro-cff0047e-return-offline-eight.png) → [第 9 页](device/air3pro-cff0047e-return-offline-nine.png) → [第 10 页](device/air3pro-cff0047e-return-offline-ten.png)均通过像素核对。[第 11 页失败](device/air3pro-cff0047e-return-offline-miss.png)，轻点中央能展开[阅读菜单](device/air3pro-cff0047e-return-menu.png)，显示 10 和待同步。
3. 系统返回后目录请求为 503，[封面和续读栏均为 10/64](device/air3pro-cff0047e-return-miss-shelf.png)。点右上方的重试，[请求再次失败但仍为 10](device/air3pro-cff0047e-return-failed-retry.png)。[继续阅读](device/air3pro-cff0047e-return-reopen.png)经图内数字核对为 10。本机待传 10、基线 8，服务端为 8。上述操作没有把 8 或未显示的 11 写回。
4. 再向前翻页，[正在加载](device/air3pro-cff0047e-return-retry-ready.png)时无可点的重试按钮。等到[失败提示](device/air3pro-cff0047e-return-retry-shown.png)，恢复服务并点唯一的重试。第 11 页 GET 200，[第 11 页](device/air3pro-cff0047e-return-eleven.png)图和页脚一致。本机待传改为 11，服务端暂为 8。
5. 点[立即同步](device/air3pro-cff0047e-return-manual.png)后显示[同步失败](device/air3pro-cff0047e-return-manual-done.png)，[页面保持 11](device/air3pro-cff0047e-return-recovered-eleven.png)。这次服务没有收到写入。检查时 USB 连接已经重建，反向端口为空。本机仍待传 11，服务器仍为 8。恢复合成服务映射后点[同步失败 · 重试](device/air3pro-cff0047e-return-link-restored.png)，服务收到一次 GET 200 和一次 PATCH 204。[待传标记消失](device/air3pro-cff0047e-return-sync-ok.png)，[返回第 11 页](device/air3pro-cff0047e-return-post-sync.png)，本机和服务端均为 11、未读完。

6. 继续用这一卷，以四组连续按下和松开事件检查快速翻页。每组用一个 Android `input keyevent` 命令发送多个独立的翻页键，约 2.2 秒后用截图和页脚核对该组最后一页。连续前进 3 次到[第 14 页](device/air3pro-cff0047e-return-burst-down14.png)，前进 5 次到[第 19 页](device/air3pro-cff0047e-return-burst-down19.png)，回翻 4 次到[第 15 页](device/air3pro-cff0047e-return-burst-up15.png)，再回翻 4 次到[第 11 页](device/air3pro-cff0047e-return-burst-up11.png)。4 个落点均正确，未逐帧检查组内过渡。图像请求为 14 至 21 各一次，2 次 PATCH 204。[返回系列](device/air3pro-cff0047e-return-shelf-final.png)及两端读回都为 11/64，无待传。

同包从[设置](device/air3pro-cff0047e-return-settings-home.png)打开[存储](device/air3pro-cff0047e-return-storage.png)，核对简中缓存上限、大文件提示和[封面清理范围](device/air3pro-cff0047e-return-storage-scope.png)。点[取消](device/air3pro-cff0047e-return-storage-end.png)后设置未改。删除缓存和故意破坏下载等测试仅在隔离环境进行。

## 构建与检查

- `3a6bd268dc077abb7ed5b21c8d15a7ac3e7612ed`，`app.minkon.reader.debug`，versionCode 25，minSdk 26，targetSdk 36，59,021,299 字节。验签、ZIP 校验和 SHA-256 回读通过，14 个原生库均为 arm64-v8a。设置工具调试版 1.2（3）也已构建。
- JDK 17，执行 `./gradlew --offline --console=plain :core:common:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a`。95 个测试套件共 520 项，应用 498 项、公共模块 22 项，无失败、错误或跳过。另有版本文案 3 项、文件历史 2 项、合成服务 13 项和图中页码校验 3 项，合计 21 项通过。
- 运行交接文档同步及检查、版本检查和 Git 差异检查。0.7 保持开发状态，公开链接仍指向 0.5.2。只做过本地调试包升级，本轮没有构建或发布正式版。
- 模拟器专项测试对应上文列出的各个包。-87 只在 Air 3 Pro 上做了针对性复验。两轮各 200 页均使用更早的开发包。-87 的快速翻页另计，不能合并为同一性能样本。
- 设备恢复原来源，核对配置摘要、首次安装时间和安装包摘要。正式包为 0.5.2，首次安装时间 2026-11-29 15:48:32，调试包首次安装时间 2026-12-12 16:44:02。屏幕为 1440 × 1920、320 dpi、字号 1.0，旋转值 0、自动旋转 1。临时日志标签已恢复原值，adb 反向端口为空，回到桌面后设备状态为 Asleep，电量 47%。合成服务与模拟器已关闭。

## 仍待处理

- `:app:lintDebug` 任务执行完毕，XML 仍报告 6 项错误、327 项警告和 20 项提示。没有缺失翻译的错误。4 项错误来自通知权限，Android 13 起没有权限时现有代码直接返回。另有 1 项全包查询和 1 项相机特性提示。用 aapt 查该 APK，没有相机和通知权限，存在用于模型插件等发现的全包查询权限。发版前复核这些能力及声明，不能按 Lint 全部通过处理。
- 物理残影、面板波纹方向、实体按键与长按手感、长期休眠及耗电需要现场验证。合成图的应用帧计时不能代表真实扫描件或面板刷新。还缺其他品牌、真实彩墨、ARMv7、TalkBack 和正式签名构建对照。
- 保留同一书号、页数和图片地址而无版本标识的换版仍可能读到旧图。服务器不支持条件写入时仍有并发窗口。未知长度但正常结束的截断响应、强停后的暂存目录、存储不足、真实 NAS 和跨版本恢复需要单独验证。
- 正式包升级、干净安装和发布流程按[路线图](../../roadmap.md)继续。现有证据不足以通过 1.0 发布验收。


## 截图与构建对应

共 465 张原始 PNG。[文件清单](captures.csv)包含像素尺寸、截图 SHA-256 和完整 APK 摘要。相同版本后缀的中间包使用摘要区分。

| 文件名前缀 | APK SHA-256 | 截图数 |
| --- | --- | ---: |
| `526241c2` | `526241c20948eab59126e6a14f2c2b4e0cf1921d8141532d2402d7ecaf6fb767` | 10 |
| `305e8cc9` | `305e8cc9ca78d20838e1ef7398c0322053b2ecd9b039916874644b567a0f2b3d` | 1 |
| `a77a4036` | `a77a4036c88eac9f049fd4fe981d833dd83de28603fd1f8661648a40fe73c40f` | 7 |
| `5921aa09` | `5921aa09d76bfd7644289b2d52fff2e33937b9bf233f97ce9ffb47dda003c831` | 17 |
| `5b22f638` | `5b22f6382b9b43ca6b338e2c3305e2e99815a9b3fe601e7e78f78af27a6cdf08` | 4 |
| `f9d62980` | `f9d6298094de1ca26d66460fb3e59d137351cdb1c51c08c503c01d5b403f1122` | 16 |
| `fd02cf2c` | `fd02cf2c61e53f35f951ef2aedbc288bb28222502e1f58186770932c8e258e4b` | 8 |
| `3204db36` | `3204db36baa5dd38a81739bdd015a4521a6899e106e8a923c4d3241e68c9eb91` | 7 |
| `088d0190` | `088d019021e0aa0c146c9ec86a0af0bcca3a255dad0413f4f5150bd9af818947` | 6 |
| `ade3a6cc` | `ade3a6ccdee700c4e4335fd7ba1de7b3a41739dc563da4f17c5326052a4c69a9` | 3 |
| `a3036a15` | `a3036a15377f0dde5c644d65553ca2198527e575aa6d163118a0a450bcbd13ce` | 8 |
| `4f1f9494` | `4f1f94943c51383e884210fa7ca7ad31aea177de77fcfe73d4afdf31f298d377` | 10 |
| `c969827f` | `c969827f5d487bc7fd20c161fb4e27840462b09dd534896b8b964ec35b6794f0` | 1 |
| `93b279a9` | `93b279a9b1a92ec3902b63381be9594258c681250709e4c420b8c9c91ac4a52b` | 8 |
| `2f256a2a` | `2f256a2a6aa0c9511338fca6489857350b8f41f5963da20bfc39d2ac1a6bdbcf` | 6 |
| `2322426f` | `2322426f49e187f097c0a6430887529eda141d72ae2fe519f982dc7139887354` | 17 |
| `03dfef23` | `03dfef23bc94ab2d92bdc630c247dc4b5c6a84bd7bc054a3bb983225852901b2` | 17 |
| `3fa58b0c` | `3fa58b0c7515af901fe0ae7c299dd87b2081dcf5ac69b21764fb1cbaf043e6a1` | 5 |
| `42dcc086` | `42dcc086e70144f5765a66bac1db4c1faeb506ed23d101e8424983c3b6e280a5` | 20 |
| `a8b30e49` | `a8b30e492820e8a405cdb5cf759c2a8078e747f58e39cc1a33b7e67581f13b94` | 19 |
| `5dba0f82` | `5dba0f8287734cddbb84814bb3c7ca2e097b48ae908f94de4c6350d8ad4d592c` | 7 |
| `84178dfd` | `84178dfd3c20791724e5303ca6e618eefac1bf2af099b131c8db32da4c461300` | 13 |
| `b8fd843a` | `b8fd843ad0102560fa8838d08150e3c2a1a52d4fd35a0d553252274d22be90d0` | 23 |
| `bf909304` | `bf90930414428d637af78c422229ea261e1473e752adde14b7c93f31ebfe6113` | 6 |
| `3f98dc0d` | `3f98dc0d0efcd0cc8899291a3737ff1f361e77c877be979ed935f58e6e3bf208` | 8 |
| `2dcb19b4` | `2dcb19b4ba41b4de7c5fe535d653acf7d0e3787e3131d25d97bbb1b238ab51ef` | 16 |
| `89bc9194` | `89bc9194ea59c58263ab4216722d57781b0f858afa43d2e35cd44c41c9a993ee` | 9 |
| `930f9ecf` | `930f9ecff0a7b8dc047de476966eb8ec20c0905089dbd3052432cb021c2e21d6` | 1 |
| `d9d45906` | `d9d459067ab0168bb2591ec2105f2e3ef0348dbc16ccd5b62220238a13b7b603` | 24 |
| `fdd94d7f` | `fdd94d7f166941b9bfeba8c4fb59f0bb438b9a025dc482ee3f6330f58325fce6` | 19 |
| `d0663b3e` | `d0663b3e06b8ee6226d4b07816aa0181dcccf9cccba512218908912360c9add7` | 11 |
| `afeb1c46` | `afeb1c46992c2c4921b46ca3b1dae761b525b7b9b1dea5b526b051f5364d0b14` | 32 |
| `f061b1cc` | `f061b1cc0e5dede0e2546c5028bb0a6037e8196ae90a4168c1e0c1a482081bb8` | 4 |
| `31c6a028` | `31c6a0286eded7af114fd3052b4f103c284987e375329ab65ee8987e74a8a40e` | 49 |
| `2e5a776f` | `2e5a776ff2f316b90c28d6bcd94aa2cbfbb30d4f7203b647122c5e68a408ad75` | 23 |
| `cff0047e` | `cff0047e24f99ef39a8278fd1eb9415532bb6206da30b46c866389b73c45bd6e` | 30 |
