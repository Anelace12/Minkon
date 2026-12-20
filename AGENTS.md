# Minkon 项目交接手册

Minkon 是基于 Komiho 的 Android 漫画阅读器，支持 Komga、本地、SMB 和 WebDAV。源码沿用部分上游命名，定位以 [Manifest](app/src/main/AndroidManifest.xml) 为准。[项目介绍](README.md) · [源码与许可证](THIRD_PARTY.md) · [1.0 路线图](docs/roadmap.md)

<!-- project-versions:start -->
当前构建版本为 Minkon `0.8.0`（`versionCode 28`）和系统设置入口 `1.2`（`versionCode 3`）。 [v0.8.0 版本说明](release-notes/v0.8.0.md)
<!-- project-versions:end -->

## 阅读体验优先级

Minkon 的出发点之一是解决 Mihon 预加载偏保守、读者连续快翻时频繁等图的问题。保留积极预取，让后续页在读者翻到前尽量准备好。借鉴上游调度、降低功耗或减少请求时，先检查快翻体验，避免照搬更保守的加载策略。

[0.7.1 验收](docs/ui-qa/v0.7.1/README.md)分开核对终点、每次实际显示的回调数和退出后重开位置。宽图拆页共用物理页号，需单独复验从下一页回到后半张时退出。书架要同时测进程冷启、短暂后台、手动刷新和来源切换。

[真实扫描件复验](docs/ui-qa/v0.7.2-dev/real.md)分开统计样本 B 的两个系列。开卷前除授权标题外，还要核对系列副标题、目录卷数、卷号及原进度。同名不同版本的页数和图像尺寸可能不同，不能混算。允许合理增加内存以减少等图。用 `SplitPageBitmap` 检查按设备内存和系统余量分配的半张原图预算，同时记录连续快翻、回翻的 PSS、交换占用和系统可用内存。

[0.7.2 验收](docs/ui-qa/v0.7.2/README.md)用同一段大单页比较开卷后的首次快翻和立即回翻。墨水屏 Komga 单页在原图高度至少 4096、4 GB 档且低内存阈值以上仍有 1 GiB 可用时，可在首图显示后将两侧邻页各扩至两页。拆页、双页、增强、灰阶量化、低内存与卷边保持原窗口。改动时核对切换图像设置及跨卷时的窗口重置。

[0.8.0 开发验收](docs/ui-qa/v0.8.0-dev/README.md)把解码方式和邻页数量分开检查。单页扩大窗口的条件扩展到高 3328–4095 且至少 800 万像素的竖图，仍要求 4 GB 档和超过系统阈值 1 GiB 的余量。内存告警退回原窗口，再扩展需额外 128 MiB。附近有已拆分的宽图时不扩大窗口。黑白模式符合 [OriginalScan](app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/OriginalScan.kt) 约束的灰度 JPEG 可单页解码，余量至少 768 MiB。复验首次快翻、命中缓存、回翻、跨卷、后台恢复、双击放大拖动和低内存回退。记录按键数、应用实际回调数、提前就绪数与图中页码。

[拆页、冷启动与页眉页脚复验](docs/ui-qa/v0.8.0-dev-reading/README.md)按三个授权版本分别记录。宽图按显示的半张计数。4 GB 档且超过系统低内存阈值 1 GiB 时，墨水屏 Komga 拆页可在现有分页控件之外串行准备两侧第二个逻辑位置，回翻额外保留最多 12 张、合计不超过 192 MiB 的已解码半图。量化和原图分开测试。API 26 上核对半图位图的缓存命中、控件完成布局及显示就绪回调，缓存命中不能算作提前就绪。新建的离屏图片控件在取得真实宽高后绑定解码结果，离开页面时必须取消等待。未命中、切换方向、旋转、改图像设置又撤回、内存告警与退后台后检查图中页码、黑方块和两端进度。两次同卷退出分别落在前半张和从下一页回到的后半张。半张标记只在本机使用，不能修改服务器页码，换版、冲突与隐身模式必须单测。

