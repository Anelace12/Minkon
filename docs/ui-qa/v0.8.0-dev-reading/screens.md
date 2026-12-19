# 合成界面核验

以下截图仅来自隔离的 ARM64 模拟器，使用合成服务、英文界面、墨水屏显示模式。文件保留原始像素，分辨率按每张实际抓图记录。真机只保留脱敏数据。

- API 35 使用 Android 15，AE3A.240806.043，12960925，320 dpi，4 GiB 配置。
- API 26 使用 Android 8，OSR1.180418.028.A2，10042266，320 dpi，1536 MiB 配置。
- 拆页时用黑方块识别右半张，左半张没有黑方块。可用 `python3 -B docs/ui-qa/v0.8.0-dev-reading/check.py --screens` 复核 [图内位置](emulator/charts.csv)，需要 ImageMagick 7。

同一设备上，默认页脚的预览和阅读画面需逐像素匹配底部居中 185 × 46 px 的页码。Android 8 的控件树把全屏底部文本边界报告为零，单比控件坐标会漏检。

[503 重试记录](emulator/retries.csv)按开卷起累计请求。服务暂停后前翻到第 12 页左半张，继续前翻两次，再回一次。以左半张为参照，检查居中 64% 高的全宽画面、底部留白和两侧上角，避开重试框与页脚。122 在 API 26 首次等待时即发现黑边并中止该组，API 35 初测只看中央区域，复查才发现黑边。

| 构建 | 本地提交 | APK SHA-256 |
| --- | --- | --- |
| 114 | 724556a | `8e7f965e4f47c6f1654a61df2b2542d0079ac08ebb2916dacc153782bd66d108` |
| 118 | c410ece | `290263bca435214adda7b61fff31a6b43c6b97c274ded4d8b8d451196c391fbc` |
| 119 | b724d27 | `3b1b561df90166b892a9e159a89e1eed9a25c7beb651795c41a7974fa7bfcf98` |
| 121 | bb9be1b | `8971b2aa96b09bedb5476f44fd6b64cd65a589e759bcface5fa44b04da54c982` |
| 122 | 7f9b999 | `ac888e44169d6088d6c4a0a88dbe1f26a3a4689b89bf47f9c2fb77550c898d2c` |
| 123 | 6b90e53 | `ed4d91b3e4306d1ec7625bbee5f185eff143683215d63c1227a4375b2e21a3f9` |
| 124 | 4aec3b9 | `71c697dbe9daea57165cb74fceeda957899a14f2625f97cc1e6389ae8adf1652` |
| 125 | dc1116e | `34a14906f4bfb0d34aed9c9cc171b25e89282fd94407bf45f4c43c7ed9601570` |
| 126 | 676cc73 | `552f92b7020ba982a285ee5b60b2ebe60cdd75efc56ab8922cbffbd240ba44b4` |
| 127 | 0693d7e | `753a58c07bc8b5da575875b32ef6647892ef624aaf7cae4e2fb0b3a20e29044f` |
| 128 | 9d145e8 | `c4250d0d9c4a1ef17810f9c30e3f3cb4633523c29c31da7c766940633129ecb8` |
| 129 | 0a85eb1 | `c8234ded226265e7eac04ee617c6682ee8ce4233c19249870be76661abaff03d` |

