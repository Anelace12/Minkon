> 历史归档，取自 `v0.4.0`（`3916c4c`）的 `docs/air3pro-optimization-plan.md`。正文仅调整相对链接。以下任务、权限和验收均以当时版本为限，当前工作请读[项目手册](../../AGENTS.md)与[本轮交接](../air3pro-optimization-plan.md)。

# Minkon Air 3 Pro 优化计划与实测进度

> 本文件用于实时记录针对掌阅 Air 3 Pro 的优化规划、改动进展、已通过的测试与真机对照数据，便于跨会话接续。
> 实机测试红线：
> 1. **绝不动用或覆盖设备上的原始正式包 `app.minkon.reader`**；所有调试构建仅安装至 `app.minkon.reader.debug`；
> 2. 真实书库采样仅限打开 **「样本 A」** 或 **「样本 B」**；
> 3. **禁止在「最近」页复用固定坐标点击**（开卷返回后最近列表会按阅读时间重排）；每次开卷前必须先 `uiautomator dump` 动态匹配且仅允许与本地授权清单中 A、B 标题匹配的节点，未匹配立即中止。

## 0.4.0 发行基线

本轮以已验收的阅读设置继承值改动 `b435a8b` 为功能基线，阅读器版本为 0.4.0（versionCode 21），沿用设置工具 1.2。0.3.1 各候选的功能汇入本次正式版。发布构建、真机安装和附件复核以本轮签名通用 APK 为准。[0.4.0 发行说明](../../release-notes/v0.4.0.md)

## 最近一次 UI 改动 · 阅读设置显示继承值

Air 3 Pro 使用者反馈刷新看起来正常，打开阅读菜单的「阅读模式 → 本册」时，两组选项均只标记「跟随本系列」，无法辨认实际阅读模式和屏幕方向。本轮将两项生效值分别显示在各自选中的继承项上。本系列跟随全局时也显示对应值。阅读模式取自阅读器运行时解析，包含自动条漫判定；屏幕方向使用已解析的方向策略。用户反馈未区分水波纹方向、全刷和残影三项观察。