用未缓存的合成宽图卷和 `--delay-page 7-1:7:14500`，从第 8 页右半张回翻一次。文件到达前保持第 8 页，随后应显示第 7 页左半张。再回翻才是第 7 页右半张。另测等待中改方向、定位到另一页、连续 503 后重试和中途换版。在阅读器目录里切卷后返回，以及远端冲突跳转未显示时选择本机，分别核对半张与实际进度。

在高分辨率墨水屏上打开有充足邻页的竖向扫描件，在同一张图开启灰阶量化，再关掉。不要先翻页。核对关闭后这张图重新绘制时 ReaderMem 记录的 scanWindow，在内存充足时应恢复到 2。开关两轮，分别验证前进和回翻。内存告警、附近宽图和后台规则不变。

连续 503 的墨水屏测试用第 12 页左半张作为参照。前翻两次再回翻一次，确认三次各只有一个重试按钮，画面和页脚保持不动。比图要包括上下留白和两侧边缘，避开重试面板与时钟。恢复后先到第 13 页右半张，再到左半张，等补传完成后读取服务器页码。

横竖屏复验需同时覆盖奇数页和偶数页。各用一个未缓存的连续宽图卷，停在后半张，横屏整图再回竖屏至少三次，然后手动切到双页、单页、自动。邻图先完成时也应保留原物理页，回竖屏拆页应仍在后半张。核对图中页码、左右标记和服务器记录。

混排卷设为 `--scan 4-1:mixed`，横屏双页从第 8 页数字跳到第 24 页。用 `--delay-page 4-1:24:12500` 使第 23 页先到。旧画面与进度保持到第 24 页显示，不能误传 23。再试等待期间改方向。跨卷回翻用连续两卷宽图，从后卷首页经上一卷过渡页回到延迟 16 秒的末图。先显示末图后半张，再回翻到前半张。核对 `load-turn` 含重排前的等待。

合成 PNG 使用 `python3 -B tools/qa_komga.py --series 4 --pages 4 --scan 3-1:wide:3328:png --scan 4-1:wide:3328:trns`。用 `tools/check_qa_chart.py` 的 `--half` 校验左右，另看透明纸面是否仍为白色。调试包按需开启 `log.tag.ReaderMem=D`。按 `splitDecode`、`splitBind`、`splitReuse` 核对区域解码、已缓存绑定和额外保留量。ART 累积计数只在翻页后抽样，`fetch` 记录收到的 HTTP 响应，`transportFailure` 另计，二者均不含地址。冷启动用 `KomgaStartup` 区分预绘制、书目行与封面。进程重建的 `restore-open` 单独统计。测试结束恢复日志属性。

「页眉与页脚」长屏显示内嵌预览，短屏为「内容」「样式」「预览」三个标签。先测从顶栏和「阅读设置 → 显示」进入，再测六个位置之间的移动、隐藏、撤销和同栏顺序。以 640 × 320 dp、英文 1.3 倍字体确认位置网格、移动目标和完成键。短横屏检查「移至」和「隐藏」的可见高度均达到 48 dp。单色短屏净宽至少 428 dp 且字号不超过 1.3 倍时，移动或隐藏后左上角应立刻出现撤销。滚到底再核对撤销、完成以及预览的触控和无障碍范围。更大字号检查双行栏和表单中的文字撤销。页眉中间放 36 sp 页码、页脚放 8 sp 页码，左右保留长书名。全屏竖向依次换为窄竖窗、窄横窗、全屏横向和全屏竖向。比较每一步页码的字宽和中心位置，尤其是恢复全宽的第一帧。当前位置应反色显示。已有页码的位置不接受第二份页码，已有电量的位置也不接受电量与无线网络组合项。原有多份同项、单色与标准布局应分别保留。开卷后把单个页码在六格之间依次移动，逐次核对全屏预览和阅读画面的坐标。移到时钟和电量同格时，用 12 小时制、100% 电量放大宽度差异。另一个布局启用而当前阅读未采集的项目可用示例，不为预览启动新的网络监听。

