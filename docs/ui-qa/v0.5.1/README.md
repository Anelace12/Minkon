# 0.5.1 最近页对照

2026-12-12，Android 15 API 35 Google APIs ARM64 模拟器，黑白墨水屏模式。参考 [主页](emulator/api35-c7e5a6b3-home.png) 和 [库](emulator/api35-c7e5a6b3-library.png) 的页面层级。画面由系统截图取得，不代表实体面板表现。

| ARM64 Debug | APK SHA-256 |
| --- | --- |
| v0.5.0 / dfb005c | `c7e5a6b36f677898ea9f33616b8d442ff74e74830590013d5dde83f0f94e2acb` |
| 0.5.1 (23) 工作区 | `c047e84602ec896966c0f491e723f94346a2e842bd3cd0e65deebcbd6b0e0a1f` |

## 复现和检查

1. 以 `tools/qa_komga.py --series 201` 启动合成服务。将第一卷设为第 5 页，第二卷第 8 页。在 Paper 来源中打开第一卷、退出，再将第一卷远端改到 12，重新打开选「稍后」，返回「最近」。
2. 同一安装覆盖升级，比较下表。标题与分区同为 16dp 侧边距，顶部仍为续读。检查进度条、状态和时间。1440 × 1920、320dpi 的简中画面中，以左上为原点，取灰度低于 125 的数字像素，排除斜杠。旧版本机 5/24 的数字占 y=482–501，服务器 12 占 484–500。新版两者均为 494–510。中西文字形和系统给出的文字框可有不同高度，按基线比较实际字形。
3. [英文常规字号](emulator/api35-c047e846-en-after.png) 五项状态的界面树中心同为 y=502。切换 640 × 1280、320dpi，放大至 130%，验证[英文](emulator/api35-c047e846-large-en.png)和[繁中](emulator/api35-c047e846-large-tw.png)换行。未见遮挡或截断状态。
4. 点顶部续读区返回[本机第 5 页和进度选择](emulator/api35-c047e846-continue.png)，「稍后」仍可用。点下方来源行的 Komga 进入[该来源主页](emulator/api35-c047e846-source.png)。点[更多](emulator/api35-c047e846-menu.png)能独立打开菜单。未执行删除，未实测 TalkBack 朗读。

| 宽度 | 0.5.0 | 0.5.1 |
| --- | --- | --- |
| 720dp | ![旧版](emulator/api35-c7e5a6b3-before.png) | ![新版](emulator/api35-c047e846-after.png) |
| 320dp | ![窄屏旧版](emulator/api35-c7e5a6b3-narrow-before.png) | ![窄屏新版](emulator/api35-c047e846-narrow-after.png) |
