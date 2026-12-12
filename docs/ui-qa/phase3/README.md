# Phase 3 界面验收图集

2026-12-02。Air 3 Pro 使用独立调试包 `app.minkon.reader.debug`。模拟器的 rc6 验收使用签名 Release，其余截图的构建见各节。[功能、构建与完整验收记录](../../releases/air3pro-through-v0.4.0.md)

## 阅读设置 · 本册显示继承值

Air 3 Pro / API 34，黑白墨水屏模式，使用本地 Komga 测试服务的合成册 `A-ALPHA-001` 第 11/24 页。进入阅读设置的「阅读模式 → 本册」后，对照同一册、同一页的两组已选项。

| 设置 | 改前 · rc6 Debug | 改后 · `79d940c7` Debug |
| --- | --- | --- |
| 阅读模式 | 跟随本系列 | 跟随本系列 · 单页式（从左到右） |
| 屏幕方向 | 跟随本系列 | 跟随本系列 · 跟随系统 |

两项都完整显示在选中的按钮内。[Air 3 Pro 改前](device/air3pro-api34-cd0119db-reader-inheritance-before.png) · [Air 3 Pro 改后](device/air3pro-api34-79d940c7-reader-inheritance-after.png)

将本系列改为从上到下分页并设为竖屏，切回本册后，两项仍选中继承，文案同步显示「单页式（从上到下）」和「竖屏」。测后恢复原参数、来源和第 11 页进度。[更改系列后的本册面板](device/air3pro-api34-79d940c7-reader-inheritance-series-change.png) · [恢复后](device/air3pro-api34-79d940c7-reader-inheritance-restored.png) · [设备断言](device/air3pro-api34-79d940c7-reader-inheritance.json)

API 35 模拟器以 320 dp 英文界面复核。较长的条漫选项可换行完整显示，显式指定阅读模式以及切回继承后，选中状态与显示值均正确。[窄屏记录与截图](emulator/api35-320dp-79d940c7-inheritance.md)

## rc6 · 旋转与安装回归

### Air 3 Pro · ARM64 Debug

提交 `68dfda4`，固件 `4.1.0.214.0`，Android 14 / API 34。使用黑白墨水屏模式与已缓存的 Komga 合成样本 `A-ALPHA-001`，起点第 11/24 页。以下为 Android 系统截图。[设备断言、APK 哈希与生命周期记录](device/air3pro-api34-cd0119db-rc6-rotation.json)

| 场景 | 操作与实际结果 |
| --- | --- |
| 全局自动条漫 | 本册设为条漫，新打开设置并切至全局。锁定竖屏后验证 0° → 90° → 0°；三个稳定状态均选中条漫设置。[起点](device/air3pro-api34-cd0119db-rc6-rotation-auto-before.png) · [横屏](device/air3pro-api34-cd0119db-rc6-rotation-auto-land.png) · [回到竖屏](device/air3pro-api34-cd0119db-rc6-rotation-auto-return.png) |
| 本册显式分页 | 条漫阅读时在本册展开分页设置。横竖屏往返后阅读设置仍打开，分页仍选中。[起点](device/air3pro-api34-cd0119db-rc6-rotation-pager-before.png) · [横屏](device/air3pro-api34-cd0119db-rc6-rotation-pager-land.png) |
| 全局显式收起 | 在全局点击已展开的条漫设置。横竖屏往返后两个快捷项均收起。[起点](device/air3pro-api34-cd0119db-rc6-rotation-collapsed-before.png) · [横屏](device/air3pro-api34-cd0119db-rc6-rotation-collapsed-land.png) |

自动模式首轮起点已是横屏。表内自动模式使用从锁定竖屏重跑的记录。视图为空时的选择与此时的手动点选由单测覆盖；设备截图采集的是重建稳定后的状态。三组有效往返共记录 6 次阅读 Activity 重建，另有 1 次准备操作。恢复本册继承设置后点击工具栏全刷，11 → 12 → 11 的首尾页图指纹一致。两类 SmartOS 告警和 Debug 崩溃均为 0。测后系统旋转恢复为 1/0，原来源保持，设备停在 Debug 书架。

### API 35 模拟器 · 签名 Release

提交 `68dfda4`，Android 15 ARM64，标准显示模式，三页合成 CBZ。公开版 0.3.0 覆盖至 rc6 后，更新日志、SAF 目录授权、续读第 2/3 页、旧版显式 6 小时备份偏好及唯一生效的 6 小时周期均通过。干净安装重新授权后从第 1 页打开，翻至第 2 页后「最近」显示对应进度，默认无周期备份。

在阅读设置的本册范围选中分页设置，依次转横屏、转回竖屏。两次转屏各有一条阅读 Activity 重建事件；弹窗持续打开，选中态均保留，未记录应用崩溃。系统截图按操作顺序排列：[竖屏起点](emulator/api35-68dfda4-release-rotation-portrait-before.png) · [横屏](emulator/api35-68dfda4-release-rotation-landscape.png) · [返回竖屏](emulator/api35-68dfda4-release-rotation-portrait-after.png)。本地原始日志见 `dist/v0.3.1-rc6/qa/emulator-*.log`。

