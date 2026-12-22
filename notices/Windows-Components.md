# Orbit 0.1.5 · Windows 组件与源码

© 2026 kanze1。2026-12-22 修改安装流程和许可入口。Orbit 自有代码以 GNU GPL 第 3 版分发，不提供担保。安装目录的 Notices 中提供 Orbit-GPL-3.0.txt 和第三方声明。[对应源码与构建脚本](https://github.com/kanze1/Orbit/tree/v0.1.5)可以免费获取。各上游组件保留其原许可。

## 随 Windows 安装包分发

| 组件 | 来源 | 随附声明 |
| --- | --- | --- |
| QRCoder 1.7.0 | [源码](https://github.com/Shane32/QRCoder/tree/2dc55ee03cb9abf66ffed7d683cbcce0a141b124) | [MIT](QRCoder-MIT.txt) |
| .NET 与 Windows Desktop 运行时 10.0.16、System.ServiceProcess.ServiceController 10.0.5 | [运行时源码](https://github.com/dotnet/dotnet/tree/70751fcf866e05a69b085a8d9e233b5da81aef80) · [服务组件源码](https://github.com/dotnet/dotnet/tree/a612c2a1056fe3265387ae3ff7c94eba1505caf9) | [MIT 与第三方声明](Windows-DotNet.md) |

上表链接指向实际 NuGet 包标注的源码提交。使用 .NET SDK 10.0.405 x64 发布自包含应用，保留运行时与服务组件原始声明。Windows Desktop 的补充许可及第三方声明分别见 dotnet-license.txt 和 dotnet-third-party.txt。安装包使用 [Inno Setup 6](https://jrsoftware.org/) 制作，见 [Inno Setup 许可](Windows-Inno-Setup.txt)。

## 用户首次启用时独立下载

Windows 安装包不含下列程序或驱动。确认安装串流引擎或启用直连后，Orbit 从对应项目的 GitHub Release 下载原包，核对长度与 SHA-256。未通过时会停止。旧版本留下且通过校验的组件可继续使用。直连 ZIP 只取下列两个程序和 Wintun，并分别核对哈希。下载和验证规则见 [UpstreamPackage.cs](https://github.com/kanze1/Orbit/blob/v0.1.5/desktop/Engine/UpstreamPackage.cs)、[ApolloSetup.cs](https://github.com/kanze1/Orbit/blob/v0.1.5/desktop/Engine/ApolloSetup.cs) 和 [DirectNetwork.cs](https://github.com/kanze1/Orbit/blob/v0.1.5/desktop/DirectNetwork.cs)。

| 组件 | 上游下载及源码 | 参考声明 |
| --- | --- | --- |
| Apollo 0.4.6 原版安装程序 | [上游发布](https://github.com/ClassicOldSong/Apollo/releases/tag/v0.4.6) · [对应版本源码](https://github.com/ClassicOldSong/Apollo/tree/0cd32abaaa141d262477d039ac447b38fe99c394) | [GPL v3](Apollo-GPL3.txt) 和下方 NOTICE |
| EasyTier 2.6.4 的 `easytier-core.exe`、`easytier-cli.exe` | [上游发布](https://github.com/EasyTier/EasyTier/releases/tag/v2.6.4) · [对应版本源码](https://github.com/EasyTier/EasyTier/tree/8428a89d2dabc94c97d370ec607c6ca142473626) | [LGPL v3](EasyTier-LGPL3.txt) 和 [GPL v3](Apollo-GPL3.txt) |
| Wintun 0.14.1 amd64 原版 `wintun.dll` | [WireGuard LLC 预编译包](https://www.wintun.net/builds/wintun-0.14.1.zip) | [预编译文件许可](Wintun.txt) |

Apollo 的安装程序会管理相应的虚拟显示驱动、证书和手柄驱动。详见[安装范围](https://github.com/kanze1/Orbit/blob/v0.1.5/desktop/Engine/README.md)。Android 包内链接的 EasyTier 库另见 Android 分发说明。

## Apollo NOTICE

©2018 Valve Corporation. Steam and the Steam logo are trademarks and/or
registered trademarks of Valve Corporation in the U.S. and/or other countries. All
rights reserved.

## Inno Setup

安装程序使用 [Inno Setup 6](https://jrsoftware.org/) 制作。

Copyright (C) 1997-2026 Jordan Russell. All rights reserved.

Portions Copyright (C) 2000-2026 Martijn Laan. All rights reserved.
