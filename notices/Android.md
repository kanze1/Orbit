# Orbit Android 0.1.5 · 许可、源码与重建

© 2026 kanze1。应用 ID `io.kanzei.orbit`，versionCode 6，`nonRoot_gameRelease`。本发行版修改了 Artemis 的首页、扫码配对、证书校验、触控、直连、恢复和画质设置。2026-12-22 改用从源码编译的 Mbed TLS 和 Opus，并加入离线许可。Orbit 自有代码按 GNU GPL 第 3 版分发，不提供担保。保留上游作品的原许可与署名。

## 上游源码

| 组件 | 本仓库采用的版本 | 许可与来源 |
| --- | --- | --- |
| Artemis Android，源自 Moonlight Android | ClassicOldSong/moonlight-android v20.2.6，`4de0227` | [GPLv3 原文](../android/LICENSE.txt) · [上游自述及作者](../android/README.md#authors) |
| moonlight-common-c | ClassicOldSong/moonlight-common-c，`ad329b2` | [GPLv3 原文](../android/app/src/main/jni/moonlight-core/moonlight-common-c/LICENSE.txt) |
| ENet | cgutman/enet，`115a10b` | [Lee Salzman 的 MIT 许可](../android/app/src/main/jni/moonlight-core/moonlight-common-c/enet/LICENSE) |
| EasyTier | v2.6.4，`8428a89` | [LGPLv3 原文](EasyTier-LGPL3.txt) · [固定版本与构建脚本](../scripts/build-network.ps1) |

Artemis 的 README 列出 Cameron Gutman、Diego Waxemberg、Aaron Neyer 和 Andrew Hennessy。Orbit 的 [Android 说明](../android/ORBIT.md#代码与依赖来源) 记录了上游完整提交链接及本仓库的构建方式。GPLv3 的无担保和责任限制见第 15、16 节。

## 取得源码和安装

[同一发布页](https://github.com/kanze1/Orbit/releases/tag/v0.1.5)免费提供以下文件。解压 Orbit-Source-0.1.5.zip 后，按 [Windows 构建步骤](../android/ORBIT.md#windows-构建)构建。首次构建会下载工具和依赖。可以修改源码、调试并用自己的密钥重新签名。Android 拒绝签名不同的覆盖安装，卸载原包会清除本机配对数据。无需原发布者的私钥。

- **Orbit-Source-0.1.5.zip** 包含应用、Moonlight、ENet、JNI 适配、网络模块、构建脚本及锁文件。许可原文见 [GPLv3](../LICENSE) 和 [LGPLv3](EasyTier-LGPL3.txt)。
- **Orbit-Native-sources.zip** 含上游原始源代码归档。将两个 tar 包放进仓库的 `.build/oss-native/` 即可省去下载。[构建脚本](../scripts/prepare-native.ps1)检查哈希，使用 NDK 和 CMake 为 arm64-v8a 和 x86_64 编译。[Android.mk](../android/app/src/main/jni/moonlight-core/Android.mk) 将 Moonlight、ENet、纠错与手柄代码、NDK cpufeatures、[Mbed TLS 3.6.8](Android-ThirdParty.md#mbed-tls-368)（Apache-2.0 选项）和 [Opus 1.6.1](Android-ThirdParty.md#opus-161) 链接进 libmoonlight-core.so。
- **Orbit-Android-Java-sources.zip** 提供 Android 运行依赖的上游源代码和元数据。版本、许可、来源及哈希见 [Android 清单](android-runtime/NOTICE.txt) 和 [解析记录](android-runtime/DEPENDENCIES.json)。OkHttp 公共后缀列表的 [MPL 2.0 源文件](android-runtime/public_suffix_list.dat) 随包提供。
- **Orbit-Rust-Rebuild.zip** 与应用源码一起提供 liborbit_net.so 中 EasyTier 对应的库代码、Orbit 应用侧代码、依赖来源和重新链接说明。EasyTier 及其使用受 LGPLv3 约束。依据第 4(d)(0) 条，可替换、修改或重新链接该库，并为调试这些修改进行逆向工程。参阅 [Rust 许可和重建步骤](rust-runtime/README.txt)、[依赖声明](rust-runtime/ThirdParty.txt) 与 [Rust 标准库声明](rust-runtime/RustLibrary.txt)。

已安装应用中点首页「? → 开源许可 → 查看许可原文」，或解压 APK 查看 assets/licenses。在源码仓库中可沿上述相对链接查阅各自文件。
