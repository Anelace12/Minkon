# Mihon 与 MihonSY 上游复核

2026-12-13 · Minkon 基线 `b7df127` · [当前交接](../../air3pro-optimization-plan.md) · [上游关系](../../../THIRD_PARTY.md)

从 GitHub 默认分支各取最近 100 条提交，按阅读器、缓存、备份和交互筛选，再检查相关 diff 及本地调用路径。检索窗口最新记录为 [Mihon main 2cf5477](https://github.com/mihonapp/mihon/commit/2cf5477dd03632af1ba30b5a1a5da0dfaedb8637) 和 [MihonSY master 522a10a](https://github.com/ruzhe85/MihonSY/commit/522a10a5168ad09df802f2ea5c25373249ab7d54)。Minkon 直接基线是 Komiho，不能按日期推断缺少某项修复。未合并上游分支或更新依赖。

## 已复现和修改

### 归档局部读取

[Mihon fb47228](https://github.com/mihonapp/mihon/commit/fb472282a5575db486c7c123321630ba64473b10) 提醒检查 InputStream 的偏移和长度。Minkon 在 ByteBuffer.wrap 后执行 clear，导致 libarchive 可以写整个目标数组。已在 [ArchiveInputStream](../../../core/common/src/main/kotlin/mihon/core/common/archive/ArchiveInputStream.kt) 保留边界，空读取先校验参数再直接返回，短读按实际写入字节数报告。随机读取回调另去掉一个 256 KiB 中间数组和一次整块复制，未测整机内存收益。

隔离 Android 15 API 35 ARM64 模拟器，直接使用 [上轮 -91](../v0.7.0-shelf/README.md) APK 内的类与 libarchive-jni.so，不安装应用。用 [探针](../../../tools/qa/ArchiveReadCheck.java) 在内存生成两条目的 ZIP。目标数组 8 字节，填 99。依次读空范围、偏移 2 的 3 字节、单个无符号字节、尾部短读、EOF 和 EOF 处零长度。检查另一条目首字节 42。

| 读取方式 | 六次返回值 | 最终数组 |
| --- | --- | --- |
| -91 随机访问回调 | 5, -1, -1, -1, -1, -1 | 1, 2, 3, -1, 5, 99, 99, 99 |
| -91 内存映射 | 5, -1, -1, -1, -1, -1 | 1, 2, 3, -1, 5, 99, 99, 99 |
| -93 随机访问回调和内存映射均符合预期 | 0, 3, 255, 1, -1, 0 | 99, 99, 1, 2, 3, 5, 99, 99 |

-91 探针在输出两组错误值后以 137 结束，错误由具体返回值和数组确认，未据退出码推断应用崩溃。-93 探针正常退出，两种模式的首条目和下一条目都通过。[脱敏读数](archive-results.txt)

复验先按[手册](../../../AGENTS.md)构建 Debug 并验签，启用专用 ARM64 模拟器。运行下列命令，脚本只接受模拟器和独立调试包，使用临时目录。

```sh
bash tools/qa/check_archive_read.sh emulator-5578 app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

### 相邻卷拆页与条漫

[MihonSY b56e330](https://github.com/ruzhe85/MihonSY/commit/b56e330478e68de551832fefc3c36d8c4a5a9d59) 用卷号和页码区分待插入的半页。Minkon 的 Komga 卷换版后可复用相同书号和页码，因此[适配器](../../../app/src/main/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerViewerAdapter.kt)按原页对象归属，验证当前页表，移除窗口外的拆页。关闭拆分时回到当前半页对应的原页。保留现有双页配对定位，只在从下一卷回到前卷末页时选择末尾半页。条漫单击的延迟回调加上窗口挂载检查，退出后不再触发点击，尚未做交互实测。

[PagerSplitTest](../../../app/src/test/java/eu/kanade/tachiyomi/ui/reader/viewer/pager/PagerSplitTest.kt) 使用真实适配器和合成章节，替代 Android 视图、主题和通知。前卷 5 页、本卷 2 页、后卷 3 页。相同测试分别运行于原始与修改后的类。

| 场景 | 原实现 | 修改后 |
| --- | --- | --- |
| 前卷末页拆分，本卷重建 | 在长度 2 处插入下标 5，抛出越界异常 | 通过 |
| 左右相邻卷同页号，右向左阅读 | 邻卷半页进入本卷 | 通过 |
| 当前页重复拆分再重建 | 半页丢失 | 通过 |
| 同书号换页表，旧回调晚到 | 误插旧半页 | 通过 |
| 关闭拆分后收到迟到回调 | 残留半页 | 通过 |
| 第二半页关闭拆分 | 未定位到原图 | 通过 |
| 逆向进入末页，再刷新 | 通过 | 通过 |
| 清理已离开窗口的卷 | 通过 | 通过 |

需另用真实宽图和墨水屏检查左右半页的视觉顺序、按键翻页和进度。此轮未连接真机、打开真实书库或改动正式包。

## 其余取舍

- [Mihon 优先下载选中页](https://github.com/mihonapp/mihon/commit/a7674290f7b5fd5512cc7850b8d2d80641f01483)及[仅在当前卷向前加载](https://github.com/mihonapp/mihon/commit/d967fe5dcca9d7af1c06e92494721e7d9970c366)。本地 KomgaPageLoader 已优先开卷页并限制预取窗口。换卷后旧加载器的在途请求是否及时结束，还需慢网下记录两卷请求和取消时机。没有证据把 USB 放电归因于此。
- [Mihon 宽图延迟缩放保护](https://github.com/mihonapp/mihon/commit/22f2fd9266e31b126940e19a1d8bbbe898107bfa)已在 ReaderPageImageView 中实现。
- [Mihon 导航条避开侧边系统栏](https://github.com/mihonapp/mihon/commit/260e053ffe8309634a52cbada74f04377f0d9402)值得用横屏三键导航和挖孔设备核对，避免重复加边距。
- [Mihon 恢复通知串行化](https://github.com/mihonapp/mihon/commit/780b4f6a788705ad04e9478b98257ccd9c168151)与 [MihonSY 通知并发修复](https://github.com/ruzhe85/MihonSY/commit/aed769d0706c033e1f201ea117943c942390dfde)都涉及共享构建器。本地继承的 BackupNotifier 仍有共享对象，要先区分旧恢复入口与 Minkon 自有备份，再用并发恢复测试核实。

## 构建和实测范围

- 源码 `98c67d819624b794d6a82ddd646db1cffd558d2b`，独立 ARM64 Debug `0.7.0-dev-93`，versionCode 25，59049759 字节。APK SHA-256 为 `d4e1402f653c57e6c402e82eb3d748e6be8b7005b0f545a48110516ebc9ef43a`，和上轮 -91 同签名，证书 SHA-256 为 `b54cd854b7ee2955835ff20b3c62e1300eec2fb7835cc9094e8e12e51174838b`。
- JDK 17、Gradle Wrapper 离线构建两个 Debug 包，强制重跑单测。app 518 项、core/common 24 项，合计 542 项，失败、异常和跳过均为 0。包括新增 8 项分页和 2 项归档用例。脚本 23 项、版本链接和文档检查通过。沙箱内单独运行时曾有 30 项因无法打开本地套接字失败，获准的完整 Gradle 复跑中均通过。
- 真机仍为 -91，本轮未安装新包。测试覆盖 Android 上的实际归档读取以及 JVM 上的适配器行为，未重跑整套 UI、性能和用电验收。
