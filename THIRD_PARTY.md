# 上游、版权与第三方组件

Minkon 的应用代码沿用 Apache License 2.0。上游作者保留各自贡献的版权。这个仓库发布的是 Minkon 的修改版；Komiho、Mihon 系列、Komga 和掌阅均为各自独立的项目或产品。[项目许可证](LICENSE) · [随 APK 分发的声明与许可证](app/src/main/publicAssets/licenses/NOTICES.txt)

## 源码沿革

| 项目 | 与 Minkon 的关系 |
| --- | --- |
| [Komiho](https://github.com/ruzhe85/Komiho/tree/8943788b73ecca24f8933f804bcd60346a3ada43) | **直接源码基线**。继承其 Android 客户端、Komga 接入、本地及网络文件浏览、阅读器和图像处理代码。基线为提交 `8943788b73ecca24f8933f804bcd60346a3ada43`。 |
| [MihonSY](https://github.com/ruzhe85/MihonSY) · [TachiyomiSY](https://github.com/jobobby04/TachiyomiSY) · [Mihon](https://github.com/mihonapp/mihon) | **经 Komiho 继承的阅读器代码**。感谢 Javier Tomás、Tachiyomi 与 Mihon 的贡献者、TachiyomiSY 贡献者，以及 ruzhe85 和后续维护者。MihonSY 的图像处理致谢还列有 [mihon_img_upscale](https://github.com/HaoweiLi97/mihon_img_upscale)。 |

Minkon 在该基线上修改了显示模式、书架分页、Komga 加载和进度处理、页眉页脚、SmartOS 适配、主文件夹、备份和发布配置。Minkon 使用自己的包名和[猫与书图标源稿](app/artwork/minkon-mark.svg)。

## 行为参考与服务兼容

- **Mihon 和 MihonSY**：参考 [Mihon 归档局部读取修复](https://github.com/mihonapp/mihon/commit/fb472282a5575db486c7c123321630ba64473b10)及 [MihonSY 拆页与条漫修复](https://github.com/ruzhe85/MihonSY/commit/b56e330478e68de551832fefc3c36d8c4a5a9d59)，在 Minkon 中按原页对象核对拆页归属，保留 Komga 换版及进度逻辑。[实现取舍和验证](docs/ui-qa/v0.7.0-upstream/README.md)
- **Koharia**：对照其 Komga 书库、页面加载、相邻页预取和跨页错误恢复，Minkon 在自身阅读器中实现相应改动。[Koharia v0.7.5](https://github.com/Mister-album/Koharia/tree/v0.7.5)
- **Shihon**：参考 SmartOS 翻页效果的提交时机，以及在 README 中提供独立 SmartOSProbe 检测器的发布方式。Minkon 自行实现掌阅适配和 Settings Entry，工具以独立 APK 随 Minkon 发布。[翻页实现](https://github.com/conezcc/Shihon/blob/078878616ad79fa7b9d59f2924d3ed6de263d5e3/app/src/main/java/eu/kanade/tachiyomi/util/system/SmartOsPageTurnEffect.kt) · [官方工具说明](https://github.com/conezcc/Shihon/blob/078878616ad79fa7b9d59f2924d3ed6de263d5e3/README.md)
- **iReader KOReader 插件**：参考 Air 3 Pro 固件命令、屏幕旋转和刷新方向的设备实测记录。[ireader.koplugin](https://github.com/XNTEABDSC/ireader.koplugin)
- **Komga**：Minkon 通过服务器 API 访问用户自己的库。服务器由用户单独部署。[Komga](https://github.com/gotson/komga) · [官方文档](https://komga.org/)

## 发布包中的组件

| 组件 | 用途、许可及对应来源 |
| --- | --- |
| libmobi v0.12 | MOBI/AZW 读取。Bartek Fabiszewski 等作者的库文件声明 LGPL-3.0-or-later，由 [CMake](app/src/main/cpp/CMakeLists.txt) 编译为独立的 `libmobi.so`，通过 JNI 包装使用。发行源码包含相应的 [C 源码和版本记录](app/src/main/cpp/mobi/VENDOR.md)。[上游版本](https://github.com/bfabiszewski/libmobi/tree/v0.12) · [LGPL](app/src/main/publicAssets/licenses/libmobi-LGPL-3.0.txt) · [GPL](app/src/main/publicAssets/licenses/GPL-3.0.txt) |
| image-decoder | 图像解码，Gradle 坐标为 `com.github.ruzhe85:image-decoder:0b61f3e`，MPL-2.0。该版本的对应源码可从[固定提交](https://github.com/ruzhe85/image-decoder/tree/0b61f3e)取得。[许可文本](app/src/main/publicAssets/licenses/image-decoder-MPL-2.0.txt) |
| PdfiumAndroid / PDFium | PDF 处理。Android 封装适用 Apache-2.0，PDFium 引擎附带 BSD 条款和独立署名。[PdfiumAndroid 2.0.3](https://github.com/johngray1965/PdfiumAndroidKt/tree/2.0.3) · [完整声明](app/src/main/publicAssets/licenses/pdfiumandroid-LICENSE.txt) |
| libarchive-android / libarchive | 漫画归档读取。Android 封装为 Apache-2.0，原生库按其 BSD 条款及各文件声明分发。[Android 封装 1.1.6](https://github.com/zhanghai/libarchive-android/tree/v1.1.6) · [原生库声明](app/src/main/publicAssets/licenses/libarchive-LICENSE.txt) |
| SQLCipher / SQLCipher for Android | 本地数据库，采用 Zetetic 的许可与版权声明。[Android 声明](app/src/main/publicAssets/licenses/sqlcipher-android-LICENSE.txt) · [引擎声明](app/src/main/publicAssets/licenses/sqlcipher-LICENSE.txt) |
| SMBJ、PhotoView、DirectionalViewPager | 分别用于 SMB 2/3、图片缩放和翻页。各上游声明 Apache-2.0。[SMBJ](https://github.com/hierynomus/smbj) · [PhotoView](https://github.com/Baseflow/PhotoView) · [DirectionalViewPager](https://github.com/tachiyomiorg/DirectionalViewPager) |

本地原生库与 Maven/AAR 依赖的来源不同。Gradle 根据发行变体生成 `res/raw/aboutlibraries.json`；上表补充其中缺失或未细分的许可证。发行 APK 的 `assets/licenses/` 另附主要原生组件的版权与许可文本。可运行以下命令查看实际变体的完整依赖树。

```sh
./gradlew :app:dependencies --configuration releaseRuntimeClasspath
```

## 可选的厂商运行时与模型

从 Komiho 继承的增强代码包含面向 ncnn/Vulkan、Qualcomm QNN 和 LiteRT 的适配。公开构建保留 Lanczos3 与 Catmull–Rom CPU 缩放，默认关闭 ncnn/QNN 后端及其附带模型与可选 LiteRT/MediaTek 运行时。开发环境中的 QNN SDK 头文件、QNN 运行时、预编译 ncnn SDK 和 W2xEX 模型包不随本仓库公开分发。模型权重、SDK 头文件和二进制运行时各有自己的许可；可选适配代码与已取得的运行时分开管理。[ncnn 上游](https://github.com/Tencent/ncnn) · [LiteRT 上游](https://github.com/google-ai-edge/LiteRT)

## 配套工具

[Settings Entry](settings-entry/README.md) 使用 Android 系统 Intent 和原生控件，图标为模块中的滑杆矢量图。公开 Release 的 `Minkon-Settings-1.2.apk` 由该模块单独构建。
