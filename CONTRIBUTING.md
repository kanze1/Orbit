# 参与 Orbit 开发

从[构建说明](README.md)开始。提交请说明问题、变更原因、验证步骤以及影响范围。涉及配对、授权或网络的变更，请附原问题的回归测试。

## 本地验证

在 Windows PowerShell 7.4 以上版本中，从仓库根目录执行以下命令。需要 .NET 10、JDK 21 和 Android SDK。首次运行请先安装构建说明中的工具。

```powershell
New-Item -Force -ItemType Directory .build | Out-Null
dotnet run --project tests/windows -c Release
pwsh -NoProfile -File scripts/prepare-native.ps1
Push-Location android
try {
    .\gradlew.bat :app:testNonRoot_gameDebugUnitTest --console=plain
} finally {
    Pop-Location
}
pwsh -NoProfile -File desktop/Engine/Tests.ps1 -Dotnet (Get-Command dotnet.exe).Source -QrInterop
```

Windows 测试以测试数据渲染主窗口。Apollo 接口测试仅使用本地模拟服务。二维码测试需要先通过 Gradle 下载 ZXing。构建 Windows 安装包后，可用 Python 运行 `python tests/peer_smoke.py`，用两个临时回环节点检查 UDP 直连。

## 提交前

1. 分开描述单元测试、模拟器与真机结果。测试延迟时列明网络、分辨率、帧率和编码参数。
2. 不提交设备数据、签名文件、私有编译路径或本地构建产物。请参考[安全说明](SECURITY.md)。
3. 改动上游代码时保留原作者和许可声明，在相应的 `notices` 文件中说明修改范围、版本与日期。
