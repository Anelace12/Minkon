# 英文窄屏 · 阅读设置继承值

Android 15 / API 35 模拟器，ARM64，系统构建 `AE3A.240806.043/12960925`，320 × 640 px（160 dpi），黑白墨水屏应用模式，英文。使用本地八页合成样本 `Gradient-QA.cbz`，从第 5 页打开阅读设置。系列阅读模式设为 `Long strip with gaps`，书册继承系列设置；屏幕方向继承后的实际值为 `Free`。

- 对照 Debug APK SHA-256 为 `86aa61c3431879128be80bc585083fdf4fa6de8c1ff0d8a443174441334b81a2`。
- 候选 Debug APK SHA-256 为 `79d940c7fdbf592055c793a6cbdd96d814241d14eba4d5103a239a74b729c9f7`。

| 操作 | 预期与结果 |
| --- | --- |
| 对照版在本册范围选中继承 | 确认只显示 `Follow this series`。[对照图](api35-320dp-86aa61c3-inheritance-before.png) |
| 保留应用数据覆盖安装候选并进入本册范围 | **通过**。选中项显示系列实际模式 `Follow this series · Long strip with gaps`。布局换成两行，整条标签可见，与界面树一致。[模式截图](api35-320dp-79d940c7-inherited-mode.png) |
| 向下滑动至屏幕方向 | **通过**。选中项显示实际方向 `Follow this series · Free`，标签完整。[方向截图](api35-320dp-79d940c7-inherited-rotation.png) |
| 将本册阅读模式改为 `Paged (vertical)` 后重选继承 | **通过**。显式覆盖时继承项恢复为 `Follow this series`；重选继承后再次显示完整的系列模式。模拟器崩溃缓冲区内没有 Debug 应用记录。 |
