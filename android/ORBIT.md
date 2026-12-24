# Orbit 平板端

应用 ID 是 `io.kanzei.orbit`，版本 0.1.7（versionCode 8），建议配合 Windows 0.1.7 使用。非 root 包面向 Android 7.0 及以上的 64 位 ARM 平板和 x86_64 模拟器。串流由 Moonlight 的 JNI 库处理，二维码识别在设备内完成，异地直连使用内嵌的 EasyTier。已有用户可以用同签名 APK 覆盖安装，保留配对和配置。

## 共享与扩展模式

- 平板首页左下角可选「共享当前屏」或「虚拟扩展屏」。首次安装和从 0.1.5 及更早版本升级时，首页默认共享当前屏。旧版自动开启和手动开启共用同一项记录，因此扩展模式需要重新选择一次。之后会保存你的选择。
- 共享当前屏请求 Apollo 的 Desktop。显示比例不同时可能留边。请确保物理屏可用，Apollo 未启用无头模式，客户端和 Desktop 也没有强制虚拟屏。电脑端会显示检测到的活动输出。Orbit 不强制重排或禁用 Windows 屏幕。
- 旧会话可能仍占用虚拟屏。确认没有其他人串流并保存工作，在原设备上结束会话，再从首页连接。仅断开或返回首页可能保留原屏幕。
- 需要扩展时，先在电脑空闲时选择「管理设置 → 桌面与虚拟屏 → 添加临时虚拟桌面」，期间请勿启动串流。再在平板选择「虚拟扩展屏」并应用。扩展时鼠标可以移到第二个屏幕。专用应用设置了最后一位客户端离开时终止，实际撤屏仍由 Apollo 和驱动执行。配置保留到主动撤销。
- 已配对电脑可点名称、图标或连接文字。长按打开菜单，电源键独立操作。异地网络按电脑保存。旧版网络需在「异地直连 → 验证旧版网络」核实一次。隧道连通后还要验证电脑证书、身份和配对状态。

从桌面快捷方式或 .art 文件打开时，平板会在唤醒或连接前显示本机保存的电脑名并请求确认。若要替换正在运行的应用，还需单独确认结束会话。

## 电源与恢复

电脑端先进入「后台与电源 → 平板重启电脑」完成单设备授权。平板需设锁屏密码。点已配对电脑卡片右侧的电源图标，选择家庭局域网或异地直连，检查恢复连接。验证通过后可直接取消。重启需另行确认电脑名、操作类型和系统身份。异地重启仅使用这台电脑的 Orbit VPN，直接验证恢复服务，不依赖串流服务。强制重启需要电脑端额外授权，可能丢失未保存的工作。

电脑离线时可选择「局域网 · 唤醒电脑」。首次需要在局域网连接一次，取得真实的有线网卡地址。发送唤醒包无法确认电脑已经开机。整机卡死时需要使用独立的硬件复位设备。详见[恢复权限说明](../SECURITY.md)。

## 首次配对与重连

- **在家使用**　电脑选「01 局域网」并生成配对码。平板连入同一家庭网络，点「扫码配对」，核对电脑地址后确认。之后直接点「连接桌面」，无需启动 VPN。
- **出门前准备**　电脑选「02 异地直连」，开启服务并生成直连码。平板扫码并同意系统 VPN 授权。Orbit 可能替换当前 VPN，仅将本应用发往 `10.126.126.1/32` 的流量引入隧道。配对口令最多有效 3 分钟，直连码还包含长期组网密钥，请勿转发。
- **再次连接**　已配对电脑离线且保存过直连地址和网络时，点「异地直连并打开桌面」。平板会核对目标电脑 ID、配对证书和配对状态，再打开桌面。也可以点右下角「异地直连」→「连接」，VPN 已启动时点「重新检测」。确认电脑身份后点电脑卡片。平板按电脑分别保存网络，同时只连接一个。
- **移除网络**　点电源图标选择「忘记这台电脑的直连网络」，或在「异地直连 → 连接设置」中忘记全部网络。局域网配对保留。电脑重置过密钥时需重新扫描 02 码。

## 串流设置与键鼠

点首页齿轮或左下角「串流设置」。横屏宽窗口在左侧切换页面，窄窗口上下滑动。「应用」保存到当前配置，「取消」丢弃草稿。打开「高级设置」前可以选择是否保存更改。