[Komga 取图调度](app/src/main/java/eu/kanade/tachiyomi/ui/reader/loader/KomgaPageLoader.kt)通常同时取图不超过两张。单页模式连续两次同向相邻翻页、每次不超过 450 ms，当前页文件已就绪、前方至少两张在途且最早一张已耗时 450 ms 时，最多同时取四张。空位可用于前方第五个文件，不扩大解码窗口。首开、跳页、已识别的拆页、双页、重试和后台均不触发扩展。墨水屏预取邻页和保留画面下方暂不创建单页加载环。用独立未缓存的合成卷对照 0、500、900 ms 服务延迟，先每 300 ms 翻 16 次，再每 650 ms 翻 16 次。分别记显示回调、提前就绪、最远取图页、停手后进度与回翻。复验第五张被当前页抢占、切后台、连续 503 保留画面与重试。

开卷提示覆盖首图时，普通 Komga 开卷不应先创建隐藏的整本下载进度环，墨水屏流式单页也可推迟被挡住的页级进度。用未缓存合成卷 `--page 3-2:8`，分别用 `--control --fail-get books/3-2/pages` 和 `--control --fail-get books/3-2/pages/8` 测试页表和首图 503。确认能看到重试入口，`--control --fail-get off` 后重试并比对图内页码。补验翻页失败、原画面保留、旋转、首图前退出，以及整本缓存开始后进度可见。分段比较开卷时用同一次开卷的两个时间点相减，再计算中位数和 P95。

在同一进程内连续开关拆页卷 6 次，再做 3 轮快翻和回翻。退出后在书架记录 Activity 数、View 数、Native Heap 和 PSS，检查是否逐轮累积。阅读设置只在显示时收集阅读器已有的状态。永久销毁分页控件时取消独立任务并解除图像引用，不能直接回收其他页面仍可能使用的拆页缓存位图。

[拆页与长距离回翻](docs/ui-qa/v0.8.0-dev-reading/README.md)需把内存命中、磁盘命中和重新下载分开。用 `--pages 64 --scan 22-1:single:4608` 从第 8 页每 300 ms 前进 36 次，再回到起点。分别测默认 150 MB 和手选 75 MB，比较回翻第一、第二张及越过缓存容量后的表现。退出再开检查页表与图片 GET。图像被清理后，已拆分的两个位置应共享同一文件的重试和就绪通知。小屏量化图另测低内存告警，核对释放额外历史后当前页与邻页仍能翻阅。页眉页脚隐藏、移动或清空后旋转再撤销，核对原位置和样式。

在「设置 → 阅读 → 阅读器底部按钮」启用阅读模式和旋转。用 640 × 320 dp 横屏、英文 1.3 倍字体打开两个面板，检查「应用」在滚动前后均可见。核对本册与系列的实际继承值，在本册设置横屏，返回后点「跟随系列」确认恢复。快捷面板复用 [ReadingModePage](app/src/main/java/eu/kanade/presentation/reader/settings/ReadingModePage.kt) 的可换行选项，操作区单独测量。

[拆页、启动与页眉页脚复验](docs/ui-qa/v0.8.0-dev-reading/README.md)把已显示画面与等图时选中的页面分开。用合成服务的 `--scan 27-3:mixed --delay-page 27-3:8,9:15000`，从未缓存第 10 页右半张连续回翻两次，确认先到第 8 页左半张，再到右半张。另从已显示的左半张遇到连续两个 503，回翻一次重试时应到下一页右半张。失败面板会遮住图内卷号，需在出错前校验整张，再核对未遮挡处的页号、位置和左右标记。重试后等补传结束再读回进度。

在低内存模拟器上分别用 `--scan 11-1:wide:3328:png --scan 12-1:wide:3328:trns` 核对透明色铺白、放大拖动和内存告警前后的回翻。每个版本都先预热相同文件、再启动新进程。用 `--book-pages 29-1:2100` 从 1234 页检查双页计数。点「页眉与页脚」中的「全屏预览」后比较预览与实屏，旋转后验证返回编辑、撤销、页码及安全边距。只保留合成截图和脱敏数字。

## 接手与交付

接续 0.7.0 时，先看[发行记录](docs/releases/v0.7.0.md)、[快翻与数据验收](docs/ui-qa/v0.7.0/README.md)和[当前交接](docs/air3pro-optimization-plan.md)。切换对话时，先核对交接里的提交、APK 哈希和剩余工作，再按需阅读截图、长日志或历史阶段。

