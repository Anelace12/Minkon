<p align="center"><img src=".github/readme-images/app-icon.png" width="96" height="96" alt="Minkon 的猫与书图标"></p>
<h1 align="center">Minkon</h1>
<p align="center">在 Android 手机上或墨水屏上，读自己的 Komga 书库、本地和 NAS 漫画。</p>
<p align="center"><a href="https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk"><strong>下载阅读器 0.2.0</strong></a> · <a href="https://github.com/BallanceHZ/Minkon/releases/tag/v0.2.0">版本说明</a> · <a href="README.en.md">English</a></p>

## 为什么做 Minkon

我平时把漫画放在 NAS 的 Komga 书库里，拿掌阅 Air 3 Pro 来读。读到一半想看眼电量，切回书架想接着挑刚才那一排，偶尔碰到一卷装订方向不同，又只想改这一本。**Minkon 就是围绕这些个人需求，在 Komiho 上继续打磨的阅读器，最用心的地方是墨水屏。**

底子来自 Komiho。按 Komga 的书库、系列和单册浏览、同步进度、下载整册，以及本地、SMB 和 WebDAV 阅读，都沿用上游。熟悉 Mihon 的人也能继续用原来的左右翻页、双页和条漫操作。

**适用设备**　Android 8.0 及以上、ARM64 或 ARMv7 的设备。黑白墨水屏、彩墨屏、普通手机和平板共用一个 APK。首次打开时选显示模式，以后也能在「设置 → 外观」里换。

## 在墨水屏上读得更自在

**读漫画时也能看眼时间。** 点一下屏幕中央，顶部就有「页眉与页脚」。我可以把时间放左上角、页码放在正下方、电量放右下角；你也可以把同一项放在两处。上下两栏共六格，字号、顺序、文字和底色都能调。想让信息离画面远一点，就给栏位留白；想多用一点屏幕，就叠在画面上。

**黑白屏和彩墨屏，各用各的设置。** 黑白模式里的阅读滤镜、页眉页脚颜色收成了灰阶，打开书时默认省去阅读方向浮层。彩墨模式保留封面和阅读配色。书架可以整屏翻，列表与网格只给选中的书描边。那只趴在书后面的黑猫，也是为了在小小的墨水屏图标里一眼就能认出来。

**掌阅的水波纹可以自己挑速度。** 在兼容的 SmartOS 固件上，翻页方向会跟着左读、右读和屏幕旋转走。速度有慢、标准、快三档，默认标准。掌阅 Air 3 Pro 是实际使用和适配的机型。

## 从书架到这一册

**回到刚才挑书的地方。** 「最近」「主页」「库」之间来回切，已加载的书目和浏览位置会保留。重新打开应用会先读已有的本地快照。需要马上看到 NAS 上的新书就点顶栏刷新，平时由前台定时校验当前页，退到后台会暂停。库内搜索只查当前库，换来源时也会清掉上一库的结果。遇到超过 200 册的长系列，也可以一直翻到最后一册。

**一卷改右读，其余照旧。** 阅读菜单现在直接写明你在改哪一册、哪一个系列，还是全局默认。翻页方向和屏幕方向可以各自继承。书名也能按习惯来：标题栏可看 Komga 元数据，也可切回原始文件名。书架上已经单列系列名时，像「系列名 Vol.2」会简化成「Vol.2」，真正的副标题会留下来。

**用手上这台机器挑缩放算法。** Lanczos3 和 Catmull–Rom 是沿用的 CPU 算法。Minkon 把测速放进了阅读器。在「设置 → 阅读」用内置范例比，在阅读器「设置 → 图像」就拿眼前这一页比。看过耗时，点「采用」才会更改设置。公开包使用 CPU 缩放。[组件与模型说明](THIRD_PARTY.md)

<p align="center">
  <img src=".github/readme-images/header-footer-editor.png" width="208" alt="六格页眉页脚编辑器">
  <img src=".github/readme-images/upscaling-benchmark.png" width="208" alt="内置范例的超分测速">
</p>

## 把自己的文件收在一起

「设置 → 存储」里选一个 Minkon 主文件夹，整册下载进 `download/`，备份进 `backup/`，长按保存的漫画页进 `pictures/`。本地漫画可以放进 `local/`，已经分好类的文件夹也可以直接选。换机时可以把自定义页眉页脚一起备份；如果还想带上登录凭据，记得给备份设密码。

## 下载与工具箱

[**安装 Minkon 0.2.0**](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-0.2.0.apk) 后选择显示模式，再填入 Komga 的服务器地址和账号或 API Key。只读本地漫画的话，选好目录就能开读。

[掌阅「系统设置入口」1.2](https://github.com/BallanceHZ/Minkon/releases/download/v0.2.0/Minkon-Settings-1.2.apk) 是顺手做的独立小工具。桌面上找不到开发者选项时，可以从这里打开关于设备、开发者选项或系统设置，也能查看 USB 调试状态。[工具说明](settings-entry/README.md)

## 开发与致谢

这个项目使用 **OpenAI Codex** 协作开发，参与功能实现、代码审查和问题排查。感谢 Komiho、MihonSY、TachiyomiSY 和 Mihon 提供代码基础，Koharia 为书架与加载体验提供参考，Shihon 和 iReader KOReader 插件为掌阅适配提供参考。[项目来源与第三方许可](THIRD_PARTY.md) · [Apache License 2.0](LICENSE)
