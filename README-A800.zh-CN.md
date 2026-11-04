# DiPlay Legacy · Android 4.4

针对 **iOS 15.8.8 + Android 4.4 车机**的 CarPlay 连接问题，基于 Legacy v0.2.68 保留旧系统兼容层，补入 DiPlay 上游的连接恢复修复，并让 iOS 15 的 iPhone 可以走 USB 有线连接。

## 适用问题

**有线（USB）**：插上 iPhone 后提示：

```text
CarPlay configuration request transferred -1 of 1 bytes
```

DiPlay 原来请求的 USB 模式从 iOS 16 起才支持，iOS 15 及更早版本会直接拒绝。本版在这种情况下改为请求 iPhone 的另一种 USB 网卡模式（模式 3）。

**无线**：iPhone 已完成蓝牙配对，CarPlay 中能看到 DiPlay，但车机停在“控制通道运行中”，随后提示：

```text
no airplay tcp after carplay startsession
```

相关背景见 DiPlay issue [#455](https://github.com/shihabal3amri/DiPlay/issues/455) 和 [#509](https://github.com/shihabal3amri/DiPlay/issues/509)。Issue 中的手机／系统与本次实测不同，仅作为相关故障参考。

## 改了什么

- 保留 Legacy 的 Android 4.4、ARMv7、旧蓝牙和音视频兼容实现。
- 有线：iPhone 拒绝原有的 USB 模式、且模式查询回复与 iOS 12/15 相同时，改为请求模式 3；iOS 16 及以上流程不变。仍被拒时提示“解锁后重新插拔；iOS 15 及更早请升级或改用无线”，诊断日志记录 iPhone 的 USB 模式和配置。
- 无线：保留 IPv4 优先；首次 AirPlay 连接超时后切换地址族；补充延迟 IPv6 等待、地址重新读取和取消保护；修复 KitKat 上 mDNS 套接字的复用。
- 减少音视频解码的临时内存分配，改进 mDNS 服务探测的重试顺序；移除应用内更新，后续版本需手动安装。
- 同步新 Android 的本地网络权限处理，不影响 Android 4.4。

## 下载与使用

**[到 Releases 下载 APK](https://github.com/Ray-Hx/DiPlay-Legacy-Android4.4/releases/tag/v0.2.68-android4.4-usb-ios15-test)**

已反馈有效（2019 款欧尚 A800 / Android 4.4.2）：

- **iPhone 7 / iOS 15.8.8，USB 有线**：本版。
- **iPhone 7 / iOS 15.8.8，无线（同一 Wi-Fi）**：[上一版](https://github.com/Ray-Hx/DiPlay-Legacy-Android4.4/releases/tag/v0.2.68-android4.4-wireless-test)，本版未重新实测无线。

其他设备需自行验证。

这是独立 Debug 测试包（`com.shihab.diplay.hudtest`），可与原版共存，也可直接覆盖安装此前的测试包并保留设置。安装后先停止原版。

- 有线：在设置中选择有线连接；先解锁 iPhone 并保持亮屏，再插线；首次连接时在 iPhone 上点“信任”。
- 无线：在测试版中配对并选择无线连接方式；使用“同一 Wi-Fi”时，手机和车机应连接同一网络。
- 连接方式只能二选一。换用另一种连接方式的手机时，需要在设置中切换。
- 开机自启：设置 → 连接 → 自动连接 → 车机启动后打开。
- 悬浮入口：设置 → 高级 → 悬浮小白点。

有线改动、测试与限制见 [Release 说明](https://github.com/Ray-Hx/DiPlay-Legacy-Android4.4/releases/tag/v0.2.68-android4.4-usb-ios15-test)；无线部分见[详细说明](docs/local/ANDROID44-WIRELESS-DETAILS.zh-CN.md)。

## Contributors / 来源致谢

- [shihabal3amri / DiPlay](https://github.com/shihabal3amri/DiPlay)：DiPlay 原作者、无线连接修复来源。
- [programmerguohuajing / DiPlay-Legacy-Android](https://github.com/programmerguohuajing/DiPlay-Legacy-Android)：Android 4.4 兼容版本来源。
- [libimobiledevice / usbmuxd](https://github.com/libimobiledevice/usbmuxd)：iPhone USB 模式编号及各模式支持的 iOS 版本的公开资料。

本仓库为非官方修改版，保留原项目[许可证](LICENSE)和[第三方声明](docs/THIRD_PARTY_NOTICES.md)。测试 APK 沿用上游公开的实验性运行身份，并非 Apple 认证产品。
