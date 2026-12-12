> 历史归档，取自 `v0.4.0`（`3916c4c`）的 `AGENTS.md`。正文仅调整相对链接。以下任务、权限和验收均以当时版本为限，当前工作请读[项目手册](../../AGENTS.md)与[本轮交接](../air3pro-optimization-plan.md)。

# Minkon 项目交接手册

Minkon 是面向 Android 手机、平板和墨水屏的漫画阅读器，以 Komiho 为直接源码基线。它支持 Komga、本地文件、SMB 和 WebDAV，产品重点是掌阅 Air 3 Pro 上的书架浏览、阅读首图、翻页和断网恢复。`Komga`、`MihonSY`、`tachiyomi` 等包名和 Gradle 属性保留了上游命名，定位入口以源码和 Manifest 为准。[项目介绍](../../README.md) · [源码沿革与许可证](../../THIRD_PARTY.md)

<!-- project-versions:start -->
当前构建版本为 Minkon `0.4.0`（`versionCode 21`）和系统设置入口 `1.2`（`versionCode 3`）。 [v0.4.0 版本说明](../../release-notes/v0.4.0.md)
<!-- project-versions:end -->

接手本轮先读 [Air 3 Pro 当前交接](air3pro-through-v0.4.0.md)，认领、验证与交接结果随阶段提交更新。接手时先运行 `git status --short --branch` 和 `git log -5 --oneline`，确认当前改动、对照提交和测试 APK 来自哪次构建。保留其他人正在进行的修改。发行对照使用相应 Git 标签及其提交，工作区的构建版本取自 Gradle。

## 每次迭代维护交接手册

每次项目迭代交付前，先按这次改动核对本文件。入口、用户可见行为、构建、实机回归或发布流程有变化时，同步更新受影响的段落。实测结果写明设备、对应提交或 APK，并附可复查的记录。

同一轮运行 `python3 tools/update_agents_doc.py`。脚本从阅读器和设置工具的 Gradle 配置同步顶部版本区块，并在存在对应文件时附上发行说明。将产生的文档更新随本轮代码一起提交。现有 CI 在主分支推送、PR 和手动运行时执行 `python3 tools/update_agents_doc.py --check`。版本区块可重复生成，其余章节按这轮实际改动维护。[CI 工作流](../../.github/workflows/build.yml)

## 代码从哪里看

| 要处理的功能 | 首先看这里 |
| --- | --- |
| 首次启动、来源选择、最近／主页／库 | [Manifest](../../app/src/main/AndroidManifest.xml) → [KomgaLauncherActivity](../../app/src/main/java/app/mihonsy/komga/ui/KomgaLauncherActivity.kt) → [KomgaMainActivity](../../app/src/main/java/app/mihonsy/komga/ui/KomgaMainActivity.kt)。书架缓存、来源切换和定时刷新看同目录的 `EntryTabSnapshots`、`LibraryShelfSnapshots`、`TabSnapshotDisk`、`TabRefreshPolicy`。 |
| Komga 请求、封面、下载与进度 | `komga-data` 是 HTTP、连接、凭据和 DTO 层。`KomgaSource` 与 `KomgaReaderLauncher` 把书接到阅读器。「最近」排序和状态看 `RecentProgress`，进度写回与冲突看 `BookProgress`。[数据模块](../../komga-data/src/main/java/app/mihonsy/komga/data) · [开卷](../../app/src/main/java/app/mihonsy/komga/ui/KomgaReaderLauncher.kt) · [最近进度](../../app/src/main/java/app/mihonsy/komga/ui/RecentProgress.kt) · [进度同步](../../app/src/main/java/app/mihonsy/komga/data/sync/BookProgress.kt) |
| 阅读器、页眉页脚、断网重试 | 阅读器界面看 `ReaderHud`、`ReaderHudEditor` 和进度条的 `ChapterNavigator`。Komga 重试看 `KomgaPageLoader`、`KomgaRecovery` 和 `viewer/pager/PagerViewer`。[阅读器](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader) · [Compose 界面](../../app/src/main/java/eu/kanade/presentation/reader) |
| 墨水屏、掌阅水波纹、图像缩放 | 墨水屏两处菜单共用 `ReaderEinkSettings`。位图灰阶看 `TachiyomiImageDecoder`、`PdfRenderPostProcess` 和 `EinkGray`，预加载看 `PagerPreparedCache`。[墨水屏设置](../../app/src/main/java/eu/kanade/presentation/reader/settings/ReaderEinkSettings.kt) · [灰阶处理](../../app/src/main/java/eu/kanade/tachiyomi/util/eink/EinkGray.kt) · [分页缓存](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerPreparedCache.kt) · [水波纹](../../app/src/main/java/eu/kanade/tachiyomi/util/system/IReaderPageRipple.kt) · [CPU 缩放测速](../../app/src/main/java/eu/kanade/tachiyomi/util/benchmark) · [JNI 与 CMake](../../app/src/main/cpp) |
| 持久化、本地来源和设置工具 | [SQLDelight 查询与迁移](../../data/src/main/sqldelight)、[领域层](../../domain)、[本地来源](../../source-local)；[系统设置入口](../../settings-entry/README.md) 是独立 APK。 |