1. 先运行 `git status --short --branch` 和 `git log -5 --oneline`，再读[当前交接](docs/air3pro-optimization-plan.md)。确认任务归属、发行标签对应提交、工作区差异和测试 APK 来历。保留其他人正在进行的修改。
2. 每轮在当前交接更新认领、阻塞、验收结果和证据。入口、行为、构建、实测或发版流程变化时更新本手册。完成的迭代移入 [历史归档](docs/releases/)，旧版记录仅供对照。
3. 交付前运行 `python3 tools/update_agents_doc.py` 和 `python3 tools/update_agents_doc.py --check`。版本区块从两份 Gradle 文件生成，文档与脱敏证据随代码提交。版本文案由 `python3 tools/check_release.py` 和 [CI](.github/workflows/build.yml) 校验。

## 常用入口

| 任务 | 从这里开始 |
| --- | --- |
| 首启、来源、最近、主页与库 | [Komga UI](app/src/main/java/app/mihonsy/komga/ui/) 中的 `KomgaLauncherActivity`、`OnboardingActivity`、`AddSourceFlow`、`KomgaMainActivity`、`RecentDashboard` 和 `LibraryShelfSnapshots`。最近页的分区及文字基线在 `KomgaMainActivity` 的 `SourceDashboardPane` 和 `DashboardRecentRow`，改动时复验[中英文页码与窄屏换行](docs/ui-qa/v0.5.1/README.md)。书架有内容时的服务器临时故障见 [标题行重试](docs/ui-qa/quiet-shelf-retry/README.md)，无内容或需要重新授权时保留完整提示。系列和分区分别看 `KomgaSeriesActivity`、`KomgaSectionListActivity`。 |
| 请求、开卷及进度 | [komga-data](komga-data/src/main/java/app/mihonsy/komga/data/) → [KomgaReaderLauncher](app/src/main/java/app/mihonsy/komga/ui/KomgaReaderLauncher.kt) → [阅读器](app/src/main/java/eu/kanade/tachiyomi/ui/reader/) 的 `ReaderActivity`、`ReaderViewModel`、`RenderedPageProgress`、`KomgaResumePrompt` 和 `KomgaResumeDialog`。本机日志及补传见 [BookProgress](app/src/main/java/app/mihonsy/komga/data/sync/BookProgress.kt)。 |
| 断网、翻页与面板 | [加载器](app/src/main/java/eu/kanade/tachiyomi/ui/reader/loader/) 中的 `ChapterLoader`、`KomgaPageLoader` 和 `KomgaRecovery`，以及 [分页显示与预加载](app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/)、[灰阶](app/src/main/java/eu/kanade/tachiyomi/util/eink/EinkGray.kt)、[掌阅刷新](app/src/main/java/eu/kanade/tachiyomi/util/system/IReaderPageRipple.kt)。 |
| 阅读设置 | [ReaderSettingsDialog](app/src/main/java/eu/kanade/presentation/reader/settings/ReaderSettingsDialog.kt) 的「阅读」管理本册、系列、全局与继承值。下方全局选项根据当前范围生效的阅读模式自动展开。手动选择与收起按范围保留，换模式时恢复自动展开。「显示」调整界面，「图像」切换滤镜和增强，「高级」提供其他选项。墨水屏模式另有「墨水屏」，与「设置 → 阅读 → E-Ink」共用 `ReaderEinkSettings`。[页眉与页脚](app/src/main/java/eu/kanade/presentation/reader/settings/ReaderHudEditor.kt)可从阅读器顶栏或「显示」进入。核对电量与 Wi-Fi 组合项互换时保留字号、颜色和位置，墨水屏默认无常驻网络监听。 |
| 存储、备份与下载 | [应用数据](app/src/main/java/app/mihonsy/komga/data/) 中的 `KomgaDbBridge`、`download/`、`backup/`、`webdav/`，以及 [SQLDelight](data/src/main/sqldelight/)、[本地来源](source-local/)。[系统设置入口](settings-entry/README.md) 为独立 APK。 |
| 列表、批量操作与离线文件 | [Komga UI](app/src/main/java/app/mihonsy/komga/ui/) 中的 `KomgaLists`、`ListDetails`、`BatchProgress`、`ShelfAccount` 和 `KomgaDownloads`。收藏和阅读列表各自加载和重试。用 `ListPickerDialog` 固定多选顺序，写入前核对账号、名称和完整成员。更新回执丢失时先在 Komga 确认。下载副本校验及替换见 `KomgaBookDownloader`、`KomgaDownloadStore` 和[归档读取](core/common/src/main/kotlin/mihon/core/common/archive/ArchiveReader.kt)。 |
| 目录与首开 | [目录加载](app/src/main/java/app/mihonsy/komga/data/SeriesBookDirectory.kt)、[章节排序](app/src/main/java/app/mihonsy/komga/data/KomgaChapterOrder.kt)、[起始页](app/src/main/java/eu/kanade/tachiyomi/ui/reader/KomgaDirectoryResume.kt) 和 `ReaderViewModel`。系列页与阅读器目录均需验证首次开卷、已读冲突及离线回退。首张图显示前禁用本卷书签。 |

