# 0.5.0 界面与进度回归

2026-12-12，全部为合成内容。截图记录系统合成画面，不能据此确认实体墨水屏的刷新完成时间、波纹方向或残影。[候选验收](../../releases/v0.5.0.md) · [交接](../../air3pro-optimization-plan.md)

## 设备和样本

- 掌阅 Air 3 Pro，SmartOS 4.1.0.214.0，Android 14 API 34，UP1A.231005.007，arm64-v8a，1440 × 1920，简中、黑白模式。独立 Debug，书库 B 的 1-1 为 205 页灰阶测试图。
- 两台独立 Android 15 API 35 模拟器，sdk_gphone64_arm64，AE3A.240806.043 / 12960925，arm64-v8a。5572 用合成 Komga，201 或 601 个系列，每册 24 页。5574 通过 SAF 打开自制 CBZ、RAR 4 存储模式、PDF 和散图，每种 5 页。另有两张图片同名的嵌套 CBZ。
- 文件名中的八位前缀取自实际 APK 的 SHA-256。中间版截图用于定位问题，不代表最终签名包。旧版仅在同类场景有证据处列为对照。

| 构建 | SHA-256 |
|---|---|
| 0.4.0 Debug | `3997e07656c4f6586f45986898b0199eda8b4f92f374a4a9d45c8ccf3a0e890c` |
| 0.4.0 正式 | `d816471d31ad1a73d6bd245ff16d863d889b9f573267ac7d129e3cb035f8e1e6` |
| 0.5.0 中间 Debug | `846941380945747223d4c1008e573845c64518a18677cd16690882595a355ca5` |
| RC1 Debug | `582236eed18babd252dd6ae1bff439fddee5a1a7ba32e1fc3ca682f9d1b4ea65` |
| RC1 签名 | `17785e0d1fbcb39c9807975a2d7a5c85514d4e0c83ff235bc577dc70ef636021` |
| 同名图片修复版 | `f05d8b5ac6c813278c2817e0b6e73c393cd5c897e8c77408615e6c5ee4bd4e1a` |
| RC2 Debug | `c22fca366ec79882ad23b85b5720f1e87e2bb82f55098c21069e537f8151ef74` |
| RC2 签名 | `d4fbbadc2f0aa22c32533c8f5d919b8f72e6adce249c5345a2e437ef1b0d9266` |

## Air 3 Pro

| 操作 | 0.4.0 | 0.5.0 RC1 | 观察 |
|---|---|---|---|
| 打开最近 | [分组列表](device/air3pro-3997e076-recent.png) | [继续阅读](device/air3pro-582236ee-recent.png) | 原列表先看到空的本地分组。新版突出当前卷，标出 3/205 和未下载，分组里没有重复该卷。 |
| 打开同一册再点页面中间 | [第 4 页工具栏](device/air3pro-3997e076-toolbar.png) | [第 3 页工具栏](device/air3pro-582236ee-toolbar.png) | 完整保留页码、章节、书签及全刷，未因增加进度处理入口而常驻第二行操作。 |
| 设置中核对本册和显示 | [原设置](device/air3pro-3997e076-settings.png) | [阅读](device/air3pro-582236ee-settings.png) · [墨水屏](device/air3pro-582236ee-eink.png) | 继承来源和方向仍可读。灰阶与专有能力单列，16 级与柔和选中。 |
| 进入更新日志 | 由 [旧版引导](device/air3pro-3997e076-display.png) 进入[来源](device/air3pro-3997e076-sources.png) | [升级后](device/air3pro-582236ee-upgrade.png) | 独立 Debug 覆盖可打开三语日志中的简中版本。 |

## 模拟器

