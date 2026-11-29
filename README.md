# Minkon

[English](README.en.md) · [下载](https://github.com/BallanceHZ/Minkon/releases/latest) · [上游与许可](THIRD_PARTY.md)

Minkon 是面向 Android 8 及以上设备的本地与 NAS 漫画阅读器。可以连接自建 Komga 服务器，从书库选择系列和单册，也可以直接阅读本机或 SMB、WebDAV 目录中的漫画。它提供普通显示、黑白墨水屏和彩色墨水屏三种阅读体验。

## 下载与安装

在同一个 GitHub Release 的 **Assets** 中选择需要的 APK。[前往发布页](https://github.com/BallanceHZ/Minkon/releases/latest)

| 附件 | 用途 |
| --- | --- |
| `Minkon-0.2.0.apk` | 漫画阅读器。包名为 `app.minkon.reader`。 |
| `Minkon-Settings-1.2.apk` | 可选的「系统设置入口」，单独安装。适用于桌面隐藏部分系统设置入口的设备。 |

首次打开时选择显示模式，再添加来源。Komga 支持局域网 HTTP 或 HTTPS 地址及部署子路径，可用账号或 API Key 连接。SMB 需要填写服务器地址、共享名与对应的登录信息。安装新版时，相同包名和签名可覆盖更新。

## 阅读与存储

- **书库与进度**：浏览 Komga 书库、系列和单册，使用服务端阅读进度与离线下载。最近、主页和书库会复用已加载的数据，启动时优先显示可用的本地快照。使用顶栏刷新可以重新向服务器取数。
- **阅读范围**：在阅读器「设置 → 阅读模式」选择本册、本系列或全局默认。阅读方向和屏幕方向可分别覆盖，未单独设置时从上一级继承。在「设置 → 阅读」或阅读器「设置 → 常规」可切换 Komga 标题栏显示元数据名称或文件名。
- **墨水屏**：黑白模式提供整屏书架、灰阶和对比度调节。页眉、页脚分别有左中右三个位置，可显示时间、电量、页数、进度、系列名与单册名。可调整字号、顺序与留白，选择覆盖画面或为状态栏留出空间。
- **掌阅翻页**：在支持的 SmartOS 设备上，可以在「设置 → 外观」启用原生水波纹，选择慢、标准或快三档。翻页方向随阅读方向和屏幕旋转调整，实际表现取决于型号和固件。
- **超分开销测试**：在「设置 → 阅读」用内置范例测试，或在阅读器的「设置 → 图像」测试当前画面。选择倍率后比较 Lanczos3 和 Catmull–Rom 的本机缩放耗时。测试在设备上完成，点「采用」才切换算法。
- **主文件夹**：在「设置 → 存储」授权一个可读写目录。`download/` 存放离线下载，`backup/` 存放手动备份，`pictures/` 存放保存的页面，`local/` 可用作本地漫画入口。已有漫画目录也可单独选择。
- **备份**：在「备份与恢复」创建或还原。无密码备份保留来源配置并省略登录凭据；需要跨设备迁移凭据时请设置备份密码。勾选「阅读设置」后也会备份已自定义的页眉页脚布局。Komga 的服务端书库、收藏与阅读列表应在服务器侧备份。
- **图像处理**：公开构建提供 Lanczos3 和 Catmull–Rom 两种 CPU 缩放算法。有关原生组件、模型及可选后端的分发范围，见[第三方说明](THIRD_PARTY.md)。

## 工具箱

「系统设置入口」显示本机开发者模式和 USB 调试状态，可打开关于设备、开发者选项和系统设置。开关由 Android 系统管理，部分定制固件可能隐藏相关页面。独立发布配套 APK 的方式参考了 Shihon 在项目首页单独提供 SmartOS 检测器的做法。[工具说明](settings-entry/README.md) · [Shihon 官方示例](https://github.com/conezcc/Shihon/blob/078878616ad79fa7b9d59f2924d3ed6de263d5e3/README.md#下载与安装)

## 从源码构建

准备 JDK 17、Android SDK 和 Gradle Wrapper。设置 `ANDROID_HOME` 指向 SDK，安装项目所需组件后可构建 ARM64 测试包及设置工具。

```sh
sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358" "cmake;3.22.1"
./gradlew :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a
```

测试包使用独立的 `.debug` 包名。构建自己的发行包时，使用自己的 PKCS12 密钥，别名为 `minkon`，本机路径为 `keystore/minkon-release.p12`。通过私有环境变量 `MINKON_STORE_PASSWORD` 提供口令，并将密钥与备份保存在仓库之外。公开配置默认排除未打包的厂商后端和额外模型。

```sh
./gradlew :app:assembleRelease :settings-entry:assembleRelease -PkomihoAbi=arm64-v8a
```

需要双 ABI 合并包时，可使用 `-PkomihoAbi=arm64-v8a,armeabi-v7a -PkomihoUniversal=true`。两个模块的 APK 分别生成于各自的 `build/outputs/apk/release/`。

[查看 0.2.0 回归与设备测试](docs/0.2.0-regression.md)

## 项目来源

Minkon 直接基于 **Komiho** 的 Android 客户端和阅读器开发，起点为提交 `8943788`。继承的阅读器代码来自 MihonSY、TachiyomiSY 及 Mihon。Koharia 用于比较 Komga 书架、图片加载与错误恢复的设计；Shihon 和 iReader KOReader 插件用于研究 SmartOS 翻页接口。[Komiho 基线](https://github.com/ruzhe85/Komiho/tree/8943788b73ecca24f8933f804bcd60346a3ada43) · [MihonSY](https://github.com/ruzhe85/MihonSY) · [TachiyomiSY](https://github.com/jobobby04/TachiyomiSY) · [Mihon](https://github.com/mihonapp/mihon) · [Koharia](https://github.com/Mister-album/Koharia) · [Shihon](https://github.com/conezcc/Shihon) · [iReader 插件](https://github.com/XNTEABDSC/ireader.koplugin)

应用项目采用 Apache License 2.0。第三方组件遵循各自许可，详细的代码来源、版权说明和随包许可证见[第三方说明](THIRD_PARTY.md)与[许可证](LICENSE)。