- **桌面与首页**　默认共享电脑当前屏幕。首页动效有流畅、节能、静止三档，省电或系统关闭动画时停止刷新。动效偏好由整个平板共用。
- **画质与网络**　顶部显示当前已保存方案。选择「手动」统一设定画质，选择「按线路」分别保存局域网与异地参数。这两种方式下「套用推荐」只改草稿，点「应用」后保存到当前配置。
- **智能匹配**　选中并应用后，连接时会根据屏幕分辨率、可用刷新率、目标地址、网络类型和计费状态重新计算目标参数。优先匹配已确认的本地地址和非计费 Wi-Fi 或有线网络，异地和计费网络会控制分辨率及码率。未确定线路时只显示预估。匹配不会改写手动和双档参数，不会测速、切换虚拟屏或在串流中途更改画质。
- **本次串流**　连接后打开串流菜单，点最上方的「本次串流」，查看当次线路、计费状态、画面目标、实际编码和可用的平均解码耗时。实时帧率和掉帧请打开性能统计。
- **触控与键盘**　可选六种触控模式。选择触控板时，单指移动指针，轻点左击，双指轻点右击，上下滑动滚轮。自然触控板双击后拖动，游戏触控板长按后拖动。指点鼠标模式可直接点选目标，长按右击。原生多点触控可选择把手势交给电脑处理。
- **键鼠条**　在「触控与键盘」点「试用键鼠条」可在本机练习。可选在串流开始时显示，也能在串流菜单打开或收起。长按鼠标键保持按下，松手释放。横滑可见组合键、滚轮和键盘入口，点「换边」切换到屏幕另一侧。试用只显示操作反馈。
- **快捷手势**　使用本机手势时，三指轻点切换系统输入法，四指轻点切换全键盘。已启用返回键菜单时可用五指轻点打开串流菜单。系统手势可能先行拦截。外接显示器使用触控板时不会覆盖平板原先选择。

默认沿用手动设置。旧版开启自动切换的配置继续使用「按线路」。切换两项时保留草稿，确认后一起应用。

| 按线路初始值 | 分辨率 | 目标帧率 | 帧调度 | 常规码率 | 计费网络 |
| --- | --- | --- | --- | --- | --- |
| 局域网 | 平板原生 | 120、90 或 60 FPS | 延迟优先 | 60 Mbps | 15 Mbps |
| 异地直连 | 平板原生 | 60 FPS | 均衡 | 25 Mbps | 10 Mbps |

局域网帧率根据当前分辨率下屏幕报告的刷新率选择。每次启动串流时，应用按实际目标地址选方案，`10.126.126.1` 使用异地直连方案，局域网地址使用局域网方案。途中切换 Wi-Fi 或移动网络时，后台会重新检查直连，已启动的串流保留本次参数。需要新方案时退出串流再连接。