| 场景和预期 | 证据与结论 |
|---|---|
| 首次配置和窄屏 | 0.4.0 需先选[显示方式](emulator/api35-d816471d-display.png)，再选[墨水屏类型](emulator/api35-d816471d-intro.png)。RC1 的 [320dp 彩墨](emulator/api35-17785e0d-24-color.png)选项需[滚动](emulator/api35-17785e0d-25-color-scroll.png)查看完整说明。[彩墨](emulator/api35-17785e0d-27-color-main.png)和[标准](emulator/api35-17785e0d-31-standard-main.png)均可跳过来源，英文 Bookmarks 文字截断。 |
| 601 系列先浏览再补齐 | [首批 200](emulator/api35-84694138-19-preview.png)可见，[中途错误](emulator/api35-84694138-20-partial-fail.png)保留预览。旧候选同时失败[重试一次仍报错](emulator/api35-84694138-31-one-retry.png)，RC1 [一次恢复到第 13 页](emulator/api35-582236ee-03-one-retry.png)。 |
| 离线跳页与补传 | RC1 [黑白重试](emulator/api35-582236ee-04-reader-503.png)保留上一页，[恢复到 18](emulator/api35-582236ee-05-auto-recovery.png)。离线强停重开[读到 24](emulator/api35-582236ee-15-offline-end.png)，再启动[停在最近](emulator/api35-582236ee-18-cold-pending.png)。[目录失效](emulator/api35-582236ee-20-no-dir-error.png)有重新授权指引。 |
| 数字与实页相符 | RC2 [升级日志](emulator/api35-d4fbbadc-01-changelog.png) → [最近](emulator/api35-d4fbbadc-02-recent.png) → [本机第 5 页](emulator/api35-d4fbbadc-03-open.png)。[断连跳 18](emulator/api35-d4fbbadc-09-offline.png)时服务端仍 7，[复网自动显示 18](emulator/api35-d4fbbadc-10-recovered.png)再写回。 |
| 邻卷失败不改本卷 | 0.4.0 的[第 3 页](emulator/api35-d816471d-09b-old-adjacent.png)遇 503 [回退到首页](emulator/api35-d816471d-12-current.png)。RC2 [点击前](emulator/api35-d4fbbadc-04-before-adjacent.png)和[失败后](emulator/api35-d4fbbadc-06-retained.png)均为 5，服务器一致。 |
| 解决跨设备差异 | RC1 [14 对 8](emulator/api35-17785e0d-04-prompt.png) → [横屏](emulator/api35-17785e0d-05-landscape.png) → [稍后入口](emulator/api35-17785e0d-08-later-menu.png) → [接受第 8 页](emulator/api35-17785e0d-13-accepted.png)。RC2 [冲突](emulator/api35-d4fbbadc-12-prompt.png) → [稍后](emulator/api35-d4fbbadc-13-later.png) → [服务器页](emulator/api35-d4fbbadc-14-server.png)。 |
| 本地目录升级 | 0.4.0 [最近](emulator/emulator-5574-d816471d-before-upgrade.png)与 RC1 [最近](emulator/emulator-5574-17785e0d-recent.png)位置一致。RC1 [灰阶](emulator/emulator-5574-17785e0d-eink.png)、[本册继承](emulator/emulator-5574-17785e0d-thisbook.png)、[彩墨横屏](emulator/emulator-5574-17785e0d-color-land.png)与预期一致。RC2 [书签](emulator/emulator-5574-d4fbbadc-bookmark.png)仍保留，[新建文件夹](emulator/emulator-5574-d4fbbadc-folder-dialog.png)已显示英文。 |
| 磁盘缓存保留重复文件名 | 将 b/001.png、a/001.png 逆序放入 CBZ。RC1 [只剩 1/1](emulator/emulator-5574-17785e0d-nested-disk.png)。RC2 [图 1](emulator/emulator-5574-d4fbbadc-nested1.png)与[图 2](emulator/emulator-5574-d4fbbadc-nested2.png)均可读，路径顺序正确。 |
| 双页最后一屏 | 六页自制 CBZ 以[第 1–2 页](emulator/emulator-5574-d4fbbadc-6-first.png)、[第 3–4 页](emulator/emulator-5574-d4fbbadc-6-mid.png)、[第 5–6 页](emulator/emulator-5574-d4fbbadc-6-last.png)顺序翻阅。退出后[已读](emulator/emulator-5574-d4fbbadc-6-done.png)，[书签](emulator/emulator-5574-d4fbbadc-6-list.png)仍锚定第 5 页。 |
| 同书目 ID 的不同来源 | RC2 [两个 1-1](emulator/api35-d4fbbadc-16-dual.png)分别位于 3 和 12。Graph [翻至 13](emulator/api35-d4fbbadc-18-c-turn.png)时 Paper 保持 3。[切回最近](emulator/api35-d4fbbadc-19-dual-turn.png)短时可显示更新前的远端页码。 |
| 离开大型库 | RC2 [首屏预览](emulator/api35-d4fbbadc-24-c-preview.png)后[切走](emulator/api35-d4fbbadc-25-c-hidden.png)，7.58 秒未发后续分页请求。返回继续请求第 2、3 批（从 0 计），[共 601 项](emulator/api35-d4fbbadc-26-c-complete.png)。 |
| 接受服务器进度后加载失败 | RC2 [本机 3 对远端 23](emulator/api35-d4fbbadc-35-prompt.png)，弹窗出现后令服务返回 503，选择服务器。[目标页未加载](emulator/api35-d4fbbadc-36-offline.png)，[退出仍显示 3/24 和冲突](emulator/api35-d4fbbadc-37-closed.png)，复网[重开再次询问 3 对 23](emulator/api35-d4fbbadc-38-reopen.png)。 |
| 大字号和翻转 | RC2 [初装来源页](emulator/emulator-5574-d4fbbadc-setup-large.png)可[跳过进入书架](emulator/emulator-5574-d4fbbadc-large-home.png)。[繁中输入](emulator/emulator-5574-d4fbbadc-zh-komga.png)与[纵向遮盖](emulator/emulator-5574-d4fbbadc-mask-portrait.png)、[横向遮盖](emulator/emulator-5574-d4fbbadc-mask-land.png)均使用假数据。 |
| 高分辨率图片 | RC2 合成大图 3200 × 4400，由[第一页](emulator/emulator-5574-d4fbbadc-big-open.png)连续前进至[第 15 页](emulator/emulator-5574-d4fbbadc-big-end.png)，同一进程完成。属于高压缩灰阶样本。 |
| 隐藏最近来源 | RC2 设[启动续读](emulator/api35-d4fbbadc-42-continue.png)，把当前来源的展示量[改为零](emulator/api35-d4fbbadc-44-hide.png)。[冷启动回到最近](emulator/api35-d4fbbadc-46-hidden-cold.png)，服务端记录相同，未自动打开其他卷。 |
| 201 系列边界 | 更换为恰好 201 个系列的合成库。普通屏[刷新首屏](emulator/api35-d4fbbadc-201.png)后滑至[末项](emulator/api35-d4fbbadc-201-end.png)，打开[系列 201](emulator/api35-d4fbbadc-201-series.png)，[返回](emulator/api35-d4fbbadc-201-return.png)仍见 A-SERIES-201。 |

## RC2 真机复测

- 独立调试安装首次进入[显示模式](device/air3pro-c22fca36-initial.png)可一步选择黑白或彩墨，随后[选来源](device/air3pro-c22fca36-source.png)。本地已可用时，底部文案为「开始使用」。
- 在[最近](device/air3pro-c22fca36-recent.png)按可访问性标题定位测试卷，打开[第 3 页](device/air3pro-c22fca36-open.png)。点击[顶栏全刷](device/air3pro-c22fca36-toolbar.png)，记录到 SmartOS full refresh invoked。只能证明方法返回。
- ADB 注入音量键，两次分别到达[第 4 页](device/air3pro-c22fca36-key-down.png)、[第 3 页](device/air3pro-c22fca36-key-up.png)。休眠 12 秒，系统先后返回 Asleep 和 Awake，[唤醒仍为第 3 页](device/air3pro-c22fca36-wake.png)。
- 连续前进 200 次，[0.4.0](device/air3pro-3997e076-long-end.png)、[RC1](device/air3pro-582236ee-long-end.png)、[RC2](device/air3pro-c22fca36-long-end.png)均到达第 203 页。最终候选服务器读回同页。实物按键、四向波纹、周期全刷及残影另行目视。
