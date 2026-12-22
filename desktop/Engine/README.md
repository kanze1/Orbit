# Orbit 的 Apollo 适配层

目标版本为 [Apollo v0.4.6](https://github.com/ClassicOldSong/Apollo/releases/tag/v0.4.6)，对应源代码提交 `0cd32abaaa141d262477d039ac447b38fe99c394`。上游的 Windows 安装程序没有 Authenticode 签名。Orbit 只执行校验通过的原始安装包，固定 SHA-256 为 `42b2aefaacb3474511517a56b96ee9f0517f30ac38b5dd2fda9fd5b478f5021a`。

## 安装边界

首次安装需要用户在 Orbit 确认并通过 UAC。Windows 安装包不带 Apollo 或驱动，首次启用时从上述 GitHub 发布页下载并校验原始文件。检测到已有 Apollo、Sunshine、SudoVDA 或相同程序的入站规则时停止自动安装。已有 Apollo 服务可直接使用管理员账户登录，原有主机的防火墙、网络及编码设置不会被修改。

上游 [NSIS 安装流程](https://github.com/ClassicOldSong/Apollo/blob/v0.4.6/cmake/packaging/windows_nsis.cmake) 会写入系统 PATH、安装并启动 ApolloService、安装 SudoVDA，以及按需要安装 ViGEmBus 虚拟手柄驱动。其 [驱动脚本](https://github.com/ClassicOldSong/Apollo/blob/v0.4.6/src_assets/windows/drivers/sudovda/install.bat) 会把 SudoVDA 证书加入系统 Root 与 TrustedPublisher 证书存储。安装、驱动或证书变更不会由关闭 Orbit 自动撤销。

全新安装在首次启动前写入 `%ProgramFiles%\Apollo\config\sunshine.conf`，要求音视频加密，关闭 UPnP，管理接口只接受本机请求。安装时用按程序生效的临时拒绝规则覆盖上游的宽泛放行规则。安装后仅允许来自私网 IPv4 的 TCP 47984、47989、48010 和 UDP 47998–48000，检查通过后移除临时拒绝规则。若安装中断，检查设备管理器、ApolloService 及 Windows 防火墙中的 `Orbit - Apollo installation inbound block`，在确认放行范围前保留它。不要向公网映射这些端口。

## 本机信任与配对

Orbit 通过固定地址 `https://127.0.0.1:47990/api/` 管理本机服务，禁用代理与跟随重定向。首次 HTTPS 握手核对 TCP 服务端进程与注册的 ApolloService 安装目录，随后保存证书指纹。用户首次确认初始化时生成管理密码，使用已有账户时仅在登录成功后保存密码。账户和证书指纹由当前 Windows 用户的 DPAPI 保护，保存在 `%LOCALAPPDATA%\Orbit\apollo.dpapi`。先备份管理密码，再重装系统或迁移主机。若证书发生预期内的更新，核对真实安装和管理密码后，退出 Orbit，将本机凭据文件移到安全位置，重新打开 Orbit 并登录。

Apollo 只支持一个管理会话，浏览器登录会使应用会话失效。Orbit 首次连接时可使用保存的密码，其他客户端登录后不会持续抢占会话。仅在用户确认时开放设备控制，新增的权限仅包含启动、查看、列出应用及键鼠、触控和笔输入。Apollo 上游默认把完整权限授予首个配对设备。

二维码使用上游 [OTP](https://github.com/ClassicOldSong/Apollo/blob/v0.4.6/src_assets/common/assets/web/pin.html) 的 `art://` 链接，包含一次性口令和随机短语。有效期三分钟，再次请求会覆盖上一组。二维码是设备接入凭证，请仅向可信设备展示。

## 测试

在仓库根目录运行 `./desktop/Engine/Tests.ps1`。默认使用本仓库的 .NET 10 Windows SDK，也可传入 `-Dotnet` 指定 dotnet.exe。测试仅在回环地址上启动短时 HTTPS 模拟服务，检查身份、会话、DPAPI、配对编码、权限和撤销。防火墙测试只构造未应用的规则。附加 `-Preflight` 会校验 `.build/apollo/Apollo-0.4.6.exe` 并只读检查当前主机是否适合全新安装。测试不会安装 Apollo 或驱动。实际安装、视频传输和真机配对仍需在目标设备验收。

Android 构建完成后运行 `./desktop/Engine/Tests.ps1 -QrInterop` 可验证二维码互通。测试用模拟服务提供的四位字符串 `0012` 和随机测试密钥生成局域网及异地直连两张二维码。Java 测试用 Android 项目缓存的 ZXing Core 3.5.3 解码 QRCoder 生成的 PNG，再调用平板应用实际的 `OrbitInvite.parse`。这一步涵盖了前导零、UTF-8 名称、直连凭据和地址范围，不会读取已保存的真实配对信息。实际摄像头扫码和双方证书交换还需要真机验证。
