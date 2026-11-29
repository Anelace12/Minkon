<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon 的猫与书图标"></p>
<h1 align="center">Minkon</h1>
<p align="center">在 Android 手机上或墨水屏上，读自己的 Komga 书库和 NAS 漫画。</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>下载阅读器 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases">版本记录</a> · <a href="README.en.md">English</a></p>

Minkon 是从个人阅读需求出发的 Komiho 增强版。开发中使用 OpenAI Codex 辅助实现功能、审查代码和运行回归测试。连接 Komga 后，可以按「书库 → 系列 → 单册」找书、同步进度，也可以提前下载整册，在没有网络时继续读。已有漫画文件夹可以直接从本机、SMB 或 WebDAV 打开。

## 适用设备

阅读器 APK 的系统要求为 **Android 8.0 及以上**，一个安装包同时包含 **ARM64 和 ARMv7**。首次启动时选择显示模式，之后可以在「设置 → 外观」切换。

| 你的设备 | 选择的模式 | 阅读体验 |
| --- | --- | --- |
| Android 手机、平板 | 标准 | 彩色书架、分页或条漫阅读，可按作品调整方向与缩放。 |
| 黑白墨水屏阅读器 | 墨水屏 → 黑白 | 书架按整屏翻页，滤镜和文字颜色使用灰阶。页码、时间、电量可排在画面外的留白区。 |
| 彩色墨水屏阅读器 | 墨水屏 → 彩墨 | 使用墨水屏布局，保留彩色封面与阅读配色。 |

**掌阅 Air 3 Pro** 已做真机回归。在支持的 SmartOS 固件上，还可启用原生水波纹翻页，速度有慢、标准、快三档。其他型号的专用翻页效果取决于固件；彩墨模式已检查图像保色，实际彩色面板的显示效果仍待实测。[设备与回归记录](docs/0.2.0-regression.md)

## 与 Mihon、Komiho 的区别

| 项目 | 阅读方式与项目关系 |
| --- | --- |
| **Mihon** | 通用 Android 漫画阅读器，支持扩展来源和多种阅读模式。熟悉 Mihon 的用户可以在 Minkon 继续用左右翻页、条漫和缩放手势；浏览入口围绕自己的 Komga 书库与文件目录组织。[Mihon 项目](https://mihon.app/) |
| **Komiho** | Minkon 的直接代码基线。内置 Komga 接入、进度同步、离线下载、本地 / SMB / WebDAV 阅读、基础墨水屏模式及 CPU 缩放均来自上游。[Komiho 基线](https://github.com/ruzhe85/Komiho/tree/8943788b73ecca24f8933f804bcd60346a3ada43) |
| **Minkon** | 在这套基础上增加黑白与彩墨分档、六格页眉页脚、单册阅读设置覆盖，并改进书库缓存。书架和加载体验也参考了 Koharia。[上游与许可](THIRD_PARTY.md) |

**书架缓存的实际差异**可以在返回书库时看到：Minkon 先显示上次浏览的那一屏，保留翻页位置，并提供手动刷新。Air 3 Pro 上连接同一份合成 Komga 书库，预热后依次返回「最近 / 主页 / 库」，Komiho 基线分别发起 **6 / 5 / 2** 个元数据请求，Minkon 为 **0 / 0 / 0**。冷启动在 NAS 不可达时也能显示已有快照。[对照测试条件](docs/0.2.0-regression.md)

## 阅读时可以怎么调

- **把时间、电量和页码放在想看的位置。** 页眉、页脚各有左中右三格，可以同时启用。每格能放多个项目，独立调顺序、字号、颜色和留白。
- **只给这一册改阅读方向。** 在阅读器「设置 → 阅读模式」选择本册、本系列或全局。翻页方向和屏幕方向分别继承。标题栏则可在「设置 → 常规」切换元数据名称与文件名。
- **用自己的设备试缩放算法。** 公开版提供 Lanczos3 和 Catmull–Rom 两种 CPU 算法。「设置 → 阅读」用内置范例比较耗时，阅读器「设置 → 图像」用当前画面比较。Komiho 的可选厂商 GPU/NPU 运行时及额外模型未随本版分发。[组件说明](THIRD_PARTY.md)

### 界面预览

<table>
  <tr>
    <td align="center"><img src=".github/readme-images/header-footer-editor.png" width="220" alt="六格页眉页脚编辑器"><br><sub>六格页眉页脚编辑器</sub></td>
    <td align="center"><img src=".github/readme-images/upscaling-benchmark.png" width="220" alt="设备内超分测试（模拟器范例）"><br><sub>设备内超分测试（模拟器范例）</sub></td>
  </tr>
</table>

## 安装与连接

1. 安装阅读器，首次启动选择显示模式。[下载主 APK](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk) · [SHA-256 校验文件](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/SHA256SUMS.txt)
2. 添加 Komga 来源，输入服务器地址（含部署子路径，如有），用账号或 API Key 登录。漫画也可以从本机目录或 NAS 共享直接打开。
3. 需要集中保存文件时，在「设置 → 存储」选择 Minkon 主文件夹。整册下载在 `download/`，手动备份在 `backup/`，保存的页面在 `pictures/`。本地漫画可以放在 `local/`，也可另选已有目录。

### 掌阅工具箱

可选的 **系统设置入口 1.2** 是独立应用，可查看开发者模式与 USB 调试状态，打开关于设备、开发者选项或系统设置。只想读漫画时，安装上面的主 APK 即可。[下载工具 APK](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) · [工具说明](settings-entry/README.md)

<details>
<summary>备份与换机</summary>

在「备份与恢复」中导出或还原。无密码备份省略登录凭据；需要迁移凭据时设置备份密码。勾选「阅读设置」也会备份页眉页脚布局。Komga 的书库和阅读列表由服务器管理。

</details>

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