本轮在 `1e33f26` 基础上构建独立 ARM64 Debug，SHA-256 为 `79d940c7fdbf592055c793a6cbdd96d814241d14eba4d5103a239a74b729c9f7`。ARM64 CI 命令通过，180 项单元测试均通过。本地副本在 `dist/phase3-reader/inheritance-79d940c7/`。下方已签名的 rc6 是上一轮包。[实机前后对照与英文窄屏验收](../ui-qa/phase3/README.md#阅读设置--本册显示继承值)

## 此前交接 · 0.3.1-rc6 签名候选（12 月 2 日晚）

候选提交 `68dfda4` 包含阅读设置弹窗旋转修复。全局自动设置在阅读视图恢复后展开对应面板；等待期间可以手动选择分页或条漫。已选择的面板，以及显式收起的状态，在视图就绪后继续保留。新增用例覆盖视图为空、就绪和等待期间的手动选择。

在独立工作树运行 ARM64 CI 命令，180 项单测通过，0 失败、错误或跳过。随后按默认配置构建 R8 Release。通用阅读器为 `app.minkon.reader`、`0.3.1 (20)`、最低 API 26、目标 API 36，含 ARM64 和 ARMv7。APK 内的原生库及资源文件（`lib/`、`assets/`）清单与 rc5 一致，包含开源许可证。已校验阅读器、设置工具的发行证书 SHA-256 为 `c3187365bf09fea42b7e9fe61e4af2fe3bcadd36eb5d45b689921792591c62db`。本地交付目录为 `dist/v0.3.1-rc6/`，含校验和及包验收记录。

| 候选附件 | SHA-256 |
| --- | --- |
| 双 ABI 阅读器 `Minkon-0.3.1.apk` | `0b4133845efb0445e4294182ffdf4f554119e42642ac43a3467a2f1836552e16` |
| 真机独立安装 `Minkon-0.3.1-arm64-debug.apk` | `cd0119dbc34570553e9866200452167b4724f42357b9da64f86e87108e35d8c6` |
| 沿用设置工具 `Minkon-Settings-1.2.apk` | `ebb5b2ea01638cc42c32db0291a7894299e9ee04ed121bf7157f5b1e96ca5218` |

Air 3 Pro 独立 Debug 的全局自动条漫、本册显式分页和全局收起均通过 0° → 90° → 0°，每个场景各两次 Activity 重建。11 → 12 → 11 的首尾页图指纹一致，全刷按钮可操作，测试窗口两类 SmartOS 告警和应用崩溃均为 0。来源、页码、本册模式和系统旋转已复原。实体面板的水波纹方向、全刷观感与残影仍待目视。API 35 ARM64 模拟器使用上述签名通用包，通过 0.3.0 覆盖升级、干净安装以及阅读设置横竖屏往返；ARMv7 仅验证打包。本轮候选仅在本地验收。[rc6 真机与模拟器记录](../ui-qa/phase3/README.md#rc6--旋转与安装回归)

## 此前交接 · rc5 旋转回归与 Debug 修复（12 月 2 日晚）

Air 3 Pro 上两次复现 rc5 在阅读设置打开时转横屏导致弹窗消失。根因为阅读 Activity 重建后，章节加载状态的初始空闲值会关闭当前弹窗。本轮基于 `d18103a` 修复，空闲状态只清除加载弹窗。ARM64 全套 179 项单测通过，修复版 Debug SHA-256 为 `235f46e5573b05d09895a5a416fb31eab7a90d997f63ceca137bcffcf0bf7b2b`，本地副本在 `dist/phase3-reader/rotation-235f46e5/`。

同机复跑两轮横竖往返，本册显式分页、全局收起与条漫默认展开均通过。两版翻页与全刷入口通过，实体面板观察仍待完成。已发行的正式版仍为 0.3.0；归档的 rc5 签名 Release 含上述缺陷，后续发布需基于含修复的提交重新构建和验收。[本轮截图与测量记录](../ui-qa/phase3/README.md#air-3-pro-真机--打开设置时旋转)

## 此前交接 · Phase 3 与 `0.3.1-rc5` 候选（12 月 2 日）

Phase 1+2 已按本轮口径结项，Phase 3 在 `codex/phase3-reader` 完成并与 `0.3.1` 合并收尾。在 `b24fad9` / `6e99d16` 基础上，`8e8b65a` 与 `6af630c` 完成了审阅收口并交付了最终双 ABI 签名 Release 候选 `dist/v0.3.1-rc5/`：

1. **审阅修复（`8e8b65a` + `6af630c`）**：提升黑白墨水屏章节列表 `readProgress` 对比度；修正 `ReadingModePage` 全局快捷芯片点击收起、范围切换及旋转/viewer 延迟恢复（`null → WebtoonViewer`）时的状态保持；为 `PageJumpDialog` 越界输入补充 `supportingText` 提示（4 份 `phase3_page_jump.xml`）；`ChapterListDialog` 仅在非 Komga / 非本地来源时按需获取上游 `DownloadManager`；新增 [Phase3ReviewFixesTest.kt](../../app/src/test/java/eu/kanade/presentation/reader/Phase3ReviewFixesTest.kt)（7 项全过）。
2. **发布文档同步**：`release-notes/v0.3.1.md` 与简/繁/英三份 `changelog_release.xml` 已合并 Phase 1+2+3 更新条目。
3. **干净构建与签名校验（`dist/v0.3.1-rc5/`）**：
   - 独立干净 worktree（`6af630c`）执行 ARM64 CI 命令：`tests=177, failures=0, errors=0, skipped=0`。
   - 默认双 ABI R8 Release 构建通过：通用包 `dist/v0.3.1-rc5/Minkon-0.3.1.apk` SHA-256 `7ce203695af7c6785e5e42e15284e58ecb6f40dfbbaba1dd6c4010727efddbe0`；ARM64 Debug 包 `dist/v0.3.1-rc5/Minkon-0.3.1-arm64-debug.apk` SHA-256 `d345b9432f7c4938b00550e78babc69c6c1f120cfe7e3bc7f396fc077d8a76bc`；沿用设置工具 `Minkon-Settings-1.2.apk`（SHA-256 `ebb5b2ea01638cc42c32db0291a7894299e9ee04ed121bf7157f5b1e96ca5218`）。
   - `aapt`、`apksigner` 与 `unzip -Z1` 核验通过：`app.minkon.reader`、`versionCode 20`、`versionName 0.3.1`、`minSdk 26`、双 ARM ABI（`arm64-v8a` / `armeabi-v7a`）、`assets/licenses/` 齐全、无可选 ncnn/QNN 运行时或模型；签名证书 SHA-256 为 `c3187365bf09fea42b7e9fe61e4af2fe3bcadd36eb5d45b689921792591c62db`，与 `v0.3.0` / `rc3` / `rc4` 完全一致。
4. **API 35 模拟器验收（`dist/v0.3.1-rc4/qa/`）**：
   - `v0.3.0 → v0.3.1-rc4` 同签名覆盖升级通过（`upgrade.log`）：弹出包含 Phase 1+2+3 的 `0.3.1` 更新日志，SAF 授权保留，合成 CBZ 续读第 2/4 页，0 崩溃。
   - 黑白墨水屏干净安装复核（`clean.log`）：章节列表 `Current chapter · Page 1 of 4` 高对比显示与页码输入 `0` 显示 `Enter a page between 1 and 4`（点击 `Go` 不关闭）两项通过并归档截图；该轮自动滚动超出了「Paged settings」芯片位置导致后续脚本超时，未完成该轮的模拟器快捷收起与干净安装崩溃缓冲区检查（快捷收起与崩溃检查已在下方 Air 3 Pro 真机复测补齐）。
5. **Air 3 Pro 真机验收 · `0.3.1-rc5`（`6af630c`）**：
   - 在 Air 3 Pro（Android 14 / API 34，`app.minkon.reader.debug`，设备端 SHA-256 与 `d345b9432f7c4938b00550e78babc69c6c1f120cfe7e3bc7f396fc077d8a76bc` 一致；正式包 `app.minkon.reader` 保持 `0.3.0` 未动）使用合成样本 `A-ALPHA-001` 验证：工具栏硬件「全刷屏幕」点按通过、章节列表 `当前卷 · 第 11 页，共 24 页` 高对比显示、页码输入 `0` 与 `25` 均提示 `请输入 1–24 之间的页码` 且 `跳转` 保持弹窗、`10 → 11` 跳转与返回后像素一致、「全局默认」下点击高亮「分页设置」收起且切回「本册」保持收起、正常返回调试版书架；`logcat -d -b crash` 0 崩溃，`logcat` 0 次 `SmartOS page effect unavailable`。记录见 [真机断言](../ui-qa/phase3/device/air3pro-api34-6af630c-checks.json) 与 [Phase 3 界面截图索引](../ui-qa/phase3/README.md)。
6. **待人工门禁**：仍需在 Air 3 Pro 实体面板上现场目视确认水波纹方向、工具栏硬件全刷视觉效果与残影表现，获授权后再合并回 `main` 并打 `v0.3.1` 标签发布。

> 原 `b24fad9` 阶段记录保留如下：Phase 1+2 已按本轮口径结项，原候选和实测记录保留在下文。Phase 3 在 `codex/phase3-reader` 开发，基线为 `c008faa`。Phase 1+2 签名包仍位于 `dist/v0.3.1-rc3/`。

| 工作项 | 状态与依据 |
| --- | --- |
| 黑白阅读控件 | 工具栏、翻页滑轨和缩略图容器使用不透明底色与描边。API 35 黑白模式中在不同灰度背景上抽样，工具栏像素均为白色。320 dp 窄屏截图确认书名可见，页眉页脚按钮在窄屏使用带读屏标签的图标。 |
| 阅读设置与页码 | 单册界面可直达全局分页或条漫控件。4/8/16 级量化共用五档曲线，默认柔和。在八页合成 CBZ 和 PDF 同页上切换柔和／强对比，渲染像素改变，退出重开保持选择。进度条点击当前页码，越界 0、9 均未跳转，有效页码在横向和纵向阅读模式均正确跳到对应图像。 |
| 书签与章节目录 | 弹窗和顶栏共享数据库订阅，按点按顺序写入。章节目录显示当前卷和页码；Komga 分页目录刷新只更新界面，不会把旧响应写回进度日志或覆盖本地已读标记。已验证本地 7/8 页以及双卷合成 Komga 书库：第 1 卷显示 2/4，第 2 卷显示当前卷；添加、删除、跨卷隔离、返回第 1 卷并跳转到已有第 2 页书签均通过。另有快速写入、章节星标和旧网络响应回归。 |
| 操作入口与导航 | 保留可用的自动滚动，批量重试和提速按加载器能力及页面状态显示。合成 Komga 库已逐项点按系列、合集、阅读列表和分区的顶栏返回，均回到相应主页或原选中的列表。新增 17 个资源键已核对简中、繁中和英文。 |

**验收包与证据**。最终提交的干净检出执行本手册的 ARM64 CI 命令，170 项通过，0 失败、错误或跳过。本地 `dist/phase3-reader/Minkon-phase3-arm64-debug.apk`，SHA-256 `86aa61c3431879128be80bc585083fdf4fa6de8c1ff0d8a443174441334b81a2`。在两个隔离的 Android 15 / API 35 ARM64 模拟器上使用本地梯度文件和合成 Komga 书库；功能验证覆盖整合版及 `91e3f33`，`71a6c31` 复核覆盖安装、书签、窄屏顶栏和页码跳转，最终 `b24fad9` 已在同一书库复核顶栏页书签动作：点击后英文标签切到移除当前页书签，重启应用保留，移除后恢复添加标签。日志与截图位于 `dist/phase3-reader/qa/`。未进行实体面板观察，未构建或发布新 Release。下一位接手时优先看本节，再看需要改动的 Phase 3 实现。

[Phase 3 界面截图索引](../ui-qa/phase3/README.md) 收录过程截图、构建对应关系与操作说明，供人工审视和跨 agent 接手。

### Air 3 Pro 真机补测 · 2026-12-02

最终 Debug `b24fad9`（APK SHA-256 见上）已在掌阅 Air 3 Pro / Android 14 / API 34 的独立调试安装上实测。使用已缓存的 24 页合成样本，拒绝 0 和 25，11 → 10 跳转后渲染画面变化，返回 11 后与原截图取样一致。章节目录显示当前卷及 11/24，分页与条漫入口均打开对应面板。临时开启 16 级量化后看到五种曲线，结束时已核对恢复原灰阶设置、来源和页码，设备停在调试版书架。实体面板的残影与刷新方向未现场观察。

已归档 [5 张真机系统截图和 10 张模拟器过程截图](../ui-qa/phase3/README.md)，附设备、构建、操作、观察和可点击原图；[真机断言记录](../ui-qa/phase3/device/air3pro-api34-b24fad9-checks.json) 可复核测试范围。

## Phase 1+2 交接 · 0.3.1 候选验收

分支 `codex/0.3.1-stabilize`，共同基线 `7d62416`。接手先核对 HEAD、工作区及下表，认领后再改动。每次完成实现、得到验证结果或遇到阻塞，更新自己的行；整合负责人更新摘要和下一步。真实样本代号的对应关系仅存本地授权清单。

| 工作项 | 负责人 | 状态、范围与下一步 |
| --- | --- | --- |
| 进度同步 | progress_fix | 已实现。仅保存字符串日志，启动扫描恢复待发页，持久化发送页；暂停、退出和换书按页面记录顺序补发，空闲两分钟由计时器触发。新增 HTTP 请求夹具，断言响应丢失并重建日志后的最终服务端页、PATCH 数以及外部冲突。生命周期排队和 120 秒时限另有虚拟时钟测试，已通过干净检出单测。 |
| 翻页与全刷 | pager_fix | 已实现。排队预取在选中后按可见页优先派发，复用已开始的传输。磁盘页逐出后读取会重新排队。自动全刷遵循开关与原有间隔，工具栏手动全刷独立触发。新增队列、磁盘重读和全刷节奏单测，单元回归与实机对照已完成。 |
| 原生缩放 | native | 已实现条带缓冲预分配、尺寸和乘积校验及异常回退。主机 ASan/UBSan 已通过 2048×3072 → 1536×2304 不透明／半透明缩放、并发输出一致性、条带分配故障注入后的输出保护和下一次调用恢复，以及超大采样计划拒绝。主机模拟 JNI 框架另验证带行填充的输入和输出、OOM 返回原位图并解锁和回收、全黑不透明输出及非有限倍率。 |
| 升级、连接与图标 | 整合负责人 | 已通过连接轮换与图标单测，模拟器升级已验证。升级按保存的周期调度备份，凭据与原始配置一起发布，DEV 与正式图标分开断言。 |
| 验收与发行 | 整合负责人 | 当前候选代码 `a9484d9`，已修复首次开卷的同步下载管理器开销，162 项单测全绿。此前对照包为 `2950181`，中间验收包为 `c70137c`。独立测试包与签名包的实测状态见「当前候选」。 |

12 月 2 日稳定化前复跑下文 ARM64 CI 命令，138 项中 137 通过，DEV 图标与 StartupArtworkTest 的旧断言冲突。对应工作区 Debug APK 的 SHA-256 为 `64cbe00c5d5883a1bcb5eda7696838dc35a3b557ed88eeb1de8395ad4ee7a6df`。下文合成 A/B 为前期数据，真实库候选对照待测。

第一轮修复后，当前工作区 ARM64 整合命令通过（147 项，0 失败），图标回归已关闭。随后增加延迟 PATCH、调度时序和连接轮换用例，提交 `3a8b858` 的干净 ARM64 CI 通过 151 项。正式 R8 构建发现 DCERPC 的非 Android RPCSID 方法引用 java.rmi.MarshalException，已按类限定规则；同时修正旧版严格 JSON 解码发送中记录的兼容性，提交 `1beaca0` 的干净 ARM64 CI 通过 151 项。随后补上双后台请求占满时的已逐出当前页调度回归，重新构建验收包。

### 上一候选 2950181 的构建与验证

- `2950181`：在独立干净检出按下文 ARM64 CI 命令构建，152 项通过，0 失败、错误或跳过。ARM64 Debug APK SHA-256 为 `dac45da5618a68c3f718180cdd3facf0b97d895dda182899b5479744b01b8aaf`。
- 同一提交执行 `./gradlew :app:assembleRelease :settings-entry:assembleRelease --offline` 通过。已用 aapt、apksigner、ZIP 内容及 SHA-256 核验正式包名、20 / 0.3.1、最低 API 26、ARM64 + ARMv7、许可证及与 v0.3.0 的签名一致性。通用 APK SHA-256 为 `55988d7f43cf48569178734ec9c91bd18d1bae6956545d3fb00bd33194bd6a5f`，复用设置工具 1.2 的公开附件。候选包与校验清单位于本地 `dist/v0.3.1-rc/`。
- API 35 隔离模拟器已通过同签名升级与干净安装，见下文 0.3.1 模拟器记录。Air 3 Pro 独立 Debug 安装已完成配对采样，结果见下文。

### 12 月 2 日早间性能定位（已完成）

旧脚本从主机发起点按，每 200 ms 查询一次窗口，命中后再查询一次才停止计时。新实验将设备侧输入标记、系统生命周期事件、应用的开卷阶段与首图帧回调分别记录。空白页、错误页或跨页后不在原始起点的试次排除。全部诊断仅使用独立 Debug 安装，测后已核对设备恢复候选 Debug APK（SHA-256 见上），授权样本回到 3/73，再退出到书架。诊断标志和阶段文件已清除，正式安装未参与。

#### 冷开卷的可复现原因

0.3.0 在启动时预热下载管理器；0.3.1 将其改为按需初始化。[初始化入口](../../app/src/main/java/eu/kanade/tachiyomi/di/AppModule.kt) 中删除的预热在 Komga 阅读路径上仍有同步消费者，[ReaderViewModel 构造函数](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt) 的默认参数会在首次创建模型时取得 DownloadManager。配对诊断包各 1 次冷开、2 次暖开，同页的两次进度日志读取所在区间仅用 1–3 ms。进一步用**同一候选诊断 APK**依次关闭、开启、开启、关闭后台预热，每次强停并从书架动态选回同一册和同一页。

| 设备侧时间（ms） | 预热关，两次 | 预热开，两次 |
| --- | --- | --- |
| 阅读器创建模型时获取下载管理器 | 85、86 | 1、1 |
| 从安装阅读叠层到模型就绪 | 128、126 | 50、45 |
| 输入标记到系统 onResume | 669、678 | 588、584 |
| 应用开卷到阅读窗口获焦回调 | 930、948 | 844、836 |
| 应用开卷到首图帧提交回调 | 1532、1558 | 1483、1475 |
| 系统报告的书架 Activity 启动时长 | 2696、2635 | 2887、2696 |

预热将 106、148 ms 的组件构建移到后台，首次开阅读器时不再同步支付其中约 85 ms。由此可归因冷开卷的一部分，原来的主机读数 +266 ms 不能全部归给该组件。书架启动两次一组，预热组中位数较高约 126 ms，尚不足以确定净收益。原包交错复测与单变量实验的计时起点、样本量不同，应在各自组内比较。数据见本地 `air3-cold-prewarm-trace.json`、`air3-cold-*-stages.txt`，原始目录为 `dist/v0.3.1-rc/qa/`。

#### 原调试包交错复测

同一台 Air 3 Pro、既有配置及磁盘缓存，授权实库同册第 3/73 页。按候选、基线、基线、候选四块采样。每块首次开卷前强停应用并等待书架就绪，随后在同进程内再开两次。基线与候选各有 2 个冷进程样本、4 个暖进程样本；“冷”指进程首次开阅读器，不代表页图或磁盘缓存冷。下表时间相对设备输入标记，主机轮询计时单列，单位 ms，中位数。

| 模式 | 基线／候选主机获焦 | 基线／候选系统 onResume | 基线／候选系统窗口首次绘制事件 |
| --- | --- | --- | --- |
| 进程首次开卷 | 862／905 | 544／650 | 732／841 |
| 同进程再次开卷 | 626／643 | 341／339 | 506／478 |

原脚本的实库 +266 ms 在本轮未复现。同批未改动 APK 进行 4 组各 8 次往返翻页，按 Flags=0 的记录每版各 48 帧。基线／候选从 IntendedVsync 至 FrameCompleted 的 P50 为 48.1／43.5 ms、最近秩 P95 为 111.5／85.5 ms；超过固定 50 ms 的帧为 23／10，各自超过所记录 FrameDeadline 的帧为 29／27。原始文件为本地 `air3-open-trace.json`、`air3-turn-*-frames.json`（均在交付目录的 qa 子目录）。本轮的小样本未见候选端普遍变慢。

#### 翻页的两个单变量对照

同一候选诊断包、同一书页，依次按默认、电量缓存、强制硬件层、默认四组测量，每组 16 次操作、48 帧。系统报告的 Janky frames 分别为 37、31、33、29。电量缓存将单次取电量的中位开销从 1 ms 降至 0 ms，但选中已准备页到提交的中位数为 60、65、63.5、62 ms，未显示缓存电量带来翻页收益。四组实际都使用硬件层，故当前设备设置不能用“取消硬件层”解释变化。两次默认组自身相差 8 帧，在这一范围内给某项改动归因需要更多重复。

翻页百分位衡量实际帧耗时；Android 另按帧截止时间计数，缓冲状态可能改变这个截止时间。原调试包交错采样中，基线 48 帧里有 21 帧记录到 20 ms 预算，候选为 28 帧。以前三轮汇总未保存逐帧数据，无法追溯每个超时帧。独立诊断包的原始行、系统计数与开关实际状态见本地 `air3-factor-*`。[Android 14 HWUI 计数实现](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-14.0.0_r1/libs/hwui/JankTracker.cpp#L176-L202)

### 当前候选：按需加载上游下载管理器

整合负责人负责 ViewModel、页面加载器与转场，progress_fix 负责实时及持久下载队列，pager_fix 负责来源路由回归，data 独占 Air 3 Pro 进行旧候选与新候选的交错复测。保留原候选附件。已实现共享延迟管理器、队列恢复后按章查询及独立下载状态查询，八项路由与队列测试已通过。工作目录并发构建曾发生 Kotlin 中间文件缺失。提交 `c70137c` 的独立干净检出已通过 ARM64 CI 全套 161 项，零失败、错误或跳过。新 Debug SHA-256 为 `c8fbb2817de9016293ea4e0118248209df3c9bcd5d03539b350decaa6ae4c8dd`。双 ARM 默认 R8 Release 构建已通过，通用包已核对包名、版本、ABI、许可、哈希及与 v0.3.0 证书一致。新候选本地交付目录 `dist/v0.3.1-rc2/`，通用 APK SHA-256 为 `fae7e0ded0f465a43578ef7afdde6677d1fe6e3f81f82695936ffc98c65a4bd5`。作为 A/B 的 B 构建保存，最终附件以 `a9484d9` 为准。

- `c70137c` 对旧候选进行 A–B–B–A 共 16 次真实书库开卷，各 4 次进程首次、4 次暖开，均核对第 3/73 页。冷开点击至首图提交中位数 1541 → 1459.5 ms，暖开 1120 → 1115 ms。另测书架可见目标行，每版四次，UI 树首次检出的粗粒度上界中位数 7172 → 7241 ms。
- 队列复审发现等待恢复后到切回 UI 之间，活动下载有可能被用户取消或替换。已将准备和取消分离：UI 回调在取消时重读当前任务，仅保存实际取消的对象用于退出时恢复；另加确定性回归。最终代码 `a9484d9` 在独立干净检出通过 ARM64 CI，162 项测试、0 失败、0 错误、0 跳过。Debug SHA-256 为 `f828a3959d697e230d4d8b09e13088cf2c5134ac913dbe327357368debed59d1`。最终 Debug 已留在 Air 3 Pro。追加两次冷开首图提交 1476、1464 ms，暖开 1175、1106 ms，均正常续读 3/73，活动来源保留并已回书架。默认双 ABI R8 签名通用包为 `dist/v0.3.1-rc3/Minkon-0.3.1.apk`，SHA-256 为 `cf5295e5d4d93561c7a840a78eed39d35e3d9505fb0e20386b719e2ecd8b60fd`，签名与公开版一致，已复核许可证与双 ARM ABI。逐次 A/B、书架与最终确认数据保存在同目录 `qa/air3-deferred-download-*.json`。

#### 最终候选验收结果

- **通过** · API 35 隔离 ARM64 模拟器。中间候选通过正常 Komga 界面下载三页合成整卷，服务端记录 1 次整卷请求、0 次页图请求。停止服务并移除临时反向端口后，最终签名候选覆盖安装，两次从「最近」打开该卷，均显示已保存的第 2/3 页并核对画面。本地 SAF 的 CBZ 也从 2/3 页恢复。另做最终版干净安装，从 1/3 翻至 2/3 并确认进度。
- **通过** · 公开 0.3.0 → 最终候选的独立同签名覆盖升级。显示新版更新日志，旧目录授权、2/3 页阅读记录和显式 6 小时备份周期保留，WorkManager 唯一周期为 21,600,000 ms。未见应用崩溃。模拟器日志位于 `dist/v0.3.1-rc3/qa/` 下的 `final-*.log`。
- **待现场确认** · 实体面板的残影、刷新方向及全刷效果。最终 Debug 版已经安装在 Air 3 Pro，原正式安装保留。ARMv7 已核验打包，功能实测使用 ARM64。当前维持本地候选，现场通过并取得授权后再公开。

### 接下来怎么验收

1. 本轮按需加载修复已完成。保留旧候选以及本轮原始采样，后续使用同固件、同页的交错方法核对首图和书架；若优化范围扩展到旧版通用下载文件的迁移，单独验证不同来源同名书的隔离。
2. 使用已装的独立 Debug 候选现场观察横向左右读、前进／后退、水波纹方向、残影和工具栏硬件全刷；按 AGENTS.md 恢复阅读设置。实机的正式安装保持原状。
3. 验收通过并获得发布授权后，以已验收代码提交和确切附件哈希准备 Release。若代码有变更，重新制作对应候选并回归；记录发布标签、下载哈希与 README 链接核验结果。

## 1. 基线与已确认决策

- **代码基线**：`v0.3.0`（`7d62416`）
- **目标设备**：掌阅 Air 3 Pro（`SM08B-CKDA`，Android 14 / SDK 34，SmartOS `4.1.0.214.0`，MT8781 8 核，`arm64-v8a`，1440×1920 @ 320 dpi，4 GB RAM，黑白墨水屏）
- **已确认方案**：
  - `1A`：先完成 **Phase 1 + Phase 2** 并真机对照验收，再决定推进 Phase 3 / Phase 4。
  - `2A`：墨水屏页眉页脚（`ReaderHud`）默认仅在翻页、切回前台或开关菜单时刷新时间与电量，保留设置开关切回实时刷新。
  - `3A`：Komga 阅读进度同步改为本地防抖记录，每 10 页 / 2 分钟 / 切章 / 读完 / `onPause` 退出时回写；401/4xx（非 408/429）停试，瞬态离线最多重试 4 次。
  - `4`：接入 Air 3 Pro 硬件全刷（`android.eink.EPDCDevice.forceRefresh(0x22)` / `EinkAPI.applyFullScreenRefresh`）；墨水屏自动开启音量键翻页并改为 `ACTION_DOWN` 触发。

---

## 2. 分阶段任务清单

### Phase 1：耗电止血、图形内存大降与 P0 Bug 修复
- [x] Komga 进度同步节流与重试上限（[BookProgress.kt](../../app/src/main/java/app/mihonsy/komga/data/sync/BookProgress.kt)、[ReaderViewModel.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderViewModel.kt)、[KomgaDbBridge.kt](../../app/src/main/java/app/mihonsy/komga/data/KomgaDbBridge.kt)）
- [x] `ProgressJournal` 降级兼容修复：将 `__pending_keys__` / `__pending_keys_migrated__` 移至 `komga_progress_index_v1`，避免旧版读 `komga_progress_v1` 抛 `ClassCastException`（[BookProgress.kt](../../app/src/main/java/app/mihonsy/komga/data/sync/BookProgress.kt)）
- [x] 停止隐藏加载指示器 60fps 唤醒与旋转动画（[ReaderProgressIndicator.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ReaderProgressIndicator.kt)、[AddSourceFlow.kt](../../app/src/main/java/app/mihonsy/komga/ui/AddSourceFlow.kt)）
- [x] 关闭遗留 12h 周期后台备份/库更新任务与无微件订阅（[BackupPreferences.kt](../../domain/src/main/java/tachiyomi/domain/backup/service/BackupPreferences.kt)、[WidgetManager.kt](../../presentation-widget/src/main/java/tachiyomi/presentation/widget/WidgetManager.kt)）
- [x] `DiagnosticLogBuffer` 异步单线程落盘 + Release 仅落盘 `WARN/ERROR/ASSERT`（[DiagnosticLogBuffer.kt](../../app/src/main/java/eu/kanade/tachiyomi/diagnostic/DiagnosticLogBuffer.kt)）
- [x] E-Ink 页眉页脚翻页刷新策略与设置开关（[ReaderHud.kt](../../app/src/main/java/eu/kanade/presentation/reader/ReaderHud.kt)、[ReaderHudEditor.kt](../../app/src/main/java/eu/kanade/presentation/reader/settings/ReaderHudEditor.kt)、[ReaderPreferences.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/setting/ReaderPreferences.kt)）
- [x] 修复阅读器 GPU 离屏层、根节点 `graphicsLayer`、`ReaderActivity` 泄漏、`onTrimMemory` 与低内存 Coil 上限（[ReaderActivity.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt)、[TachiyomiTheme.kt](../../app/src/main/java/eu/kanade/presentation/theme/TachiyomiTheme.kt)、[App.kt](../../app/src/main/java/eu/kanade/tachiyomi/App.kt)）
- [x] P0 修复：`EinkGray.buildCurve` 拉伸公式、`WebDavConnectionStore.pickConn` 越权回退、`lanczos3.cpp` OOM/全黑页、`LocalSource` / `SmbRandomAccessSource` 句柄关闭、`KomgaRecovery` 回调异常（[EinkGray.kt](../../app/src/main/java/eu/kanade/tachiyomi/util/eink/EinkGray.kt)、[WebDavConnectionStore.kt](../../app/src/main/java/app/mihonsy/komga/data/webdav/WebDavConnectionStore.kt)、[lanczos3.cpp](../../app/src/main/cpp/lanczos3.cpp)）

### Phase 2：翻页解码、Air 3 Pro 硬件增强、冷启动与书架优化
- [x] NEON 原地灰阶处理与量化（[eink_gray.cpp](../../app/src/main/cpp/eink_gray.cpp)、[EinkGray.kt](../../app/src/main/java/eu/kanade/tachiyomi/util/eink/EinkGray.kt)）
- [x] `lanczos3.cpp` 线程池复用、LUT 缓存、滑动条带缓冲与轻量缩放直通（[lanczos3.cpp](../../app/src/main/cpp/lanczos3.cpp)、[TachiyomiImageDecoder.kt](../../app/src/main/java/eu/kanade/tachiyomi/data/coil/TachiyomiImageDecoder.kt)、[MihonSyEnhancer.kt](../../app/src/main/java/eu/kanade/tachiyomi/util/MihonSyEnhancer.kt)）
- [x] `ImageUtil` 32 KiB 头部探测、`ReaderPageImageView` 去主线程拷贝、`KomgaPageLoader` 预取让位与切后台暂停（[ImageUtil.kt](../../core/common/src/main/kotlin/tachiyomi/core/common/util/system/ImageUtil.kt)、[ReaderPageImageView.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ReaderPageImageView.kt)、[KomgaPageLoader.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/loader/KomgaPageLoader.kt)）
- [x] Air 3 Pro 硬件全刷按钮 + 350ms 水波纹抑制 + 墨水屏默认音量键 `ACTION_DOWN` 翻页（[IReaderPageRipple.kt](../../app/src/main/java/eu/kanade/tachiyomi/util/system/IReaderPageRipple.kt)、[ReaderTopBar.kt](../../app/src/main/java/eu/kanade/presentation/reader/appbars/ReaderTopBar.kt)、[PagerViewer.kt](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerViewer.kt)）
- [x] 冷启动与书架渲染：`AppModule` 异步预热、按需 `WorkManager`、密钥/连接/客户端缓存、`AsyncImage` 替换与 Compose 稳定性配置（[AppModule.kt](../../app/src/main/java/eu/kanade/tachiyomi/di/AppModule.kt)、[KomgaCover.kt](../../app/src/main/java/app/mihonsy/komga/ui/KomgaCover.kt)、[compose-stability.conf](../../app/compose-stability.conf)）
- [x] Debug 专属桌面图标：`app/src/debug/res/` 采用深黑底 `#111111` + 反色白猫 + 底部白底黑字 `DEV` 徽标，与正式版白底黑猫图标在黑白墨水屏上明显区分（不影响正式版与启动闪屏）

### Phase 3：UI 视觉对比度、墨水屏易用性与交互打磨（已实现并通过自动验收）
- [x] 黑白墨水屏高对比描边与 100% 不透明阅读器控件
- [x] `ReadingModePage` 常用分页/条漫设置直达、灰阶曲线预设 UI 与页码直跳
- [x] 书签弹窗异步竞态修复、章节列表当前卷高亮与进度展示
- [x] 死入口清理（`ExhUtils` 等）、二级页返回按钮与多语言补全

### Phase 4：APK 瘦身、Baseline Profile 与架构治理（可选后续）
- [ ] 移除未使用的死 `.so` 与精简公开包打包配置
- [ ] 重建覆盖 `KomgaLauncherActivity → KomgaMainActivity → ReaderActivity` 的 Baseline Profile
- [ ] 逐步拆分 `KomgaMainActivity.kt`

---

## 3. 验证与实机对照记录

### 稳定化前的单元测试与构建（历史记录）
- Gradle 命令：`./gradlew :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a --offline`
- 12 月 2 日 00:40 的本地报告：`tests=138, failures=0, errors=0, skipped=0`（新增 [KomgaProgressJournalTest.kt](../../app/src/test/java/app/mihonsy/komga/data/sync/KomgaProgressJournalTest.kt)、[WebDavConnectionStoreTest.kt](../../app/src/test/java/app/mihonsy/komga/data/webdav/WebDavConnectionStoreTest.kt)、[IReaderPageRippleSuppressionTest.kt](../../app/src/test/java/eu/kanade/tachiyomi/util/system/IReaderPageRippleSuppressionTest.kt)）
- 调试包 SHA-256：
  - Baseline (`v0.3.0` / `7d62416`)：`5b93a9ebaab33d37d2bfe9ab7c00e5feb561ce16d1e492a1758dbc16839dd602`
  - Candidate（Phase 1+2 + Debug 图标）：`64cbe00c5d5883a1bcb5eda7696838dc35a3b557ed88eeb1de8395ad4ee7a6df`

### API 35 模拟器覆盖升级与干净安装（0.3.1）

- 隔离的 Google APIs ARM64 模拟器，Android 15 / API 35，系统构建 AE3A.240806.043/12960925。采用本地产生的三页 CBZ Upgrade-QA.cbz，SAF 授权目录为 Documents/MinkonQA，标准显示模式。
- v0.3.0 正式基线来自 7d62416，APK SHA-256 为 2aab3ce7077a353c03e71fcc1d85e209a1ecf99cd385cb47fe7a32a828956694。验证基线读到第 2 页，退出并重启后「最近」仍显示第 2 页。通过专用模拟器的 userdebug 权限在应用停止时录入旧版显式 6 小时偏好值，基线已有的 WorkManager 计划仍为 12 小时。
- 最终签名 R8 候选 `2950181`，APK SHA-256 为 `55988d7f43cf48569178734ec9c91bd18d1bae6956545d3fb00bd33194bd6a5f`。**覆盖升级通过**。同签名 `adb install -r` 成功，冷启动出现 0.3.1 更新日志，SAF 持久授权保留，合成 CBZ 续读第 2/3 页。显式 6 小时设置保留，WorkManager 中唯一生效的自动备份周期为 21,600,000 ms。
- **干净安装通过**。卸载后重装相同 APK，完成首次引导和重新授权。合成 CBZ 从第 1/3 页打开，翻到第 2/3 页后「最近」显示 `2/3 · 67%`。WorkManager 未安排周期备份。两轮均未发现 Minkon 崩溃记录。原始输出为本地交付目录 `dist/v0.3.1-rc/qa/` 下的 `upgrade.log` 与 `clean.log`。干净安装脚本曾按旧版字样检查页码，已用新版百分比文案复核。

### 0.3.1 稳定化实机复测

Air 3 Pro 固件 `4.1.0.214.0`，仅覆盖安装 `app.minkon.reader.debug`。ARM64 基线来自干净的 `7d62416`，SHA-256 为 `218e8ed15a7c01f76f6e9b23b0dcea05e72a59a10f5aebbd50a6821f552c75c8`。保留既有配置和磁盘缓存，每次开卷根据当时的层级树选择授权书名。每种来源分别跑 3 轮，每轮测冷进程启动、验证已绘制的相邻两页和 16 次交替翻页、统计 15 秒静置帧，并在第 5 次退出后采集内存。开卷时间以阅读 Activity 获得焦点为终点，另用暖缓存截图轮询首图，真实库每版各一次：基线 709–2216 ms，候选 780–2365 ms。区间重叠，首图差异未能分辨。候选自动全刷关闭时完成两次翻页和一次工具栏手动全刷点击，未观察到固件接口不可用告警；面板水波纹、物理全刷与残影待现场目视。

| 来源 | 构建 | 已验证轮数／开卷 | 冷启动／开卷到 Activity（ms） | 翻页 P50／P95（ms） | 掉帧 | 静置 15 秒帧数 | 5 次退出后 PSS／Activity |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 合成 | 基线 | 3／15 | 3196／783 | 44／65 | 76／145（52.4%） | 1、0、0 | 615,356 KB／6 |
| 合成 | 候选（第 11 页） | 3／15 | 2623／850 | 42／61 | 95／144（66.0%） | 0、0、0 | 616,289 KB／4 |
| 真实 | 基线 | 3／15 | 2980／822 | 46／77 | 85／144（59.0%） | 1、0、0 | 788,625 KB／6 |
| 真实 | 候选 | 3／15 | 2650／1088 | 42／65 | 94／143（65.7%） | 0、0、0 | 625,575 KB／3 |

上述耗时与内存为各轮中位数，掉帧合并三轮。基线合成样本三轮各收到 0、1、8 次 PATCH，页图 GET 均为 0，确认为暖缓存场景。最终候选 `2950181` ARM64 Debug SHA-256 为 `dac45da5618a68c3f718180cdd3facf0b97d895dda182899b5479744b01b8aaf`，真实库三轮完成：PSS 中位数降低 20.7%，Graphics 从 472,816 降至 243,584 KB；点按至取得 Activity 焦点增加 266 ms，合并掉帧比例上升 6.7 个百分点。合成样本首次出现测试夹具进度冲突，先用第 1 页跑完三轮，再将测试服务与本机同步至第 11 页重跑。表内使用后者，16 次交替翻页往返 11 与 10。基线首图核对与候选同页图像一致，基线逐轮 HUD 起点未独立落盘。合成总 PSS 基本持平，Graphics 从 359,240 降至 244,328 KB。历史报告中 PSS 降低 47.1% 的幅度未在本轮合成测试复现。

- 候选第 11 页的三轮合成测试均无新页图 GET，最终服务端页均为 11。同页返回的操作未触发 PATCH。另做离开时页码确实变化的检查：1 → 2 后退出，观测到一次 GET 和一次 PATCH，服务端读回 2。恢复测试进度后本机和服务端均为 11。真实库未统计服务器请求次数。
- 暖缓存首图截图轮询每来源每版仅一次。合成基线 765–2154 ms，候选 763–2173 ms。设备屏幕内容跨过采样区间的确切时刻与面板完成时间待进一步验证。设备最终停在独立 Debug 候选书架，原活动来源和三条连接保留，临时 ADB 反向端口映射已清除。
- 原始脱敏数据和独立安装的调试包保存在本地 `dist/v0.3.1-rc/qa/`。对应文件为 `air3-baseline.json`、`air3-candidate-real.json`、`air3-candidate-mock-page11.json`，另保留标明第 1 页的补充轮次与单次补传、全刷按钮记录。

### 历史合成 A/B（稳定化前，24 页 1600×2400）

| 指标 | Baseline (`v0.3.0`) | Candidate (`Phase 1+2`) | 变化 |
| --- | --- | --- | --- |
| 冷启动（3 次中位数） | `2955 ms` | `2837 ms` | `-118 ms`（-4.0%） |
| 5 次开卷/退出后 `Activities` | `7` | `2` | 观察到少 5 个 Activity |
| 5 次开卷/退出后 Total PSS | `623,082 KB` | `329,501 KB` | `-47.1%` |
| 5 次开卷/退出后 Graphics PSS | `269,116 KB` | `93,712 KB` | `-65.2%` |
| 16 次翻页掉帧率 | `74.42%`（32/43） | `58.54%`（24/41） | `-15.88 pp` |
| 16 次翻页帧耗时 P50 / P95 | `89 ms` / `300 ms` | `44 ms` / `200 ms` | P50 -50.6% |
| 慢绘制帧数（Slow draw） | `30` | `9` | `-70.0%` |
| 15 秒静置渲染帧数 | `1` | `0` | 该窗口 0 个渲染帧 |
| 16 次翻页 Komga `PATCH` | `7` | `1` | `-85.7%` |

### 稳定化前的真实书库采样（历史）
- [x] Baseline (`v0.3.0`, `app.minkon.reader` 原版只读采样，样本：`样本 A · 第01卷`)：
  - 阅读态（16 次翻页后）：Total PSS `530,315 KB`、Graphics `299,284 KB`（EGL `219,184` + GL `219,184`）、Native Heap `67,552 KB`、Java Heap `34,928 KB`、`Activities: 6`。
  - 翻页帧统计：`total_frames: 64`、`Janky frames: 43 (67.19%)`、`P50: 29 ms` / `P95: 65 ms` / `P99: 133 ms`、`Slow ui thread: 19`、`Slow draw: 42`、`Total GPU: 68.08 MB`。
  - 15 秒静置：`1` 帧唤醒（`Slow ui thread: 1`、`Slow draw: 1`）。
  - 注：该轮后续的「连续 5 次开卷/退出循环」因复用固定坐标 `(820, 666)` 受到「最近」列表重排影响（误点到了重排后的第一条），需在后续对齐测试时使用已修正的动态标题校验脚本重测该项。
- [ ] Candidate (`Phase 1+2`, `app.minkon.reader.debug` 连接真实库后同条件采样) — 该轮留待后续；本轮候选的三次配对验证见上文「0.3.1 稳定化实机复测」

> 备注：该轮 Air 3 Pro 的 SmartOS 日志窗口未捕获调试级打点，因此 `adb logcat -s MinkonFrame:D` 在两版均无输出，耗时对比以 `am start -W`、`dumpsys gfxinfo` 与 `dumpsys meminfo` 为准。

### 分页加载器集成回归（2026-12-02）

在主工作区提交 `4ecaee2` 上追加测试夹具，运行 `:app:testDebugUnitTest --tests '*KomgaLoaderIntegrationTest' -PkomihoAbi=arm64-v8a`，1 项通过。真实 `KomgaPageLoader` 和临时目录中的 `ChapterCache` 驱动三页样本，夹具仅替代图片传输。索引 1 的预取仍阻塞时，索引 2 已可读取。删除索引 2 的缓存文件后，从页面流重新打开会触发补取；第二次传输模拟断网并进入错误状态，调用可见页自动重试入口后第三次传输成功，读取到第三次响应的完整字节。索引 1 仅发起一次请求。本项覆盖加载器恢复入口，设备网络回调及面板表现仍按实机验收记录核对。提交 `189d967` 整合此夹具后，按 ARM64 CI 命令运行全套 153 项，0 失败、错误或跳过。候选 APK 仍对应 `2950181`，两提交间只更新了测试和交接记录。
