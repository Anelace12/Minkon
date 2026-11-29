# Minkon 工具箱 · 系统设置入口 1.2

独立的 Android 8+ 设置快捷工具，包名为 `app.minkon.settingsshortcut`。在桌面打开「系统设置入口」即可查看当前设备及 Android 版本、开发者模式和 USB 调试状态。工具通过标准 Android Intent 跳转到关于设备、开发者选项或系统设置，由使用者在系统页面操作。系统限制状态读取时会显示「状态未知」。清单无需申请权限。

**下载**：在 Minkon 阅读器同一版本的 GitHub Release **Assets** 中选择 `Minkon-Settings-1.2.apk`。两个 APK 可分别安装、更新和卸载。[发布页](https://github.com/BallanceHZ/Minkon/releases/latest)

本模块的 Java Activity、原生 Android 布局和滑杆图标在 Minkon 中实现。独立提供设备小工具的分发方式参考了 Shihon 的 SmartOSProbe。Shihon 在自己的 README 中另列检测器下载，Minkon 将设置入口作为阅读器同一 Release 的独立附件。[Shihon 官方下载说明](https://github.com/conezcc/Shihon/blob/078878616ad79fa7b9d59f2924d3ed6de263d5e3/README.md#下载与安装)

从项目根目录运行 `./gradlew :settings-entry:assembleDebug` 即可构建独立测试包；自己的发行版本使用 `:settings-entry:assembleRelease` 和私有签名密钥。[构建说明](../README.md#从源码构建) · [许可证](../LICENSE)