图标源文件为 [minkon-mark.svg](app/artwork/minkon-mark.svg)。修改后使用 librsvg 和 `python3 tools/render_launcher.py` 同步桌面、启动画面和 README 图标，核对正式版白底及调试版黑底 DEV 标记。

## 构建和验证

- `0.8.0` 为本次正式版。后续开发包沿用 `-dev` 规则。默认构建不请求 `QUERY_ALL_PACKAGES`。可选模型构建用 `-PminkonIncludeNcnn=true`，另查合并清单。启动配置从 [baseline-profile](baseline-profile/) 的全新安装及已配置书架场景采样，用 `tools/merge_reader_profiles.py` 合并，用 `python3 -B tools/test_merge_reader_profiles.py` 复核。冷启时记录 ART 实际编译状态。调试包开启 `log.tag.KomgaStartup=D` 后可查看从进程启动到首屏预绘制的分段计时，使用后恢复原日志属性。
- 进度排队见 [ReaderProgressWrites](app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderProgressWrites.kt)。按真实画面写本机，前台合并短间隔上传，退出与换卷另排补传。复验旧请求失败时已排队的新页、补传与「最近」刷新交叠、双页第二张延迟、冲突选择后中途退出。核对服务器 GET 和 PATCH 次数，勿只测最终页码。
- 文件来源用 `python3 -B tools/qa_file_sources.py --port 25882 --fail-once --two-accounts`，仅连接隔离模拟器。测同一地址、名称、大小及修改时间的两个不同归档，换账号、删除、冷启后核对历史及内容。WebDAV 旧链接只有从未带连接 ID 才可按根路径唯一匹配。SMB 和 WebDAV 更换账户时另存新来源。核对不含凭据的备份首次补登录和真实匿名来源分别归属。浏览本地目录不应唤醒无关 SMB 服务器。115 重新授权要先用同组访问令牌核对账号和目录，再按账号保存，不能在表单中消耗刷新令牌。切勿将令牌或个人目录写入验收材料。
- 备份助手用 `tools/qa_webdav.py --reject-put-after 1` 验证第一次同步成功、第二次本机已合并而推送 507。复查设置提示、旋转、快照数与临时文件。脱敏同步往返三轮，核对原来源、待补登录来源与匿名账号不混用。改动合成文件服务后运行 `python3 -B tools/test_qa_file_sources.py` 和 `python3 -B tools/test_qa_webdav.py`。