## Air 3 Pro 真机 · 打开设置时旋转

2026-12-02，Air 3 Pro，SmartOS `4.1.0.214.0`，Android 14 / API 34，ARM64，黑白墨水屏模式。两轮均从独立 Debug 安装的 Komga 暖缓存样本 `A-ALPHA-001` 第 11/24 页开始。对照为 rc5（`6af630c`），修复包为 `d18103a` 加本轮阅读器加载弹窗补丁。以下图片均为 Android 系统截图。[设备断言、APK SHA-256、窗口方向和生命周期事件](device/air3pro-api34-235f46e5-rotation.json)

| 操作 | 实测 |
| --- | --- |
| rc5 将本册设为条漫，打开设置并转横屏 | **失败，复现两次**。分别从本册显式分页设置、全局默认条漫设置开始，Activity 重建后弹窗均消失，页脚仍为 11/24。[旋转前](device/air3pro-api34-6af630c-rotation-rc5-book.png) · [旋转后](device/air3pro-api34-6af630c-rotation-rc5-land-lost.png) |
| 修复包将全局快捷项收起、本册展开分页设置，横竖往返 | **通过**。横屏和竖屏下分页设置均保持选中，回到全局时两项均收起，再切本册仍选中分页。[横屏分页设置](device/air3pro-api34-235f46e5-rotation-fixed-land-pager.png) · [竖屏全局收起](device/air3pro-api34-235f46e5-rotation-fixed-port-global.png) |
| 修复包重新打开设置，切至全局，按当前条漫视图自动展开，再横竖往返 | **通过**。全局范围保留，横、竖屏稳定后的条漫设置均选中。两轮各有两条阅读 Activity 的 `wm_relaunch_resume_activity`。视图恢复瞬间是否短暂显示可点击的分页项未判定。[重建后的全局设置](device/air3pro-api34-235f46e5-rotation-fixed-land-auto.png) |
| 两版均恢复本册继承，点工具栏全刷并翻页 | **通过**。11 → 12 时页图指纹改变，返回 11 后复原。测试窗口两类 SmartOS 告警及 Debug 崩溃均为 0。硬件调用或软件回退的实际路径未判定，面板方向、全刷效果及残影待目视。 |

两轮结束均复核原来源、系统旋转值（自动旋转 1、用户角度 0）和 Debug 书架。最终机内为修复 Debug 包，本册阅读模式与屏幕方向均恢复「跟随本系列」。ARM64 CI 命令通过 179 项单测，0 失败、错误或跳过。

## Air 3 Pro 真机 · 阅读流程

Android 14 / API 34，黑白墨水屏应用模式，中文界面。以下是 `b24fad9` 的 1440×1920 原始系统截图，使用已缓存的 24 页合成渐变样本。本次记录应用绘制结果；面板实际残影与刷新方向需现场观察。[真机测试断言与 APK 校验和](device/air3pro-api34-b24fad9-checks.json)

| 操作 | 人工审视点 | 原图 |
| --- | --- | --- |
| 在第 11 页打开阅读工具栏 | 对照渐变背景检查工具栏不透明底色、描边与页码入口。 | [阅读工具栏](device/air3pro-api34-b24fad9-reader-toolbar.png) |
| 点页码，输入 0 | 看有效范围、输入错误状态和禁用的确认按钮。操作复测还覆盖 25 越界，跳到第 10 页然后返回第 11 页，画面与起点一致。 | [无效页码](device/air3pro-api34-b24fad9-page-jump-invalid.png) |
| 打开章节目录 | 看当前卷高亮，以及第 11/24 页的进度文字。 | [章节与进度](device/air3pro-api34-b24fad9-chapter-progress.png) |
| 打开阅读模式设置 | 看分页、条漫快捷入口；两个入口均已实际打开对应面板。 | [设置入口](device/air3pro-api34-b24fad9-reading-settings-shortcuts.png) |
| 临时启用已保存的 16 级量化，打开灰阶曲线 | 核对五个预设及选中态。结束后恢复原“不量化”设置、页码和书架。 | [灰阶曲线](device/air3pro-api34-b24fad9-gray-curve-presets.png) |

### Air 3 Pro 真机 · `0.3.1-rc5`（`6af630c`）审阅修复复测

Android 14 / API 34，黑白墨水屏应用模式，中文界面。独立调试包 `dist/v0.3.1-rc5/Minkon-0.3.1-arm64-debug.apk`（SHA-256 `d345b9432f7c4938b00550e78babc69c6c1f120cfe7e3bc7f396fc077d8a76bc`），使用已缓存的 24 页合成样本 `A-ALPHA-001`；正式包 `app.minkon.reader` 保持 `0.3.0` 未动。[真机断言与日志检查](device/air3pro-api34-6af630c-checks.json)