| 原图 | 构建 | 宽 × 高 px | 操作与观察 |
| --- | --- | --- | --- |
| [API35 · editor](emulator/api35-8e7f965e-editor.png) | 114 | 1440 × 1920 | 原编辑器以样例页码预览 |
| [API26 · editor](emulator/api26-8e7f965e-editor.png) | 114 | 720 × 1280 | 小屏原编辑器 |
| [API35 · back8](emulator/api35-8e7f965e-back8.png) | 114 | 1440 × 1920 | 第 9 页回翻到第 8 页左半张后退出 |
| [API35 · reopen8](emulator/api35-8e7f965e-reopen8.png) | 114 | 1440 × 1920 | 重开误到第 8 页右半张 |
| [API35 · jump](emulator/api35-290263bc-jump.png) | 118 | 1920 × 1440 | 横屏跳至延迟的第 24 页，错误停在第 23 页 |
| [API35 · last-page](emulator/api35-290263bc-last-page.png) | 118 | 1440 × 1920 | 回上一卷后第 64 页先显示右半张 |
| [API35 · undo](emulator/api35-3b1b561d-undo.png) | 119 | 1920 × 1440 | 隐藏页码后转到横屏，撤销消失 |
| [API35 · back-twice](emulator/api35-8971b2aa-back-twice.png) | 121 | 1440 × 1920 | 连续回翻时第 8、9 页文件均延迟，漏掉第 8 页左半张 |
| [API35 · counter](emulator/api35-8971b2aa-counter.png) | 121 | 640 × 1280 | 双倍字号及双页计数，画面省略了总页数 |
| [API35 · back-twice](emulator/api35-ac888e44-back-twice.png) | 122 | 1440 × 1920 | 两张图同时延迟，回翻后抵达第 8 页左半张 |
| [API35 · back-again](emulator/api35-ac888e44-back-again.png) | 122 | 1440 × 1920 | 再回翻一次才到右半张 |
| [API35 · cross-result](emulator/api35-ac888e44-cross-result.png) | 122 | 1440 × 1920 | 经卷间提示回到上一卷末图，先看到左半张 |
| [API35 · cross-first](emulator/api35-ac888e44-cross-first.png) | 122 | 1440 × 1920 | 再回翻看到末图右半张 |
| [API35 · cross-forward](emulator/api35-ac888e44-cross-forward.png) | 122 | 1440 × 1920 | 向前翻过卷间提示，返回后一卷首页右半张 |
| [API35 · jump](emulator/api35-ac888e44-jump.png) | 122 | 1440 × 1920 | 横屏跳到延迟的第 40 页再转回竖屏，图中数字与页脚一致 |
| [API35 · delayed](emulator/api35-ac888e44-delayed.png) | 122 | 1440 × 1920 | 第 7 页延迟 14.5 秒后显示左半张 |
| [API35 · landscape](emulator/api35-ac888e44-landscape.png) | 122 | 1920 × 1440 | 横屏自动合为整幅第 7 页 |
| [API35 · return-portrait](emulator/api35-ac888e44-return-portrait.png) | 122 | 1440 × 1920 | 再次转回竖屏仍为第 7 页左半张 |
| [API35 · cancel](emulator/api35-ac888e44-cancel.png) | 122 | 1440 × 1920 | 改变方向后原文件到达，仍在第 8 页右半张 |
| [API35 · counter](emulator/api35-ac888e44-counter.png) | 122 | 640 × 1280 | 双倍字号、屏宽 320 dp、两侧各 32 dp，完整显示 1234-1235 / 2100 |
| [API26 · zoom-normal](emulator/api26-ac888e44-zoom-normal.png) | 122 | 720 × 1280 | 透明 PNG 右半张，透明处为白色 |
| [API26 · zoom-drag](emulator/api26-ac888e44-zoom-drag.png) | 122 | 720 × 1280 | 双击放大并拖动 |
| [API26 · zoom-unzoomed](emulator/api26-ac888e44-zoom-unzoomed.png) | 122 | 720 × 1280 | 缩回原比例后仍显示右半张 |
| [API26 · editor](emulator/api26-ac888e44-editor.png) | 122 | 720 × 1280 | 竖屏编辑器显示位置、内容及预览入口 |
| [API26 · preview](emulator/api26-ac888e44-preview.png) | 122 | 720 × 1280 | 全屏预览使用当前页码、示例时间与电量 |
| [API26 · actual](emulator/api26-ac888e44-actual.png) | 122 | 720 × 1280 | 关闭编辑器后核对同一页码的像素位置 |
| [API26 · compact](emulator/api26-ac888e44-compact.png) | 122 | 1280 × 720 | 640 × 320 dp 横屏，双倍字号，预览页签可进入全屏 |
| [API26 · compact-preview](emulator/api26-ac888e44-compact-preview.png) | 122 | 1280 × 720 | 页码移至页眉中央，横屏全屏预览 |
| [API26 · held-source](emulator/api26-ac888e44-held-source.png) | 122 | 720 × 1280 | 连续失败前最后显示的是第 12 页左半张 |
| [API26 · held-first](emulator/api26-ac888e44-held-first.png) | 122 | 720 × 1280 | 等待重试时留白变黑 |
| [API26 · held-source](emulator/api26-ed4d91b3-held-source.png) | 123 | 720 × 1280 | 连续失败前最后显示的是第 12 页左半张 |
| [API26 · held-first](emulator/api26-ed4d91b3-held-first.png) | 123 | 720 × 1280 | 等待重试时页边保持白色 |
| [API26 · held-second](emulator/api26-ed4d91b3-held-second.png) | 123 | 720 × 1280 | 再次前翻遇到 503，保留画面与单个重试按钮 |
| [API26 · held-back](emulator/api26-ed4d91b3-held-back.png) | 123 | 720 × 1280 | 回翻后仍保留左半张与重试按钮 |
| [API26 · retried](emulator/api26-ed4d91b3-retried.png) | 123 | 720 × 1280 | 恢复后点重试，更新到第 13 页右半张 |
| [API26 · next](emulator/api26-ed4d91b3-next.png) | 123 | 720 × 1280 | 下一次前翻显示第 13 页左半张 |
| [API35 · editor](emulator/api35-ac888e44-editor.png) | 122 | 1440 × 1920 | 竖屏编辑器显示位置、内容及预览入口 |
| [API35 · preview](emulator/api35-ac888e44-preview.png) | 122 | 1440 × 1920 | 全屏预览使用当前页码、示例时间与电量 |
| [API35 · actual](emulator/api35-ac888e44-actual.png) | 122 | 1440 × 1920 | 关闭编辑器后核对同一页码的像素位置 |
| [API35 · compact](emulator/api35-ac888e44-compact.png) | 122 | 1280 × 640 | 640 × 320 dp 横屏，双倍字号，预览页签可进入全屏 |
| [API35 · compact-preview](emulator/api35-ac888e44-compact-preview.png) | 122 | 1280 × 640 | 页码移至页眉中央，横屏全屏预览 |
| [API35 · held-source](emulator/api35-ac888e44-held-source.png) | 122 | 1440 × 1920 | 连续失败前最后显示的是第 12 页左半张 |
| [API35 · held-first](emulator/api35-ac888e44-held-first.png) | 122 | 1440 × 1920 | 等待重试时留白变黑 |
| [API35 · held-source](emulator/api35-ed4d91b3-held-source.png) | 123 | 1440 × 1920 | 连续失败前最后显示的是第 12 页左半张 |
| [API35 · held-first](emulator/api35-ed4d91b3-held-first.png) | 123 | 1440 × 1920 | 等待重试时页边保持白色 |
| [API35 · held-second](emulator/api35-ed4d91b3-held-second.png) | 123 | 1440 × 1920 | 再次前翻遇到 503，保留画面与单个重试按钮 |
| [API35 · held-back](emulator/api35-ed4d91b3-held-back.png) | 123 | 1440 × 1920 | 回翻后仍保留左半张与重试按钮 |
| [API35 · retried](emulator/api35-ed4d91b3-retried.png) | 123 | 1440 × 1920 | 恢复后点重试，更新到第 13 页右半张 |
| [API35 · next](emulator/api35-ed4d91b3-next.png) | 123 | 1440 × 1920 | 下一次前翻显示第 13 页左半张 |
| [API35 · short](emulator/api35-ac888e44-short.png) | 122 | 1280 × 640 | 640 × 320 dp，英文 1.3 倍，移动和隐藏按钮只露出 16 dp |
| [API35 · resize](emulator/api35-ac888e44-resize.png) | 122 | 1920 × 1440 | 由小横窗恢复全宽，页眉 36 sp 的页码缩小至与页脚 8 sp 相同 |
| [API35 · both-preview](emulator/api35-ac888e44-both-preview.png) | 122 | 1440 × 1920 | 长标题与两行页码的全屏预览，页脚带进度 |
| [API35 · both-actual](emulator/api35-ac888e44-both-actual.png) | 122 | 1440 × 1920 | 核对两行页码的阅读画面，页眉两侧为系列与卷名 |
| [API26 · editor](emulator/api26-71c697db-editor.png) | 124 | 720 × 1280 | 竖屏编辑器显示位置、内容及预览入口 |
| [API26 · preview](emulator/api26-71c697db-preview.png) | 124 | 720 × 1280 | 全屏预览使用当前页码、示例时间与电量 |
| [API26 · actual](emulator/api26-71c697db-actual.png) | 124 | 720 × 1280 | 关闭编辑器后核对同一页码的像素位置 |
| [API26 · compact](emulator/api26-71c697db-compact.png) | 124 | 1280 × 720 | 640 × 320 dp 横屏，双倍字号，预览页签可进入全屏 |
| [API26 · compact-preview](emulator/api26-71c697db-compact-preview.png) | 124 | 1280 × 720 | 页码移至页眉中央，横屏全屏预览 |
| [API26 · short-entry](emulator/api26-71c697db-short-entry.png) | 124 | 1280 × 720 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API26 · short-targets](emulator/api26-71c697db-short-targets.png) | 124 | 1280 × 720 | 页码可移动目标，当前单元格反色 |
| [API26 · short-move-undo](emulator/api26-71c697db-short-move-undo.png) | 124 | 1280 × 720 | 移动后的撤销入口 |
| [API26 · short-hide-undo](emulator/api26-71c697db-short-hide-undo.png) | 124 | 1280 × 720 | 隐藏后的撤销入口 |
| [API26 · short-bottom](emulator/api26-71c697db-short-bottom.png) | 124 | 1280 × 720 | 滚动到底后仍可关闭 |
| [API26 · short-preview](emulator/api26-71c697db-short-preview.png) | 124 | 1280 × 720 | 从滚动后的编辑器进入预览 |
| [API35 · short](emulator/api35-71c697db-short.png) | 124 | 1280 × 640 | 640 × 320 dp，英文 1.3 倍，首屏可点移动或隐藏 |
| [API35 · resize](emulator/api35-71c697db-resize.png) | 124 | 1920 × 1440 | 由小横窗恢复全宽，页眉按指定字号排版 |
| [API35 · both-preview](emulator/api35-71c697db-both-preview.png) | 124 | 1440 × 1920 | 长标题与两行页码的全屏预览，页脚带进度 |
| [API35 · both-actual](emulator/api35-71c697db-both-actual.png) | 124 | 1440 × 1920 | 核对两行页码的阅读画面，页眉两侧为系列与卷名 |
| [API26 · short-entry](emulator/api26-34a14906-short-entry.png) | 125 | 1280 × 720 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API26 · short-targets](emulator/api26-34a14906-short-targets.png) | 125 | 1280 × 720 | 页码可移动目标，当前单元格反色 |
| [API26 · short-move-undo](emulator/api26-34a14906-short-move-undo.png) | 125 | 1280 × 720 | 移动后的撤销入口 |
| [API26 · short-hide-undo](emulator/api26-34a14906-short-hide-undo.png) | 125 | 1280 × 720 | 隐藏后的撤销入口 |
| [API26 · short-bottom](emulator/api26-34a14906-short-bottom.png) | 125 | 1280 × 720 | 滚动到底后仍可关闭 |
| [API26 · short-preview](emulator/api26-34a14906-short-preview.png) | 125 | 1280 × 720 | 从滚动后的编辑器进入预览 |
| [API35 · short-entry](emulator/api35-34a14906-short-entry.png) | 125 | 1280 × 640 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API35 · short-targets](emulator/api35-34a14906-short-targets.png) | 125 | 1280 × 640 | 页码可移动目标，当前单元格反色 |
| [API35 · short-move-undo](emulator/api35-34a14906-short-move-undo.png) | 125 | 1280 × 640 | 移动后的撤销入口 |
| [API35 · short-hide-undo](emulator/api35-34a14906-short-hide-undo.png) | 125 | 1280 × 640 | 隐藏后的撤销入口 |
| [API35 · short-bottom](emulator/api35-34a14906-short-bottom.png) | 125 | 1280 × 640 | 滚动到底后仍可关闭 |
| [API35 · short-preview](emulator/api35-34a14906-short-preview.png) | 125 | 1280 × 640 | 从滚动后的编辑器进入预览 |
| [API35 · place-preview-4](emulator/api35-34a14906-place-preview-4.png) | 125 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚右侧，与电量共用 |
| [API35 · place-4](emulator/api35-34a14906-place-4.png) | 125 | 1440 × 1920 | 移动页码到页脚右侧，与电量共用 |
| [API35 · place-preview-5](emulator/api35-34a14906-place-preview-5.png) | 125 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚左侧，与时钟共用 |
| [API35 · place-5](emulator/api35-34a14906-place-5.png) | 125 | 1440 × 1920 | 移动页码到页脚左侧，与时钟共用 |
| [API35 · short-entry](emulator/api35-552f92b7-short-entry.png) | 126 | 1280 × 640 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API35 · short-targets](emulator/api35-552f92b7-short-targets.png) | 126 | 1280 × 640 | 页码可移动目标，当前单元格反色 |
| [API35 · short-move-undo](emulator/api35-552f92b7-short-move-undo.png) | 126 | 1280 × 640 | 移动后的撤销入口 |
| [API35 · short-hide-undo](emulator/api35-552f92b7-short-hide-undo.png) | 126 | 1280 × 640 | 隐藏后的撤销入口 |
| [API35 · short-bottom](emulator/api35-552f92b7-short-bottom.png) | 126 | 1280 × 640 | 滚动到底后仍可关闭 |
| [API35 · short-preview](emulator/api35-552f92b7-short-preview.png) | 126 | 1280 × 640 | 从滚动后的编辑器进入预览 |
| [API35 · short](emulator/api35-552f92b7-short.png) | 126 | 1280 × 640 | 640 × 320 dp，英文 1.3 倍，首屏可点移动或隐藏 |
| [API35 · resize](emulator/api35-552f92b7-resize.png) | 126 | 1920 × 1440 | 由小横窗恢复全宽，页眉按指定字号排版 |
| [API35 · both-preview](emulator/api35-552f92b7-both-preview.png) | 126 | 1440 × 1920 | 长标题与两行页码的全屏预览，页脚带进度 |
| [API35 · both-actual](emulator/api35-552f92b7-both-actual.png) | 126 | 1440 × 1920 | 核对两行页码的阅读画面，页眉两侧为系列与卷名 |
| [API35 · place-preview-1](emulator/api35-552f92b7-place-preview-1.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉左侧 |
| [API35 · place-1](emulator/api35-552f92b7-place-1.png) | 126 | 1440 × 1920 | 移动页码到页眉左侧 |
| [API35 · place-preview-2](emulator/api35-552f92b7-place-preview-2.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉中央 |
| [API35 · place-2](emulator/api35-552f92b7-place-2.png) | 126 | 1440 × 1920 | 移动页码到页眉中央 |
| [API35 · place-preview-3](emulator/api35-552f92b7-place-preview-3.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉右侧 |
| [API35 · place-3](emulator/api35-552f92b7-place-3.png) | 126 | 1440 × 1920 | 移动页码到页眉右侧 |
| [API35 · place-preview-4](emulator/api35-552f92b7-place-preview-4.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚右侧，与电量共用 |
| [API35 · place-4](emulator/api35-552f92b7-place-4.png) | 126 | 1440 × 1920 | 移动页码到页脚右侧，与电量共用 |
| [API35 · place-preview-5](emulator/api35-552f92b7-place-preview-5.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚左侧，与时钟共用 |
| [API35 · place-5](emulator/api35-552f92b7-place-5.png) | 126 | 1440 × 1920 | 移动页码到页脚左侧，与时钟共用 |
| [API35 · place-preview-6](emulator/api35-552f92b7-place-preview-6.png) | 126 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚中央 |
| [API35 · place-6](emulator/api35-552f92b7-place-6.png) | 126 | 1440 × 1920 | 移动页码到页脚中央 |
| [API35 · editor](emulator/api35-753a58c0-editor.png) | 127 | 1440 × 1920 | 竖屏编辑器显示位置、内容及预览入口 |
| [API35 · preview](emulator/api35-753a58c0-preview.png) | 127 | 1440 × 1920 | 全屏预览使用当前页码、阅读中的时间与电量 |
| [API35 · actual](emulator/api35-753a58c0-actual.png) | 127 | 1440 × 1920 | 关闭编辑器后核对同一页码的像素位置 |
| [API35 · compact](emulator/api35-753a58c0-compact.png) | 127 | 1280 × 640 | 640 × 320 dp 横屏，双倍字号，预览页签可进入全屏 |
| [API35 · compact-preview](emulator/api35-753a58c0-compact-preview.png) | 127 | 1280 × 640 | 页码移至页眉中央，横屏全屏预览 |
| [API26 · short-entry](emulator/api26-c8234ded-short-entry.png) | 129 | 1280 × 720 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API26 · short-targets](emulator/api26-c8234ded-short-targets.png) | 129 | 1280 × 720 | 页码可移动目标，当前单元格反色 |
| [API26 · short-move-undo](emulator/api26-c8234ded-short-move-undo.png) | 129 | 1280 × 720 | 移动后的撤销入口 |
| [API26 · short-hide-undo](emulator/api26-c8234ded-short-hide-undo.png) | 129 | 1280 × 720 | 隐藏后的撤销入口 |
| [API26 · short-bottom](emulator/api26-c8234ded-short-bottom.png) | 129 | 1280 × 720 | 滚动到底后仍可关闭 |
| [API26 · short-preview](emulator/api26-c8234ded-short-preview.png) | 129 | 1280 × 720 | 从滚动后的编辑器进入预览 |
| [API35 · short-entry](emulator/api35-c8234ded-short-entry.png) | 129 | 1280 × 640 | 短横屏 1.3 倍字，移动和隐藏入口 |
| [API35 · short-targets](emulator/api35-c8234ded-short-targets.png) | 129 | 1280 × 640 | 页码可移动目标，当前单元格反色 |
| [API35 · short-move-undo](emulator/api35-c8234ded-short-move-undo.png) | 129 | 1280 × 640 | 移动后的撤销入口 |
| [API35 · short-hide-undo](emulator/api35-c8234ded-short-hide-undo.png) | 129 | 1280 × 640 | 隐藏后的撤销入口 |
| [API35 · short-bottom](emulator/api35-c8234ded-short-bottom.png) | 129 | 1280 × 640 | 滚动到底后仍可关闭 |
| [API35 · short-preview](emulator/api35-c8234ded-short-preview.png) | 129 | 1280 × 640 | 从滚动后的编辑器进入预览 |
| [API35 · place-preview-1](emulator/api35-c8234ded-place-preview-1.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉左侧 |
| [API35 · place-1](emulator/api35-c8234ded-place-1.png) | 129 | 1440 × 1920 | 移动页码到页眉左侧 |
| [API35 · place-preview-2](emulator/api35-c8234ded-place-preview-2.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉中央 |
| [API35 · place-2](emulator/api35-c8234ded-place-2.png) | 129 | 1440 × 1920 | 移动页码到页眉中央 |
| [API35 · place-preview-3](emulator/api35-c8234ded-place-preview-3.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页眉右侧 |
| [API35 · place-3](emulator/api35-c8234ded-place-3.png) | 129 | 1440 × 1920 | 移动页码到页眉右侧 |
| [API35 · place-preview-4](emulator/api35-c8234ded-place-preview-4.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚右侧，与电量共用 |
| [API35 · place-4](emulator/api35-c8234ded-place-4.png) | 129 | 1440 × 1920 | 移动页码到页脚右侧，与电量共用 |
| [API35 · place-preview-5](emulator/api35-c8234ded-place-preview-5.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚左侧，与时钟共用 |
| [API35 · place-5](emulator/api35-c8234ded-place-5.png) | 129 | 1440 × 1920 | 移动页码到页脚左侧，与时钟共用 |
| [API35 · place-preview-6](emulator/api35-c8234ded-place-preview-6.png) | 129 | 1440 × 1920 | 预览页码与相邻项目的位置，页脚中央 |
| [API35 · place-6](emulator/api35-c8234ded-place-6.png) | 129 | 1440 × 1920 | 移动页码到页脚中央 |
| [API35 · global-entry](emulator/api35-753a58c0-global-entry.png) | 127 | 1440 × 1920 | 全局阅读设置，页眉与页脚入口 |
| [API35 · global-sheet](emulator/api35-753a58c0-global-sheet.png) | 127 | 1440 × 1920 | 全局阅读设置，进入项目与位置编辑页 |
| [API35 · global-full](emulator/api35-753a58c0-global-full.png) | 127 | 1440 × 1920 | 全局阅读设置，点预览进入全屏，无书时用样例时间、电量和 12 / 48 |
| [API35 · reader-entry](emulator/api35-753a58c0-reader-entry.png) | 127 | 1440 × 1920 | 阅读器「显示」页，页眉与页脚入口 |
| [API35 · reader-sheet](emulator/api35-753a58c0-reader-sheet.png) | 127 | 1440 × 1920 | 阅读器「显示」页，进入项目与位置编辑页 |
| [API35 · reader-full](emulator/api35-753a58c0-reader-full.png) | 127 | 1440 × 1920 | 阅读器「显示」页，点预览进入全屏，显示当前卷 8 / 64 与设备状态 |
| [API35 · global-entry](emulator/api35-c8234ded-global-entry.png) | 129 | 1440 × 1920 | 全局阅读设置，页眉与页脚入口 |
| [API35 · global-sheet](emulator/api35-c8234ded-global-sheet.png) | 129 | 1440 × 1920 | 全局阅读设置，进入项目与位置编辑页 |
| [API35 · global-full](emulator/api35-c8234ded-global-full.png) | 129 | 1440 × 1920 | 全局阅读设置，点预览进入全屏，无书时用样例时间、电量和 12 / 48 |
| [API35 · reader-entry](emulator/api35-c8234ded-reader-entry.png) | 129 | 1440 × 1920 | 阅读器「显示」页，页眉与页脚入口 |
| [API35 · reader-sheet](emulator/api35-c8234ded-reader-sheet.png) | 129 | 1440 × 1920 | 阅读器「显示」页，进入项目与位置编辑页 |
| [API35 · reader-full](emulator/api35-c8234ded-reader-full.png) | 129 | 1440 × 1920 | 阅读器「显示」页，点预览进入全屏，显示当前卷 8 / 64 与设备状态 |
| [API26 · held-source](emulator/api26-753a58c0-held-source.png) | 127 | 720 × 1280 | 连续失败前最后显示的是第 12 页左半张 |
| [API26 · held-first](emulator/api26-753a58c0-held-first.png) | 127 | 720 × 1280 | 等待重试时页边保持白色 |
| [API26 · held-second](emulator/api26-753a58c0-held-second.png) | 127 | 720 × 1280 | 再次前翻遇到 503，保留画面与单个重试按钮 |
| [API26 · held-back](emulator/api26-753a58c0-held-back.png) | 127 | 720 × 1280 | 回翻后仍保留左半张与重试按钮 |
| [API26 · retried](emulator/api26-753a58c0-retried.png) | 127 | 720 × 1280 | 恢复后点重试，更新到第 13 页右半张 |
| [API26 · next](emulator/api26-753a58c0-next.png) | 127 | 720 × 1280 | 下一次前翻显示第 13 页左半张 |
| [API35 · held-source](emulator/api35-c4250d0d-held-source.png) | 128 | 1440 × 1920 | 连续失败前最后显示的是第 12 页左半张 |
| [API35 · held-first](emulator/api35-c4250d0d-held-first.png) | 128 | 1440 × 1920 | 等待重试时页边保持白色 |
| [API35 · held-second](emulator/api35-c4250d0d-held-second.png) | 128 | 1440 × 1920 | 再次前翻遇到 503，保留画面与单个重试按钮 |
| [API35 · held-back](emulator/api35-c4250d0d-held-back.png) | 128 | 1440 × 1920 | 回翻后仍保留左半张与重试按钮 |
| [API35 · retried](emulator/api35-c4250d0d-retried.png) | 128 | 1440 × 1920 | 恢复后点重试，更新到第 13 页右半张 |
| [API35 · next](emulator/api35-c4250d0d-next.png) | 128 | 1440 × 1920 | 下一次前翻显示第 13 页左半张 |
| [API26 · open-table](emulator/api26-753a58c0-open-table.png) | 127 | 720 × 1280 | 页表无法加载，显示返回与重试 |
| [API26 · open-image](emulator/api26-753a58c0-open-image.png) | 127 | 720 × 1280 | 首图返回 503，仍有 WebView 入口 |
| [API26 · open-again](emulator/api26-753a58c0-open-again.png) | 127 | 720 × 1280 | 再次重试，仍收到 503，仍有 WebView 入口 |
| [API26 · open-chart](emulator/api26-753a58c0-open-chart.png) | 127 | 720 × 1280 | 恢复服务后重试 |
| [API26 · open-left](emulator/api26-753a58c0-open-left.png) | 127 | 720 × 1280 | 翻到左半张 |
| [API26 · open-right](emulator/api26-753a58c0-open-right.png) | 127 | 720 × 1280 | 回到右半张 |
| [API26 · open-waiting](emulator/api26-753a58c0-open-waiting.png) | 127 | 720 × 1280 | 将第 8 页延迟 16 秒，显示开卷提示 |
| [API26 · open-again-after-cancel](emulator/api26-753a58c0-open-again-after-cancel.png) | 127 | 720 × 1280 | 等旧请求结束后重开，图中仍为第 8 页 |
| [API26 · open-table](emulator/api26-c4250d0d-open-table.png) | 128 | 720 × 1280 | 页表无法加载，显示返回与重试 |
| [API26 · open-image](emulator/api26-c4250d0d-open-image.png) | 128 | 720 × 1280 | 首图返回 503，无 WebView 入口 |
| [API26 · open-again](emulator/api26-c4250d0d-open-again.png) | 128 | 720 × 1280 | 再次重试，仍收到 503，无 WebView 入口 |
| [API26 · open-chart](emulator/api26-c4250d0d-open-chart.png) | 128 | 720 × 1280 | 恢复服务后重试 |
| [API26 · open-left](emulator/api26-c4250d0d-open-left.png) | 128 | 720 × 1280 | 翻到左半张 |
| [API26 · open-right](emulator/api26-c4250d0d-open-right.png) | 128 | 720 × 1280 | 回到右半张 |
| [API26 · open-waiting](emulator/api26-c4250d0d-open-waiting.png) | 128 | 720 × 1280 | 将第 8 页延迟 16 秒，显示开卷提示 |
| [API26 · open-again-after-cancel](emulator/api26-c4250d0d-open-again-after-cancel.png) | 128 | 720 × 1280 | 等旧请求结束后重开，图中仍为第 8 页 |
| [API26 · open-table](emulator/api26-c8234ded-open-table.png) | 129 | 720 × 1280 | 页表无法加载，显示返回与重试 |
| [API26 · open-image](emulator/api26-c8234ded-open-image.png) | 129 | 720 × 1280 | 首图返回 503，无 WebView 入口 |
| [API26 · open-again](emulator/api26-c8234ded-open-again.png) | 129 | 720 × 1280 | 再次重试，仍收到 503，无 WebView 入口 |
| [API26 · open-chart](emulator/api26-c8234ded-open-chart.png) | 129 | 720 × 1280 | 恢复服务后重试 |
| [API26 · open-left](emulator/api26-c8234ded-open-left.png) | 129 | 720 × 1280 | 翻到左半张 |
| [API26 · open-right](emulator/api26-c8234ded-open-right.png) | 129 | 720 × 1280 | 回到右半张 |
| [API26 · open-waiting](emulator/api26-c8234ded-open-waiting.png) | 129 | 720 × 1280 | 将第 8 页延迟 16 秒，显示开卷提示 |
| [API26 · open-again-after-cancel](emulator/api26-c8234ded-open-again-after-cancel.png) | 129 | 720 × 1280 | 等旧请求结束后重开，图中仍为第 8 页 |
| [API35 · cross-result](emulator/api35-c4250d0d-cross-result.png) | 128 | 1440 × 1920 | 回到前一卷末张，先见左半张 |
| [API35 · cross-first](emulator/api35-c4250d0d-cross-first.png) | 128 | 1440 × 1920 | 再回翻一次到右半张 |
| [API35 · cross-forward](emulator/api35-c4250d0d-cross-forward.png) | 128 | 1440 × 1920 | 再向前翻过卷间提示，显示右半张 |
| [API35 · back-twice](emulator/api35-c4250d0d-back-twice.png) | 128 | 1440 × 1920 | 第 8、9 页均延迟时回翻两次，显示 8 的左半张 |
| [API35 · back-again](emulator/api35-c4250d0d-back-again.png) | 128 | 1440 × 1920 | 再回翻一次显示 8 的右半张 |
| [API35 · held-source](emulator/api35-c8234ded-held-source.png) | 129 | 1440 × 1920 | 连续失败前最后显示的是第 12 页左半张 |
| [API35 · held-first](emulator/api35-c8234ded-held-first.png) | 129 | 1440 × 1920 | 等待重试时页边保持白色 |
| [API35 · held-second](emulator/api35-c8234ded-held-second.png) | 129 | 1440 × 1920 | 再次前翻遇到 503，保留画面与单个重试按钮 |
| [API35 · held-back](emulator/api35-c8234ded-held-back.png) | 129 | 1440 × 1920 | 回翻后仍保留左半张与重试按钮 |
| [API35 · retried](emulator/api35-c8234ded-retried.png) | 129 | 1440 × 1920 | 恢复后点重试，更新到第 13 页右半张 |
| [API35 · next](emulator/api35-c8234ded-next.png) | 129 | 1440 × 1920 | 下一次前翻显示第 13 页左半张 |
| [API35 · progress-prompt](emulator/api35-c4250d0d-progress-prompt.png) | 128 | 1440 × 1920 | 合成卷本机为第 7 页，服务端为第 8 页，出现进度差异提示 |
| [API35 · progress-kept](emulator/api35-c4250d0d-progress-kept.png) | 128 | 1440 × 1920 | 选择保留本机，回读本机与服务端均为第 7 页 |
| [API26 · strip-wide](emulator/api26-c4250d0d-strip-wide.png) | 128 | 720 × 1280 | 切换为条漫后，完整显示第 8、9 页和第 10 页的上部，进度为 9 |
| [API26 · strip-return](emulator/api26-c4250d0d-strip-return.png) | 128 | 720 × 1280 | 恢复右翻模式，选择服务端第 8 页，回到右半张 |
| [API26 · strip-image](emulator/api26-c4250d0d-strip-image.png) | 128 | 720 × 1280 | 条漫首图失败，直接显示异常名 |
| [API26 · strip-again](emulator/api26-c4250d0d-strip-again.png) | 128 | 720 × 1280 | 再次重试仍返回 503，直接显示异常名 |
| [API26 · strip-restored](emulator/api26-c4250d0d-strip-restored.png) | 128 | 720 × 1280 | 恢复后条漫完整显示第 8 页及第 9 页顶部，进度为 8 |
| [API26 · strip-image](emulator/api26-c8234ded-strip-image.png) | 129 | 720 × 1280 | 条漫首图失败，提示第 8 页加载失败 |
| [API26 · strip-again](emulator/api26-c8234ded-strip-again.png) | 129 | 720 × 1280 | 再次重试仍返回 503，提示第 8 页加载失败 |
| [API26 · strip-restored](emulator/api26-c8234ded-strip-restored.png) | 129 | 720 × 1280 | 恢复后条漫完整显示第 8 页及第 9 页顶部，进度为 8 |