- [搜索与分页](app/src/main/java/app/mihonsy/komga/ui/EmbeddedSearch.kt)按账号、书库和筛选隔离。用 201 套合成库检查自动翻屏、失败重试和返回位置。系列页按实际阅读日期定位，目录预载不算本机阅读。改动进度时，至少跑一次「邻卷预载 → 另一设备读到第 6 页 → 本机首次开卷」和一次「本机已读 → 服务器变更 → 延迟目标页 → 中途退出」。
- 最低版本用无 WebView 的 API 26 ARM64 镜像检查冷启动、添加 Komga、开卷和翻页。网络层的 `AndroidCookieJar` 延迟获取系统 Cookie，系统组件不可用时不读写 Cookie。需要网页认证的路径必须另用装有 WebView 的系统测试。
- [来源恢复和归属](app/src/main/java/app/mihonsy/komga/ui/ShelfAccount.kt)需要同时检查激活账号和正在浏览的来源。新增 Komga 后在「库」「列表」及删除确认中核对来源名。由收藏进入系列，再点标签进入新书库。从另一个账号移除原测试来源，返回时旧详情页应退出。保留原来源时，确认框仍应显示对应原账号。另测从本地或 SMB 冷启动，避免被上次的 Komga 账号覆盖。
- [语言选择](app/src/main/java/app/mihonsy/komga/AppLanguagePlatform.kt)在 API 33 及以上与系统同步。切换简中、繁中、英文和跟随系统后，检查「外观」位置、冷启动和备份中显式选择的语言。API 26 至 32 用应用内切换复验。在英文系统上用至少一分钟前的进度，核对「最近」的[相对时间](app/src/main/java/eu/kanade/presentation/util/TimeUtils.kt)随应用语言变化，避免「刚刚」掩盖问题。
- [缓存设置](app/src/main/java/app/mihonsy/komga/ui/KomgaPreviewPreference.kt)分别清理 Komga 预览图、文件封面和远程缓存。人工清理和限额淘汰共用 [CacheInventory](app/src/main/java/app/mihonsy/komga/data/remote/CacheInventory.kt)。检查临时文件、页面元数据和独立下载卷保留，清理后重新访问以核对索引。缓存上限为 0 时跳过启动清理，暂存仍受默认预算约束。
- 「阅读设置 → 图像」的伽马调节在 API 26–32 经 `ToneCurveLut` 处理，关闭设置后更新。API 33 起使用 `RuntimeShader`。用合成页下方 16 档灰阶核对调整、翻页、回翻及关闭后的读数。同步检查预载、解码缓存和 PDF 路径。
- [WebDAV 测试服务](tools/qa_webdav.py)只接隔离模拟器的合成账号。先验证空目录拉取、连续推送和缩小同步范围，再看目录内的临时文件及新旧副本数。文件历史清理先跑 `python3 tools/test_history_scope.py`。

使用 JDK 17、Gradle Wrapper 和 Android SDK。按 [CI](.github/workflows/build.yml) 安装 platform-tools、Android 36、Build Tools 36.0.0、NDK 28.2.13676358 和 CMake 3.22.1，设置 `JAVA_HOME`、`ANDROID_HOME` 和 adb 路径。本机如已准备工具链，可选用 `source dist/prepare050/tools/env.sh`。

```sh
./gradlew :core:common:testDebugUnitTest :domain:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a
```