| 操作 | 人工审视点 | 原图 |
| --- | --- | --- |
| 触发工具栏「全刷屏幕」 | 确认全刷按钮可点按且未触发 `SmartOS page effect unavailable`；工具栏不透明描边与第 11/24 页正常。 | [rc5 阅读工具栏](device/air3pro-api34-6af630c-reader-toolbar.png) |
| 打开章节目录 | 黑白模式下 `当前卷 · 第 11 页，共 24 页` 提升不透明度后清晰可读。 | [rc5 章节进度](device/air3pro-api34-6af630c-chapter-progress.png) |
| 页码跳转输入 `0` | 显示 `请输入 1–24 之间的页码`，`跳转` 禁用且点击不关闭弹窗；另验 `25` 越界、`10 → 11` 跳转前后画面一致。 | [rc5 无效页码](device/air3pro-api34-6af630c-page-jump-invalid.png) |
| 全局默认范围收起分页设置 | 在「全局默认」下点按已高亮的「分页设置」芯片后收起选项，切回「本册」保持收起。 | [rc5 全局快捷收起](device/air3pro-api34-6af630c-reading-settings-global-collapsed.png) |

## 模拟器 · 窄屏工具栏改前与改后

Android 15 / API 35，ARM64，320 dp 宽，黑白墨水屏应用模式，英文。样本为本地合成渐变 CBZ。

| 改前 · 英文按钮挤压标题区 | 改后 · 紧凑按钮与可点页码 |
| --- | --- |
| [![改前的阅读工具栏](emulator/api35-320dp-91e3f33-toolbar-before.png)](emulator/api35-320dp-91e3f33-toolbar-before.png) | [![改后的阅读工具栏](emulator/api35-320dp-71a6c31-toolbar-after.png)](emulator/api35-320dp-71a6c31-toolbar-after.png) |
| `91e3f33`，水平空间被 Header & footer 占用。 | `71a6c31`，页眉页脚使用带读屏名称的图标，书名和带下划线的第 7 页入口可见。 |

更早的整合包（APK SHA-256 前缀 `92a93b9f`）还记录了初次检查不透明工具栏时的界面。[整合包原图](emulator/api35-320dp-apk92a93b9f-toolbar-before.png)

## 模拟器 · 章节与书签

Android 15 / API 35，ARM64，标准显示模式，英文。书名、卷名和页面均来自隔离的合成 Komga 书库。

| 构建 | 操作与审视点 | 截图 |
| --- | --- | --- |
| `91e3f33` | 在第 1 卷第 2 页打开章节目录，核对当前卷高亮、当前页和总页数。 | [章节目录](emulator/api35-91e3f33-chapters-current-volume.png) |
| `91e3f33` | 在当前页添加书签，保持弹窗打开，核对第 2 页条目和移除按钮。 | [页书签弹窗](emulator/api35-91e3f33-bookmarks-page2.png) |
| `b24fad9` | 在第 2 卷第 1 页添加书签，实心图标表示该页已收藏。界面树另行核对添加、移除标签及重启后的状态。 | [顶栏书签状态](emulator/api35-b24fad9-volume2-bookmarked-page1.png) · [交互断言](emulator/api35-komga-interaction-checks.json) |

## 模拟器 · 页码校验与阅读设置

最终构建 `b24fad9`，API 35，320 dp，黑白墨水屏应用模式，英文。可与上方真机中文截图对照。

| 场景 | 操作与审视点 | 原图 |
| --- | --- | --- |
| 页码越界 | 八页合成 CBZ 输入 9，Go 禁用，点按后仍停留在弹窗。 | [越界输入](emulator/api35-b24fad9-page-jump-out-of-range.png) |
| 页码有效 | 同一弹窗输入 5，Go 可用，提交后到达 5/8。 | [有效输入](emulator/api35-b24fad9-page-jump-valid-input.png) |
| 阅读模式快捷入口 | 在单册设置范围检查分页与条漫的全局选项入口。 | [阅读设置](emulator/api35-b24fad9-reading-mode-shortcuts.png) |
| 曲线选中状态 | 从全局阅读设置打开选择器，核对五项与当前 Soft。 | [曲线选择器](emulator/api35-b24fad9-grayscale-curve-chooser.png) |

## 模拟器 · `0.3.1-rc4`（`8e8b65a`）审阅修复复核

最终签名 Release 包 `dist/v0.3.1-rc4/Minkon-0.3.1.apk`，API 35，320 dp，黑白墨水屏应用模式，英文，四页合成 CBZ。

| 场景 | 操作与审视点 | 原图 |
| --- | --- | --- |
| 章节进度对比度 | 黑白墨水屏高亮行中 `Current chapter · Page 1 of 4` 提升不透明度后清晰可读。 | [章节进度修复后](emulator/api35-8e8b65a-chapter-progress-after.png) |
| 页码越界文字提示 | 输入 `0` 后显示 `Enter a page between 1 and 4`，`Go` 禁用且点击不关闭弹窗。 | [页码越界修复后](emulator/api35-8e8b65a-page-jump-error-after.png) |
