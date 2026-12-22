# Windows 组件与源码

Windows 安装包包含以下组件。Apollo 与 EasyTier 分别作为独立程序运行，Orbit 通过本机管理接口和命令行调用它们。即使用户没有启用对应功能，发布完整安装包也会分发这些文件。

| 组件 | 来源 | 随附声明 |
| --- | --- | --- |
| Apollo 0.4.6 原版安装程序 | [上游发布](https://github.com/ClassicOldSong/Apollo/releases/tag/v0.4.6) · [对应版本源码](https://github.com/ClassicOldSong/Apollo/tree/0cd32abaaa141d262477d039ac447b38fe99c394) | [GPL v3](Apollo-GPL3.txt) 和下方 NOTICE |
| EasyTier 2.6.4 的 `easytier-core.exe`、`easytier-cli.exe` | [上游发布](https://github.com/EasyTier/EasyTier/releases/tag/v2.6.4) · [对应版本源码](https://github.com/EasyTier/EasyTier/tree/8428a89d2dabc94c97d370ec607c6ca142473626) | [LGPL v3](EasyTier-LGPL3.txt) 和 [GPL v3](Apollo-GPL3.txt) |
| Wintun 0.14.1 amd64 原版 `wintun.dll` | [WireGuard LLC 预编译包](https://www.wintun.net/builds/wintun-0.14.1.zip) | [预编译文件许可](Wintun.txt) |
| QRCoder 1.7.0 | [源码](https://github.com/Shane32/QRCoder/tree/2dc55ee03cb9abf66ffed7d683cbcce0a141b124) | [MIT](QRCoder-MIT.txt) |
| .NET 与 Windows Desktop 运行时 10.0.16、System.ServiceProcess.ServiceController 10.0.5 | [运行时源码](https://github.com/dotnet/dotnet/tree/70751fcf866e05a69b085a8d9e233b5da81aef80) · [服务组件源码](https://github.com/dotnet/dotnet/tree/a612c2a1056fe3265387ae3ff7c94eba1505caf9) | [MIT 与第三方声明](Windows-DotNet.md) |

## 分发说明

- `scripts/build-windows.ps1` 记录 Apollo 和 EasyTier 下载地址与 SHA-256，`desktop/Orbit.iss` 列出打包文件。Orbit 源码包不含这些上游源码。在线分发二进制时，请按 GPL v3 第 6(d) 条在下载处标明完整对应源码的免费获取方式，并持续保证可用。核对上游子模块、构建脚本与依赖是否齐全。
- Apollo 安装程序内的 SudoVDA、ViGEmBus 等组件需分别核对再分发条件。Wintun 的预编译许可第 3 条仅允许在规定条件下随通过 `wintun.h` 许可接口调用它的软件一同分发。保留原版 DLL 和声明。
- Android 的 `liborbit_net.so` 链接 EasyTier。采用 LGPL v3 第 4(d)(0) 条分发时，需提供相应库源码与可重新链接的应用代码，保留构建脚本、依赖锁文件和必要的安装说明，允许替换库及为调试修改而进行的逆向工程。随应用提供 LGPL v3、GPL v3 及适用声明。

## Apollo NOTICE

©2018 Valve Corporation. Steam and the Steam logo are trademarks and/or
registered trademarks of Valve Corporation in the U.S. and/or other countries. All
rights reserved.

## Inno Setup

安装程序使用 [Inno Setup 6](https://jrsoftware.org/) 制作。

Copyright (C) 1997-2026 Jordan Russell. All rights reserved.

Portions Copyright (C) 2000-2026 Martijn Laan. All rights reserved.