## 构建与单元测试

使用 JDK 17 和仓库的 Gradle Wrapper。Android SDK 安装 `platform-tools`、`platforms;android-36`、`build-tools;36.0.0`、`ndk;28.2.13676358` 和 `cmake;3.22.1`。配置 `JAVA_HOME`、`ANDROID_HOME`，将 SDK 的 `platform-tools` 加入 `PATH`。阅读器最低 API 26（Android 8.0），编译与目标 API 都为 36。首次构建需要能访问 Gradle 和项目配置的依赖仓库。[构建约定](../../gradle/mihon.versions.toml) · [CI 环境](../../.github/workflows/build.yml) · [依赖仓库配置](../../settings.gradle.kts)

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a
```

这是 CI 的 ARM64 调试构建命令。单元测试入口是 [`app/src/test`](../../app/src/test)；HTML 结果在 `app/build/reports/tests/testDebugUnitTest/`。APK 在对应模块的 `build/outputs/apk/debug/`。从同目录 `output-metadata.json` 核对包名、版本和实际 `outputFile`，特别是前次构建使用了其他变体或 ABI 时。阅读器支持 `arm64-v8a` 和 `armeabi-v7a`，模拟器选 ARM 镜像。[应用变体与 ABI](../../app/build.gradle.kts)

只跑相关回归时可以缩小范围，例如 `./gradlew :app:testDebugUnitTest --tests '*KomgaRecoveryTest'`。书架优先看 `*Snapshot*Test`、`TabRefreshPolicyTest` 和 `SeriesBookDirectoryTest`。进度和开卷看 `RecentProgressTest`、`BookProgressTest`、`KomgaProgressJournalTest`、`KomgaOpeningPageTest`，WebDAV 连接匹配看 `WebDavConnectionStoreTest`。阅读外观和灰阶看 `ReaderScopeTest`、`ReaderHud*Test`、`UiPreferencesTest`、`EinkGrayTest`、`PagerPreparedCacheTest`。SmartOS 方向映射与抑制窗看 `IReaderPageRippleTest` 和 `IReaderPageRippleSuppressionTest`。

## 实机测试

优先使用 Air 3 Pro 和独立调试安装 `app.minkon.reader.debug`。正式阅读器包名为 `app.minkon.reader`，设置工具包名为 `app.minkon.settingsshortcut`，后者的调试包也带 `.debug`。用设备系统页面打开开发者选项和 USB 调试，解锁设备并接受连接授权。系统入口难找时可从独立设置工具跳转。[设置工具说明](../../settings-entry/README.md)

在仓库根目录运行以下命令。`SERIAL` 取自设备列表，安装前确认设备和 APK 的 ABI 一致；调试 APK 路径以本次构建的元数据为准。

```sh
adb devices -l
SERIAL='<测试设备序列号>'
adb -s "$SERIAL" shell getprop ro.product.cpu.abilist
adb -s "$SERIAL" shell getprop ro.build.display.id
adb -s "$SERIAL" shell getprop ro.build.version.sdk
APK=app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
adb -s "$SERIAL" install -r "$APK"
adb -s "$SERIAL" shell am start -W \
  -n app.minkon.reader.debug/app.mihonsy.komga.ui.KomgaLauncherActivity