- 单测在 [app/src/test](app/src/test/)，用 `--tests '*KomgaRecoveryTest'` 等过滤相关测试。查看 `app/build/reports/tests/testDebugUnitTest/`。从各模块 `build/outputs/apk/debug/output-metadata.json` 确认安装包、版本及 ABI。
- 用 [合成书库](tools/qa_komga.py) 和独立测试账号验证。运行 `python3 tools/qa_komga.py --help` 查看双来源、分页、断网和损坏下载的复现步骤。升级、恢复和写回用独立目录与数据。按[本轮交接](docs/air3pro-optimization-plan.md)逐项标明通过、失败或未测。
- 改动合成服务时运行 `python3 -B tools/test_qa_komga.py`。`--tagged --lists` 提供来源标签、收藏夹和阅读列表。`--control --fail-get series/2` 模拟单个详情失败。`--mark-fault books/4-3:503` 拒绝写入，`books/4-3:lost` 在写入后断开。分别核对勾选项、请求次数和另一设备的后续进度。完成后将两类故障设回 `off`。
- 用未缓存的合成卷 `--pages 64 --scan 3-2:wide --page 3-2:8`，先设 `--control --fail-get books/3-2/pages`，再改为 `--fail-get books/3-2/pages/8`。检查页表和首图失败均只有一个重试按钮，复验分页和条漫不显示「在 WebView 中打开」。复用错误层后检查旧监听已清理。Komga 的来源 ID 不能唯一识别账号，错误页和旧 WebView 请求均不能用它查找认证头。恢复 `--control --fail-get off` 后检查实际第 8 页、页脚与进度。延迟首图时提前返回，确认旧请求结束后没有写入新进度。
- 书单用 `--books 201 --lists` 验证跨页顺序。`--control --list-fault readlists:lost` 与 `--control --list-fault collections/1:missing` 各影响一次成功写入。确认前从另一客户端修改名称或成员，检查旧确认不能写入。丢失回执后刷新只读，带强 ETag 时核对 If-Match。系列标记先取当前目录，已有待传或冲突时跳过该系列。
- [上游复验](docs/ui-qa/v0.7.0-upstream/README.md)覆盖拆宽图及归档读取。用 `PagerSplitTest` 检查同页码前后卷、短卷、右翻、换版与关闭拆页。先跑 `ArchiveReadRangeTest`，再用隔离 ARM64 模拟器执行 `bash tools/qa/check_archive_read.sh <emulator-序号> <ARM64调试APK>` 核对原生库。只使用自己构建并已验签的调试包。
- 同一合成卷先用 `--pages 4 --page 7-2:3` 缓存，再保留账号和书号切为 64 页。确认第 3 页重新收到图像，可翻过第 4 页。核对本机和服务器都未提前完成，再离线重开。页表与缓存图片关联见 `ChapterCache` 和 `KomgaPageLoader`。
- [同页数换版与离线续读](docs/ui-qa/v0.7.0-shelf/README.md)用 `--edition 18-1:1` 开始，缓存后用 `--control --edition 18-1:2` 换图。刷新系列再重开，检查图中小版本号、页脚与 `tools/check_qa_chart.py <PNG> 18-1 8 --edition 2`。再换版并注入重复页码，已缓存页可读，缺页不能混入新版。恢复页表后原地重试，确认页码、进度和版号。测试用电时先核对设备端供电状态，区分整机电池读数和应用耗电。
- 再用无缓存的合成卷分别试 `--page-list 1-1:duplicate`、`1-1:short` 和 `1-1:swap`。页码重复或缺失时应能返回或手动重试，完整的乱序页表应按页号显示。对照图中数字、页脚、书架与两端进度。恢复用 `--page-list off`。开卷失败的按钮在 `ReaderNetworkPanel`，进度差异弹窗中超出本地范围的服务器位置仅供核对。
- 让合成服务返回 503，翻到预取范围外。阅读器保留上一页时，检查图中页码、页脚和待传进度。用普通 `uiautomator dump` 核对只有保留画面的重试按钮。轻点中央应展开菜单，长按不能对未显示页执行操作。再检查关闭菜单、回翻和恢复后的重试。压缩控件树会遗漏被遮住但仍可点击的按钮。另在 API 26 和 API 35 的标准模式下，从 8 读到 12 后连续遇到 13、14 失败，回到 13 重试。三次等待都要校验图中数字和页脚是 12，重试后才为 13。Android 8 的 Komga 分页使用可由软件画布保存的图块，API 28 起硬件画面可通过 Picture 保存。补传曾收到 503 时要等实际退避结束再查服务器。
- 保持 503 返回原系列，核对封面、底栏和再次开卷的页码。比如第 8 页读到第 10 页，第 11 页加载失败，这三处都应为 10。保留原始目录并在刷新前读取本机进度的逻辑见[系列进度](app/src/main/java/app/mihonsy/komga/ui/SeriesBookDirectory.kt)。恢复服务后分别核对手动或自动补传和服务器读回。
- 在「主页 → 继续阅读 → 全部」标记最后一本并延迟刷新。旧行可读，不能再触发写入。核对列表清空前后只有预期的一次操作。
- 离线替换检查空包、缺页、损坏图片、截断文件、错误网页和中途取消。记录替换前后 SHA-256、可用数量及残留文件。旧索引缺少总数时只展示已下载数。短屏用 640 × 320 dp、英文 1.3 倍字复查定位、多选、结果提示、书签和带数字键盘的跳页。
- UI 改前、改后、关键操作和异常截图按 `docs/ui-qa/<迭代>/{emulator,device}/` 分类，文件名含设备、提交或 APK 哈希前缀、界面和状态。索引记录系统、固件、ABI、模式、样本、完整 SHA-256、步骤、预期和观察。移除地址、凭据与个人书目。
- 合成书的整页截图可用 `python3 tools/check_qa_chart.py <PNG> 5-8 64` 核对图内卷号、页号和位置标记，再单独检查页脚及服务器记录。要求 ImageMagick 7、竖屏单页、正色、未裁切并收起菜单。用 `python3 tools/test_qa_chart.py` 检查正反样本。跨卷时把菜单切卷和卷内翻页的应用帧分开统计。
- [大图快翻](docs/ui-qa/v0.7.2-dev/README.md)用 `tools/qa_komga.py --series 28 --pages 32 --scan 25-1:wide --scan 26-1:single --scan 27-1:mixed` 预生成 JPEG。拆页后右半张有黑方块，左半张没有。已知宽图可用 `tools/check_qa_chart.py` 的 `--half right` 或 `--half left` 核对。按图中数字、方块、页脚和进度核对方向及落点。灰阶量化开关分别走位图和分块解码，须分开验收。
- 性能对照固定设备、固件、供电、显示模式、素材和缓存状态。区分冷启动、开卷、预取命中和需加载翻页，报告样本量、中位数、P95、失败数、请求量及内存。用 `KomgaStartup`、`MinkonFrame` 和 `dumpsys gfxinfo` 核对应用帧，实体刷新方向和残影单独目视。[历史采样命令](docs/releases/agents-v0.4.0.md#性能定位和优化)

分页与条漫共用 [ReaderPageKeys](app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/ReaderPageKeys.kt)。在阅读工具栏展开和隐藏时分别验证按下、松开及长按。标准模式开启动画，从第 32 页开始每 300 毫秒独立按一次向前翻页键，10 次应到第 42 页。再连续前进 8 页、回翻 6 页，停手后核对图中页码、页脚和退出后的服务器进度。用尚未预载邻卷的 64 页合成卷，从第 59 页以 300 毫秒间隔前进两次。确认预载完成后显示第 61 页，再翻过卷末过渡页。关闭音量键翻页后音量键应交给系统，独立翻页键仍可翻页。

## 真机边界

- 日常回归保留 Air 3 Pro 正式包 `app.minkon.reader`，只使用独立调试包 `app.minkon.reader.debug`。用户已长期授权后续各轮更新这台设备上的独立调试版，无需逐轮询问。用 `adb devices -l` 确认目标，所有操作指定 `-s SERIAL`。核对包名和版本，确认与已装调试包签名一致后，用 `install -r` 保留数据更新，回读 APK 哈希和首次安装时间。此授权不包括卸载、清空数据、正式包升级或扩大真实书库测试范围。签名不符时保留原安装和数据。
- 真实书库仅允许打开「样本 A」「样本 B」。在「最近」严禁复用固定坐标，每次开卷前重新执行 `uiautomator dump`，动态匹配本地授权清单中的标题节点，未匹配立即中止。
- 未获授权不得清空数据、变更设备级网络设置。测试结束复原网络、显示、阅读设置和临时端口映射。正式包覆盖升级、干净安装在隔离的 ARM 模拟器验证。真机正式升级仅限用户明确授权的当次发行，核实旧包、签名、版本和设备后使用 `install -r`，记录首次安装时间与回读哈希。

## 发版

开发构建以 `-dev` 结尾。三份内置日志首条为当前开发版，下一条保留最近稳定版。开发说明须中英文标为未发布，README 继续指向稳定版。运行 `python3 tools/test_release_copy.py` 和 `python3 tools/check_release.py`。工具拒绝将开发版作为正式附件验收。转为正式版本时替换开发日志条目并同步下载链接。

更新 [阅读器版本](app/build.gradle.kts)、简中／繁中／英文内置日志、双语发行说明、中英文 README 和设置工具附件链接。CI 通过后在目标提交的干净工作树运行 `./gradlew :app:assembleRelease :settings-entry:assembleRelease`。签名材料仅留本地，沿用原证书，核对上一版签名。

交付目录放通用双 ABI 阅读器、设置工具和 `SHA256SUMS.txt`，运行 `python3 tools/check_release.py --artifacts <交付目录>` 核验。检查升级、干净安装和实机冒烟，记录未测平台。仅在用户授权的发布范围内创建标签、草稿或公开发行。公开后重新下载核对 SHA-256 与双语链接。[历史签名与验包步骤](docs/releases/agents-v0.4.0.md#发布到-github-releases)
