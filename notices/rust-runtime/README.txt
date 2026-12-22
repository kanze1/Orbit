Orbit Android • Rust 网络模块与可重新链接材料

liborbit_net.so 用到了 EasyTier 2.6.4 的库代码。EasyTier 及该库的使用受 GNU Lesser General Public License v3 约束。原作者见 EasyTier 项目及各文件中的著作权声明。Orbit 的 JNI 适配器以 GPL-3.0-only 提供。允许修改 EasyTier、重新组合或重新链接应用，并为调试这些库修改进行逆向工程。没有额外限制。许可与免责条款见随附的 LICENSE（GNU GPL v3）和 EasyTier-LGPL3.txt（GNU LGPL v3）。

该目录下的 ThirdParty.txt 汇总两个 Android 目标的 Cargo 依赖、构建工具、原文和取源地址。RustLibrary.txt 来自用于构建的 Rust 标准库版权文档。保留了同一包提供的多种可选许可，嵌套组件各自保留原条款。外部代码未重新许可。

源码和修改方法

在 https://github.com/kanze1/Orbit/releases 选择与本机版本相同的发布，免费获取 Orbit 源码和同页的 Orbit-Rust-Rebuild.zip。后者提供 LGPLv3 §4(d)(0) 所需的 EasyTier Android 库源码、生成器、应用侧 Rust 源码、双目标构建脚本和锁文件。EasyTier 源码取自 https://github.com/EasyTier/EasyTier/tree/8428a89d2dabc94c97d370ec607c6ca142473626 。归档中的 sources/EasyTier 保留 Android 构建对应的根清单、库和 RPC 构建器，省略无关的 Windows 驱动、Web 与 GUI 等工作区。sources/git 与 sources/crates 提供普通依赖的源码，略去无关的测试夹具和其他平台预编译对象。ThirdParty.txt 中的 SHA-256 对应 crates.io 原始归档。重新构建时 Cargo 依据 Cargo.lock 在线获取包括构建工具和过程宏在内的原始依赖。

MPL 2.0 适用文件的未改动源代码和各自许可在 sources/crates 的 attohttpc、option-ext、webpki-roots 源包中，也可按 ThirdParty.txt 的链接逐包获取。这些文件继续按 MPL 2.0 提供。相关许可和声明与同一发布的其他原文一起分发。

1. 按 Orbit 源码根目录 README 和 android/ORBIT.md 准备 Windows x64、PowerShell 7.4+、Git、Python 3.11+、Rust MSVC 工具链、Android SDK 和指定 NDK。运行 rustup target add aarch64-linux-android x86_64-linux-android。以下操作在新解压的完整 Orbit 源码根目录执行。首次构建需要联网。
2. 核对同一发布的补充包校验值，把 Orbit-Rust-Rebuild.zip 放入源码根目录。执行 python scripts/collect-rust-notices.py --restore Orbit-Rust-Rebuild.zip 将库还原到 .build/easytier-src。此操作不会覆盖已有目录。仅构建网络模块时也可在补充包自身解压出的目录内执行，参数填写原始 ZIP 的路径。
3. 在 .build/easytier-src/easytier 中编辑所需库源码。若改变 Rust 依赖，可在 network 中用 cargo update -p 包名更新对应锁定项。
4. 运行 pwsh -NoProfile -File scripts/build-network.ps1 -UseLocalEasyTier 重新编译和链接。两个 ABI 的新库会写到 android/app/src/main/jniLibs/arm64-v8a 和 x86_64。省略此开关时，脚本要求上游 Git 检出并核验固定提交。
5. 在完整 Orbit 源码中运行 pwsh -NoProfile -File scripts/build-android.ps1 -UseLocalEasyTier 以自己的密钥构建并签名。没有原作者签名密钥也能修改、构建和安装。Android 拒绝不同签名的覆盖安装，可在独立的测试设备或卸载原版本后安装自行签名版本。卸载会清除应用数据，需重新配对。

复核声明时，在同一台 Windows 打包机完成两个 ABI 的常规构建并安装 rust-docs 组件后，用 Python 3.11 以上版本执行 python scripts/collect-rust-notices.py。该脚本会读取本地 Cargo 源缓存，更新两个文本清单，并在 .build/oss-rust 下生成补充源码包。
