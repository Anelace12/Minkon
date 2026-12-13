# Air 3 Pro 连接 USB 时的电池读数

2026-12-13，Android 14，独立调试包 0.7.0-dev-90（`16a727af`）。[设备和构建](README.md) · [原始读数](air3pro-16a727af-power.csv) · [开始画面](device/air3pro-16a727af-final-recovered.png) · [结束画面](device/air3pro-16a727af-final-power-end.png)

## 数据连接正常，电池持续放电

Mac 在 USB 树中识别到 Air 3 Pro，设备端 `sys.usb.state=mtp,adb`。系统报告 `USB powered: false`、`mIsPowered=false`、`mPlugType=0`，电池为 Discharging。MT6375 充电节点显示 Not charging、USB 类型 Unknown、ONLINE=0。主充电节点 PRESENT=1、ONLINE=0。主机的 USB 供电分配值不代表实测输入电流。未改充电模式、开发者选项或网络，无法据此归因于 USB 调试、端口、线材或固件。

## 亮屏阅读对照

保持原线材、主机、Wi-Fi、显示和阅读设置，USB 反向映射到合成库。竖屏单页，18-1 第三版，第 11 页。静置一分钟，接着每三秒通过 ADB 发一次翻页键，前进 10 次至第 21 页再后退 10 次，最后静置一分钟。每三秒检查前台仍为独立调试包的阅读器。期间不截屏。首尾图内页码、位置、版本、页脚和两端进度均为预期值。服务记录 11 次图像 GET、10 次书目信息 GET 和 10 次进度 PATCH，全部成功。

| 阶段 | 时长 s | 平均放电 mA | 估算功率 W | 估算用电 mAh |
| --- | ---: | ---: | ---: | ---: |
| 静置 | 60.01 | 183.0 | 0.691 | 3.05 |
| 往返翻页 | 60.00 | 264.2 | 0.994 | 4.40 |
| 再静置 | 59.99 | 191.9 | 0.724 | 3.20 |
| 总计 | 180.00 | 213.1 | 0.803 | 10.65 |

每秒读取一次电池节点，181 个样点均为 Discharging，主充电节点均离线，电量 34%，温度 18.0 °C。CSV 中 t_cs 是相对时间（百分之一秒），key 为该次取样后发送的键。按[内核电源接口单位](https://docs.kernel.org/power/power_supply_class.html)和 [Android 电流方向](https://developer.android.com/reference/android/os/BatteryManager#BATTERY_PROPERTY_CURRENT_NOW)，将电池负电流换算为正的放电量。对电流和电流乘电压按实际时间做梯形积分，分界点共用。计量节点 charge_counter 全程为 1001640 µAh，未用它或百分比差来推算短时用电。

翻页段比两次静置均值多约 77 mA（41%）。整机读数包含亮屏、系统、调试、按键注入、解码、预取、同步等开销。单次短测、固定采样相位和传感器刷新频率可能影响结果，不能分离应用本身耗电，也不用于预计续航。下一步用同一线材换直连端口，再对照独立充电器，逐次只改一项。要测阅读续航需在脱离 USB 后按实际节奏长时对照待机和阅读。
