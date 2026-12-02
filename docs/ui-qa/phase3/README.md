# Phase 3 界面验收图集

2026-12-02。所有截图均来自独立调试包 `app.minkon.reader.debug`。[功能、构建与完整验收记录](../../air3pro-optimization-plan.md)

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