```

遇到 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 时比对新旧签名并保留设备数据。覆盖正式包、清空应用数据或修改设备级网络设置前，确认目标是获准使用的测试安装或测试设备。涉及进度写回、备份恢复和离线回归时使用独立书库、测试账号和存储目录。测试结束后复原临时改动的网络、显示模式和阅读设置。

### 样本与回归顺序

准备可辨认页码的短篇 CBZ（例如 4–5 页）、一卷大图长篇，以及 PDF/RAR 或散图等与改动有关的格式。把同一组样本导入可从设备访问的 Komga 测试库，等待扫描完成；本地测试通过「设置 → 存储」授权 Minkon 主文件夹，把样本放进 `local/`。来源隔离测试准备两套带相同书目 ID、不同标题的受控数据；分页测试使用超过 200 个条目的库或系列。

| 场景 | 操作和通过条件 |
| --- | --- |
| 冷启动和书架 | 分别验证初装显示模式、已配置启动、服务不可用时的冷启动。暖缓存下切换「最近 → 主页 → 库」，检查原位置、来源和搜索结果范围；手动刷新应更新书架，返回后台后前台定时校验暂停。分页分别验到 200 之后的系列或单册。 |
| 开卷、快翻与重连 | 从「最近」「库」和「继续阅读」打开同册，核对续读页、开卷书名及卷号和首图。从「最近」开卷后退出应回到「最近」。翻到未缓存的页时断网，检查上一张可读页和目标页提示，打开工具栏时仍能看到提示和可用的重试按钮，恢复网络后目标页自动加载。另测离线打开页目录未缓存的卷、等待中回翻或退出、快速翻页取消预加载、双页和条漫。 |
| 进度条缩略图 | 拖动进度条，在松手后观察 Komga 缩略图加载。横向分页检查预览顺序跟随进度条方向，点选缩略图应跳至对应页。点进度条当前页码直接输入 1 至总页数，横／纵进度条均用相同页序；验证越界输入、取消和双页模式。 |
| 进度与下载 | 「最近」按实际阅读时间倒序，检查 Komga 时间换算到设备时区，待同步、冲突状态在页码旁显示。阅读中按页数/时间节流上报并在暂停、切章或退出时 `flushPending`，401/4xx（非 408/429）不再无限重试。制造本机和服务器各自变更的冲突，分别验证开卷前选择本机或服务器页；将已完成卷读回非末页，应恢复为进行中。下载后断网阅读并验证恢复后的补传，确认两个来源中的同 ID 书目各自保留进度。 |
| 本地、NAS 与存储 | 打开、翻页、退出续读。按改动范围在 SMB 或 WebDAV 验证失联和恢复，通过 `download/`、`backup/`、`pictures/` 核对下载、备份恢复和长按存图。升级场景保留旧目录授权与旧数据，覆盖后用新版读取。 |
| 页眉页脚和显示模式 | 黑白、彩墨和标准模式按适用设备分别验证。检查六格、同项跨格、留白与叠加、独立边距及重开后的配置；墨水屏页眉页脚默认仅在翻页、返回与开关菜单时刷新时间与电量，可在设置中重开实时更新。默认文字描边、无背景，页眉和页脚可分别设底色。变更单册、系列和全局阅读方向或屏幕方向，验证各自继承。在「阅读模式」的本册和本系列范围分别核对阅读模式、屏幕方向：选中的继承项应显示生效值，更改上级后再次核对。 |
| 墨水屏灰阶 | 从「设置 → 阅读 → E-Ink」和阅读器「设置 → 常规」检查同一配置。黑白墨水屏默认 16 级，可选 4、8、16 级或「不量化」。用有灰阶渐变的 PNG、PDF 和不同来源的样本检查页面；在解码或预加载期间改灰阶，下一张应按新设置显示，返回书架后封面的显示与缓存独立。量化开启时检查五种曲线预设在两处菜单共享，PNG/CBZ 与 PDF 改曲线后检查当前页和重开后的选择；默认柔和。另验彩墨灰度开关，以及 TalkBack 能否读出灰阶单选状态。 |
| SmartOS 面板 | 在兼容 Air 3 Pro 固件上检查横向分页的从左／从右读、前进／后退、四个旋转角度与三档水波纹速度；检查工具栏硬件全刷按钮（`EPDCDevice.forceRefresh(0x22)`）及墨水屏默认开启的音量／翻页键按压翻页。在纵向分页和条漫中检查普通翻页；在横向分页中用 TalkBack 验证速度单选状态。观察静置时钟、翻页残影和关闭特效后的绘制。遇到固件兼容问题记录构建号，分别统计 `SmartOS page effect unavailable` 与 `SmartOS full refresh unavailable`，并注明面板是否经过目视。[实现与固件能力检查](../../app/src/main/java/eu/kanade/tachiyomi/util/system/IReaderPageRipple.kt) |

UI 改动过程中随测试保存截图，包括模拟器与真机的改前、改后、关键操作和异常状态。按迭代归档到 `docs/ui-qa/<迭代>/`，分别放入 `emulator/` 和 `device/`；文件名写明设备、代码提交（未提交构建用 APK 哈希前缀）、界面与状态。该迭代的 README 按操作顺序链接图片，标注系统／显示模式、构建、观察结果，必要时附界面树断言或日志。同步从进度文档链接索引，并把已脱敏的证据随交接记录入库。优先使用合成书库；真机系统截图与现场面板照片分别注明。参见 [Phase 3 截图索引](../ui-qa/phase3/README.md)。

新测试记录注明 Git 提交或工作区补丁、APK SHA-256、机型、固件、ABI、模式、来源与样本、步骤、预期和实测结果，并逐项标注通过、失败或未测。日志或截图外发前去除服务地址、凭据和个人书目。历史记录分别标明 Air 3 Pro 和 API 35 模拟器的实测范围。[0.2.0 历史回归](../0.2.0-regression.md)

Phase 3 的交互验收还包括黑白模式的工具栏、页码控件描边，分页／条漫设置直达，书签增删后弹窗与顶栏一致，章节列表当前卷及阅读进度，以及系列、合集、阅读列表和分区全列表的顶栏返回。阅读设置打开时做横竖屏往返，以系统重建事件及控件选中态核对本册、全局的展开或收起选择；条漫默认展开另用新打开的设置验证。视图恢复期间的自动与手动选择由 `Phase3ReviewFixesTest` 覆盖；按每次转屏前后的实际窗口方向和重建事件核对真机记录。详见[本轮交接](air3pro-through-v0.4.0.md)。

## 性能定位和优化

1. 用同一台设备、固件、供电条件、显示模式和素材做改动前后对照。分开记录应用启动、Komga 开卷首图、已预取翻页、需加载翻页。每组标明缓存状态和样本数，比较中位数、P95、失败次数和内存。书架优化同时记录服务端请求次数、首屏、返回位置和刷新结果。
2. `KomgaStartup` 可辅助追踪启动和恢复状态。`MinkonFrame` 的 `open` 对应 Komga 首图，`ready-turn` 和 `load-turn` 分别对应已准备和需加载的分页翻页。`open-*` 阶段可用相同 `trace=` 串起开卷反馈、页目录和页面显示。Android 的帧提交或绘制回调反映应用侧时延；掌阅面板完成、刷新方向和残影用外部拍摄或现场观察验证。 [开卷打点](../../app/src/main/java/app/mihonsy/komga/ui/KomgaReaderLauncher.kt) · [翻页打点](../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerViewer.kt)
3. 网络路径优先验证目标页的请求和解码是否被预取阻塞。调整缓存、预取或协程取消后，同时检查来源隔离、回退、断网恢复、双页和快速翻页。改动启动路径时覆盖首次启动、已有快照启动、服务器超时和系统启动画面衔接。
4. 测 CPU 缩放时用相同倍率和输入，在「设置 → 阅读」用内置样图对比，或在「阅读器设置 → 图像」用当前页对比 Lanczos3 与 Catmull–Rom。内置测速统计内核耗时并估算工作内存。正式性能对照使用同类发行配置；验证整链路再测首图、翻页和长篇峰值内存。[历史实机数据与测量口径](../0.2.0-regression.md#cpu-超分)
5. 启动回归还可用 AndroidX Macrobenchmark 对照冷／温／热启动。先用 `./gradlew :baseline-profile:tasks --all` 确认变体任务。现有测量等待 Activity 启动，书架稳定时间需单独采样。重建 Baseline Profile 前先把生成器中的上游导航替换为 Minkon 的实际路径；该模块配置使用 Gradle 管理的 Pixel 6 / API 34。[启动基准](../../baseline-profile/src/main/kotlin/mihon/baselineprofile/StartupBenchmarks.kt) · [生成器](../../baseline-profile/src/main/kotlin/mihon/baselineprofile/BaselineProfileGenerator.kt) · [模块配置](../../baseline-profile/build.gradle.kts)

阅读器按需取得上游下载管理器；开卷队列检查同时覆盖无任务、持久任务恢复，以及用户在加载中移除或替换任务。涉及这条路径时运行 `DownloadManagerHandleTest` 和 `ChapterLoaderDownloadRoutingTest`，并验证 Komga 整卷离线开卷及退出续读。

Air 3 Pro 的冷开卷与翻页归因可复用[0.3.1 交错对照和单变量记录](air3pro-through-v0.4.0.md)。按进程首次／再次打开分组，分别记录系统生命周期、窗口获焦与首图提交；翻页保留 `dumpsys gfxinfo <包名> framestats` 的逐帧时间、截止时间及现代／旧版两种计数。

用以下命令在复现期间收集日志，以 `Ctrl-C` 停止第一条命令。不同包变体和场景分别保存文件，统计时以该轮复现的时间窗口为准。

```sh
adb -s "$SERIAL" logcat -T 1 -v brief -s MinkonFrame:D KomgaStartup:I Minkon:W > minkon-run.log
adb -s "$SERIAL" logcat -d -b crash > minkon-crash.log
adb -s "$SERIAL" shell dumpsys meminfo app.minkon.reader.debug > minkon-meminfo.txt
```

单轮日志可用 Python 3 按操作计算中位数与最近秩 P95。输出中缺少某类操作时，回看原始日志确认该轮是否覆盖。

```sh
python3 - minkon-run.log <<'PY'
import math
import re
import statistics
import sys
from collections import defaultdict
from pathlib import Path

