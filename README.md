# Orbit

**用 Android 平板连接自己的 Windows 桌面。** 在家扫码配对，出门后通过点对点网络直连。电脑和触控屏各自保留一套适合自己的操作方式。

**[0.1.7 测试版](https://github.com/kanze1/Orbit/releases/tag/v0.1.7)**　新增智能匹配、本次串流详情、平板分栏设置与串流键鼠条，改进触控手势及 Windows 窗口缩放。详见[使用指南](docs/USAGE.md)。

[Windows 安装程序](https://github.com/kanze1/Orbit/releases/download/v0.1.7/Orbit-Windows-Setup.exe) · [Android 安装包](https://github.com/kanze1/Orbit/releases/download/v0.1.7/Orbit-Android.apk) · [校验值](https://github.com/kanze1/Orbit/releases/download/v0.1.7/SHA256SUMS.txt) · [稳定版](https://github.com/kanze1/Orbit/releases/latest)

Windows 安装包未做 Authenticode 签名。首次安装串流引擎或启用异地直连时，电脑需要访问 GitHub 下载并校验对应的官方组件。Android APK 已签名。安装前核对随附的 SHA256SUMS.txt。

[使用指南](docs/USAGE.md) · [平板画质和触控](android/ORBIT.md) · [主机与权限](desktop/Engine/README.md) · [参与开发](CONTRIBUTING.md)

![Orbit Windows 配对页，使用演示设备名和测试地址](docs/windows.png)

## 连接方式

| | 01 局域网 | 02 异地直连 |
| --- | --- | --- |
| 第一次连接 | 在同一家庭网络扫电脑上的配对码 | 出门前在电脑开启 Orbit Direct，扫描专用码并授权 Android VPN |
| 之后连接 | 直接点电脑卡片 | 已保存直连记录时点「异地直连并打开桌面」 |
| 视频路径 | 本地网络 | 加密 P2P 隧道，打洞失败时显示原因，不转发视频 |
| 按线路初始值 | 原生分辨率，最高 120 FPS，60 Mbps | 原生分辨率，60 FPS，25 Mbps |

在平板「串流设置 → 画质与网络」选择手动、按线路或智能匹配。智能匹配在连接时根据目标地址、屏幕及网络类型估算参数，保留原来的双档设置。实际帧率取决于主机显示模式、编码、网络和终端解码能力。可单独设置计费网络的目标码率。

Windows 端提供任务栏快捷操作、托盘、插电睡眠检查、NVENC 参数和逐设备授权。Android 端支持触控、外接键鼠、切网重探、直连统计和退出串流后的可选断开计时。切换网络可能中断当前串流。

**使用前请了解**　首次安装串流引擎会安装系统服务、驱动和证书，并配置防火墙。首台配对设备默认获得完整控制权限。02 配对码还含长期组网密钥，勿将截图发到公开渠道。异地模式使用公开发现节点，节点可以看到连接元数据。详见[安全说明](SECURITY.md)。

## 电源与恢复

支持检查开机自启、局域网唤醒、蓝屏自动重启，以及通过局域网或加密 P2P 请求重启 Windows。电脑端默认不开启重启服务。指定一台可信平板后，可在电脑卡片右侧检查恢复连接。完全死机时需要独立复位硬件。请先阅读[授权和撤销说明](SECURITY.md)。

## 从源码构建

建议在 Windows x64 的短路径目录构建，例如 `C:\src\orbit`。在仓库根目录使用 PowerShell 7.4 以上版本，首次构建需要外网访问。

### Windows 主机

需要 .NET 10 x64 SDK（本次使用 10.0.405）、Inno Setup 6 和 Git。安装程序支持 Windows 10 2004 以上版本及 Windows 11。

```powershell
pwsh -NoProfile -File scripts/build-windows.ps1
```

脚本下载并核对 Apollo 0.4.6 和 EasyTier 2.6.4 的哈希，生成 `dist/Orbit-Windows-Setup.exe`。构建过程不会安装驱动或启动远程服务。打开安装包前请阅读[安装范围](desktop/Engine/README.md)。

### Android 客户端

需要 JDK 21、Android SDK 36、Build Tools 36.0.0、NDK 28.2.13676358、CMake 3.22.1、Python 3、Rust stable、Git、Visual Studio C++ 构建工具。客户端支持 Android 7.0 以上的 ARM64 或 x86_64 设备。

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
pwsh -NoProfile -File scripts/build-android.ps1
```

脚本校验 Mbed TLS 和 Opus 原始源码归档，构建串流与网络模块，校验 APK 并用当前 Windows 用户的本地密钥签名。产物位于 `dist/Orbit-Android.apk`。后续覆盖安装需要同一签名，详见[构建与签名](android/ORBIT.md)。

## 项目组成

| 路径 | 内容 |
| --- | --- |
| [desktop](desktop) | WPF 主机界面、Apollo 本机管理、托盘和配对 |
| [android](android/ORBIT.md) | 基于 Artemis 的 Android 客户端和 Moonlight 串流内核 |
| [network](network) | EasyTier 的 JNI 适配和两端共用的直连策略 |
| [tests](tests) | 桌面界面、回环组网及配对测试 |
| [scripts](scripts) | 构建、依赖恢复与校验 |

## 来源与许可

Orbit 是独立社区项目。感谢 [Apollo](https://github.com/ClassicOldSong/Apollo)、[Artemis](https://github.com/ClassicOldSong/moonlight-android)、[Moonlight](https://github.com/moonlight-stream) 和 [EasyTier](https://github.com/EasyTier/EasyTier) 的作者与贡献者。

Orbit 自有代码使用 [GNU GPL v3.0（GPL-3.0-only）](LICENSE)。引入的代码及其他组件分别保留原许可。请查看 [Android 组件](notices/Android.md)、[Windows 组件](notices/Windows-Components.md) 和[第三方声明](notices/)。本次发布的依赖源码及 EasyTier 重新链接材料与安装包在同一页面免费提供。
