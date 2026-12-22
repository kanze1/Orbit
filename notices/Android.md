# Orbit Android 上游署名与发布核对表

Orbit Android 0.1.4（5），应用 ID `io.kanzei.orbit`，构建变体 `nonRoot_gameRelease`。2026-12-21 修改记录包括 Orbit 首页和动效、二维码邀请与证书校验、局域网与异地直连、后台通知、分连接方式的画质设置、双栈传输、局域网唤醒和经设备验证的远程重启。感谢 Artemis、Moonlight 及下列项目的作者和贡献者。

## 上游源码

| 组件 | 本仓库采用的版本 | 许可与来源 |
| --- | --- | --- |
| Artemis Android，源自 Moonlight Android | ClassicOldSong/moonlight-android v20.2.6，`4de0227` | [GPLv3 原文](../android/LICENSE.txt) · [上游自述及作者](../android/README.md#authors) |
| moonlight-common-c | ClassicOldSong/moonlight-common-c，`ad329b2` | [GPLv3 原文](../android/app/src/main/jni/moonlight-core/moonlight-common-c/LICENSE.txt) |
| ENet | cgutman/enet，`115a10b` | [Lee Salzman 的 MIT 许可](../android/app/src/main/jni/moonlight-core/moonlight-common-c/enet/LICENSE) |
| EasyTier | v2.6.4，`8428a89` | [LGPLv3 原文](EasyTier-LGPL3.txt) · [固定版本与构建脚本](../scripts/build-network.ps1) |

Artemis 的 README 列出 Cameron Gutman、Diego Waxemberg、Aaron Neyer 和 Andrew Hennessy。Orbit 的 [Android 说明](../android/ORBIT.md#代码与依赖来源) 记录了上游完整提交链接及本仓库的构建方式。GPLv3 的无担保和责任限制见第 15、16 节。

## APK 原生库

公开源码预览不包含 Artemis 的 `openssl` 和 `libopus` 目录。本地构建时，`scripts/prepare-native.ps1` 从固定提交的 Artemis 归档校验并恢复这两组依赖，生成的目录由 Git 忽略。[Windows 构建说明](../android/ORBIT.md#windows-构建) 给出了命令。发布变体为 `arm64-v8a` 和 `x86_64` 生成以下两个库。

- **libmoonlight-core.so**　[Android.mk](../android/app/src/main/jni/moonlight-core/Android.mk) 列出 Moonlight、ENet、Reed–Solomon 纠错和 SDL 手柄识别代码，并静态链接 Opus、OpenSSL 和 Android NDK cpufeatures。[第三方声明原文](Android-ThirdParty.md) 收录 ENet、纠错代码、Sam Lantinga、Valve、Opus 头文件与 Android Open Source Project 的声明。
- **liborbit_net.so**　[Orbit JNI 接口](../network/src/lib.rs) 集成 EasyTier。[Cargo.toml](../network/Cargo.toml) 列出启用的功能及直接依赖 `easytier`、`futures`、`jni`，版本解析见 [Cargo.lock](../network/Cargo.lock)。EasyTier 本体由构建脚本签出到本地构建目录。

### OpenSSL 和 Opus

Artemis 的 [opensslv.h](https://github.com/ClassicOldSong/moonlight-android/blob/4de0227fb6ae5c9ad9f7cc486aed7c3571f5f62f/app/src/main/jni/moonlight-core/openssl/include/openssl/opensslv.h) 标注 OpenSSL 1.1.1q（2022-07-05）。两个目标架构的 `libssl.a` 和 `libcrypto.a` 含相应版本字符串，`libopus.a` 含 `libopus 1.5.2`。按这两个版本收录了 [OpenSSL LICENSE](Android-ThirdParty.md#openssl-111q) 与 [Opus COPYING](Android-ThirdParty.md#opus-152) 全文，附上官方标签及原文件 SHA-256。

Artemis 归档锁定了本地构建取用的文件。[Build.txt](../android/app/src/main/jni/moonlight-core/Build.txt) 仅列出 moonlight-mobile-deps 和 AppVeyor CI，尚不足以还原每个静态库的具体源码提交和构建参数。

> Copyright 1999-2022 The OpenSSL Project Authors. All Rights Reserved.
>
> This product includes software developed by the OpenSSL Project for use in the OpenSSL Toolkit (http://www.openssl.org/).
>
> This product includes cryptographic software written by Eric Young (eay@cryptsoft.com). This product includes software written by Tim Hudson (tjh@cryptsoft.com).

## Android 直接依赖

以下是 [app/build.gradle](../android/app/build.gradle) 声明的 16 个运行依赖，按本地可核对的 POM、父 POM 和随包文件归类。最终解析版本及传递依赖需要逐版核对。

| 本地证据 | 组件及声明版本 |
| --- | --- |
| Apache License 2.0 | ZXing Android Embedded 4.3.0、ZXing Core 3.5.3、JmDNS 3.6.1、Gson 2.13.1、AndroidX Annotation 1.9.1、Preference 1.2.1、RecyclerView 1.4.0、Material Components 1.12.0 |
| MIT License | ShieldControllerExtensions 1.0.1、SearchPreference v2.5.1 |
| Bouncy Castle Licence | bcprov-jdk18on 1.81、bcpkix-jdk18on 1.81 |
| FreeBSD（POM 原文） | JCodec 0.2.5 |
| 待补组件本身的许可原文 | OkHttp 4.12.0、AndroidX CardView 1.0.0、AppCompat 1.7.1 |

OkHttp 内置 Public Suffix List 数据另有 MPL 2.0 声明，见 [第三方声明原文](Android-ThirdParty.md)。JUnit、AndroidX Test、Robolectric 和 Mockito 在 Gradle 中列为测试依赖。

## 公开分发 APK 前待核对

1. **静态库来源与许可**　逐架构核对实际静态库的源码、补丁、构建方法、文件摘要与附带声明。现有 GPLv3 文本和上游自述中未找到明确的 OpenSSL 链接例外，需核实该组合的分发依据。
2. **对应源码**　按 [GPLv3](../android/LICENSE.txt) 第 4 至 7 节核对修改标记、日期、声明及源码交付方式。为每个 APK 配套保存具体源码提交、外部源码、构建脚本和可复现依赖版本，发布页同时给出相应材料的获取方式。按 [LGPLv3](EasyTier-LGPL3.txt) 第 4 节核对 EasyTier 声明、许可副本以及用户修改后重建、重新链接或替换库所需材料。
3. **随包声明**　核对 Gradle 发布变体和两个 Rust 目标的实际依赖，补齐传递依赖、资源与字体的署名、许可和 NOTICE。分发时检查 APK 或随附材料中能否取得对应原文。仓库中的 Markdown 当前不会自动打进 APK。
4. **发布内容检查**　核对签名、APK 哈希和源码版本，检查解压后的原生库是否含构建账户名与绝对路径。不要将签名文件、配对码、组网密钥或本机诊断日志放入发布包。