samples = defaultdict(list)
logs = Path(sys.argv[1]).read_text(errors="replace")
for operation, elapsed in re.findall(r"MinkonFrame[^\n]*?:\s*(open|ready-turn|load-turn) elapsedMs=(\d+)", logs):
    samples[operation].append(int(elapsed))
if not samples:
    sys.exit("No MinkonFrame samples found")
print("operation,samples,median_ms,p95_ms")
for operation, durations in sorted(samples.items()):
    durations.sort()
    print(f"{operation},{len(durations)},{statistics.median(durations)},{durations[math.ceil(len(durations) * .95) - 1]}")
PY
```

## 发布到 GitHub Releases

### 准备版本和签名包

1. 递增阅读器的 `versionCode`，同步 `versionName`、三种语言的内置更新日志、`release-notes/vX.Y.Z.md` 和中英文 README 的阅读器下载链接。运行 `python3 tools/update_agents_doc.py` 后，将更新纳入预定打 `vX.Y.Z` 标签的提交。设置工具独立维护版本，发布时确认要随发或沿用的附件，并同步实际下载地址。[阅读器版本配置](../../app/build.gradle.kts) · [默认中文](../../app/src/main/res/raw/changelog_release.xml) · [英语](../../app/src/main/res/raw-en/changelog_release.xml) · [繁体中文](../../app/src/main/res/raw-zh-rTW/changelog_release.xml) · [工具版本配置](../../settings-entry/build.gradle.kts) · [英文 README](../../README.en.md)
2. CI 验证通过后，在预定打标签的提交上使用干净工作树构建。两个模块的 Release 签名配置使用原发行证书对应的 PKCS12 文件 `keystore/minkon-release.p12`，别名 `minkon`，密码从 `MINKON_STORE_PASSWORD` 或本机忽略的 `keystore/release.password` 读取。密钥、密码及设备数据留在本地。签名材料缺失时 Gradle 可以产生未签名 APK，准备发布时用 `apksigner` 确认。
3. 使用默认 Release 构建。阅读器会生成 ARMv7、ARM64 和通用 APK，公开附件取通用包，命名为 `Minkon-X.Y.Z.apk`。公开包默认启用 CPU 缩放能力，关闭可选 ncnn/QNN 后端及模型。设置工具作为独立附件，例如 `Minkon-Settings-1.2.apk`。[发行打包配置](../../app/build.gradle.kts) · [随包组件和许可证](../../THIRD_PARTY.md)

```sh
./gradlew :app:assembleRelease :settings-entry:assembleRelease
```

### 验收和分发

从两个模块的 `build/outputs/apk/release/output-metadata.json` 找到本轮产物，把通用阅读器和需要随发的设置工具复制到本地交付目录，以最终附件名核验。例如将 `APK` 设为待验文件，分别执行以下命令。

```sh
BUILD_TOOLS="$ANDROID_HOME/build-tools/36.0.0"
"$BUILD_TOOLS/aapt" dump badging "$APK"
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$APK"
shasum -a 256 "$APK"
unzip -Z1 "$APK"
```

检查阅读器包名 `app.minkon.reader`、两种 ARM ABI、版本号、最低 SDK 以及 `assets/licenses/`，并核对 APK 内的可选模型和运行时符合公开构建配置。设置工具核对自己的包名及版本。逐包与同包名的可信上一版比对签名证书 SHA-256。使用上一版到候选版的同签名 `adb install -r` 覆盖升级，验证已有配置、目录授权、阅读进度和内置更新日志。补做干净安装与实机冒烟；ARMv7 若仅检查了打包，验收记录如实标注。

实际发布获授权后，将 `vX.Y.Z` 标签指向已验收提交，在 `Anelace12/Minkon` 的 GitHub Releases 以 `release-notes/vX.Y.Z.md` 和已验收附件准备草稿。核对标签、提交、附件名、正文、校验和及下载链接再公开。公开后重新下载附件比对 SHA-256，并打开中英文 README 的下载链接确认指向该版本。仓库里的 [GitHub Actions](../../.github/workflows/build.yml) 负责 ARM64 Debug 测试与产物，正式发版按上述流程执行。