常规码率可填 0.5 至 300 Mbps。Android 10 及以上的 Orbit VPN [继承底层链路计费属性](https://developer.android.com/reference/android/net/VpnService.Builder#setMetered(boolean))。系统标记为计费网络时使用右侧码率，填 0 表示常规码率的四分之一。例如手动设为 30 Mbps、计费码率填 0 时，计费网络目标就是 7.5 Mbps。首页显示预计使用的目标码率，实际吞吐和显示帧率请查看串流性能统计。

## 直连状态与后台设置

连通后点「异地直连」查看电脑链路的协议、往返时间（RTT）、探测丢包、电脑 NAT 类型、网络类型和当前 MTU。探测丢包与视频丢帧分别统计。状态通知提供「断开」按钮。Android 13 及以上若未授权通知，可在「异地直连」→「连接设置」点「允许通知以显示链路与断开按钮」，前往系统设置开启通知。

在「连接设置」中可调整以下选项。

- **退出串流后自动断开 VPN**　默认保持连接，也可选 5、15、30 或 60 分钟。串流页面停止后开始计时，再次启动串流会取消计时。系统终止应用或撤销 VPN 授权仍会中断连接。
- **平板隧道 MTU**　默认 1380。热点下反复出现探测丢包时，可试 1360 或 1320，重新连接后在相同网络下比较。此项只调整平板 VPN 和内嵌 EasyTier 的隧道 MTU。电脑端可在「管理设置 → 发现节点与隧道 MTU」选相同数值。
- **备用发现节点**　内置 `tcp://dreamlife.indevs.in:11010` 和 `tcp://us01.225284.xyz:11010`。如有自己的 EasyTier 节点，可在平板「连接设置」和电脑「发现节点与隧道 MTU」中分别填入同一个 `tcp://主机:端口` 或 `udp://主机:端口`，留空可清除自定义节点。它与两个内置节点一起参与发现。节点可见连接元数据，视频只走 P2P，直连失败时不通过节点中继视频。

平板保存 MTU 和备用节点后，断开再连接才会生效。电脑端更改备用节点会重启直连服务并中断当前异地串流，建议在退出串流后修改。

## 直连兼容性

EasyTier 2.6.4 的 RPC 客户端声明接受 Zstd 响应。即使关闭数据压缩，也必须给 EasyTier 启用 `zstd` 功能，否则收到压缩的候选地址时会报 `Invalid CompressionAlgoPb`。Rust 库在编译期检查解码支持。回归测试时请确认目标设备的路由是 UDP P2P，发现节点自身的 TCP 连接只能说明发现服务可用。

## Windows 构建

从仓库根目录运行。使用 PowerShell 7.4 以上、JDK 21、Git、Rust 稳定版及两个 Android target。Android SDK 放在 `%LOCALAPPDATA%\Android\Sdk`，安装 platform 36、Build Tools 36.0.0、NDK 28.2.13676358、CMake 3.22.1。安装 Python 3 和 Visual Studio C++ 构建工具。项目使用 Gradle Wrapper 8.13 和 Android Gradle Plugin 8.12.0。

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
pwsh -NoProfile -File scripts/build-android.ps1
```

构建脚本调用 `scripts/prepare-native.ps1` 校验上游原始源码并编译两种 ABI 的 Mbed TLS 和 Opus，再调用 `scripts/build-network.ps1` 编译 EasyTier 组网库。首次构建需要访问 GitHub、Xiph、Gradle、Google Maven、Maven Central、JitPack 和 crates.io。安装包随附相应的源代码、依赖与重新链接资料，详见[许可和重建说明](../notices/Android.md)。

构建脚本生成 nonRoot_game release 包，校验两种 ABI 的串流和组网库、APK 对齐及签名，将安装包写入 `dist/Orbit-Android.apk`。若直接使用 Android Studio，先从仓库根目录分别运行 `pwsh -NoProfile -File scripts/prepare-native.ps1` 和 `pwsh -NoProfile -File scripts/build-network.ps1`，再打开 `android` 工程。

首次打包会在当前 Windows 用户的 `%LOCALAPPDATA%\Orbit\signing` 创建 `orbit.p12` 和 `password.dpapi`。后者由 Windows DPAPI 保护。后续覆盖安装需要继续使用同一签名。保留该目录和原 Windows 用户的解密权限，切换电脑前先完成密钥迁移。请勿将这两个文件放入源码或分发包。

## 验证

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Push-Location android
try {
    .\gradlew.bat :app:testNonRoot_gameDebugUnitTest --console=plain
} finally {
    Pop-Location
}
& "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --verbose --print-certs dist/Orbit-Android.apk
```

单元测试包含邀请地址校验、Android 布局构造、启动和配置管理。模拟器能检查扫码页、图片识别、配对确认、VPN 授权及启停。实际摄像头对焦、视频硬解和异地连接质量需在目标平板和真实网络上验证。

### 在 Android 模拟器验证拒绝配对

只在专用 Android 模拟器运行这个测试。Windows 的 47989 端口应当空闲。先用 `adb devices` 确认模拟器序列号，再将下方示例值替换为实际序列号。

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = 'emulator-5574'
& $adb -s $serial install -r dist/Orbit-Android.apk
& $adb -s $serial push tests/android/otp_unavailable.png /sdcard/Download/otp_unavailable.png
& $adb -s $serial shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/otp_unavailable.png
python tests/android/otp_unavailable.py
```

在 120 秒内打开 Orbit，选择「扫码配对」和「从图片识别」，选测试图片并确认地址 `10.0.2.2:47989`。模拟器将这个地址映射到 Windows 的本机回环接口。测试服务仅监听 `127.0.0.1`，校验客户端首次配对请求中的 OTP 摘要和客户端证书字段，然后返回一次模拟的 OTP 不可用响应并退出。终端显示 PASS，平板提示生成新二维码，设备仍处于未配对状态。实际成功配对与串流仍需单独验收。

## 代码与依赖来源

Orbit 在 Artemis 基础上修改了首页、扫码配对、连接管理与串流设置。参见 [Android 上游署名与重建说明](../notices/Android.md) 和 [第三方声明原文](../notices/Android-ThirdParty.md)。下列版本对应本仓库引入的源码，构建 Orbit 请使用上文的 Windows 构建步骤。

- [Artemis v20.2.6](https://github.com/ClassicOldSong/moonlight-android/tree/4de0227fb6ae5c9ad9f7cc486aed7c3571f5f62f) 提供 Android 客户端。保留其原始 [README](README.md) 和 [GPLv3 许可证](LICENSE.txt)，其中的上游下载链接指向 Artemis。
- [moonlight-common-c](https://github.com/ClassicOldSong/moonlight-common-c/tree/ad329b240f18826f320ce6a99226b36354b86b59) 及 [enet](https://github.com/cgutman/enet/tree/115a10baa1d7f291ff5b870765610fd3b4a6e43c) 位于 `app/src/main/jni/moonlight-core/moonlight-common-c`，各自附有许可证。
- [Mbed TLS 3.6.8](../notices/Android-ThirdParty.md#mbed-tls-368) 和 [Opus 1.6.1](../notices/Android-ThirdParty.md#opus-161) 的构建方式见 [Build.txt](app/src/main/jni/moonlight-core/Build.txt)。
- [ZXing Android Embedded 4.3.0](https://github.com/journeyapps/zxing-android-embedded/tree/v4.3.0) 和 [ZXing Core 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3) 提供二维码扫描和图片解码，依赖版本见 [app/build.gradle](app/build.gradle)。
- [EasyTier v2.6.4](https://github.com/EasyTier/EasyTier/tree/8428a89d2dabc94c97d370ec607c6ca142473626) 由 [Rust JNI 入口](../network/src/lib.rs) 管理，网络依赖版本记录在 [Cargo.lock](../network/Cargo.lock)。
