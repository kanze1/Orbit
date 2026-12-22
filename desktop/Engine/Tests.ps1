param([string]$Dotnet = "$PSScriptRoot\..\..\.build\dotnet\dotnet.exe", [switch]$Preflight, [switch]$QrInterop)
$ErrorActionPreference = 'Stop'
$target = Join-Path $PSScriptRoot '..\..\.build\apollo\contract-tests'
New-Item -Path $target -ItemType Directory -Force | Out-Null
@'
<Project Sdk="Microsoft.NET.Sdk">
  <PropertyGroup>
    <TargetFramework>net10.0-windows</TargetFramework>
    <OutputType>Exe</OutputType>
    <UseWPF>true</UseWPF>
    <Nullable>enable</Nullable>
    <TreatWarningsAsErrors>true</TreatWarningsAsErrors>
  </PropertyGroup>
  <ItemGroup>
    <FrameworkReference Include="Microsoft.AspNetCore.App" />
    <PackageReference Include="QRCoder" Version="1.7.0" />
    <Compile Include="../../../desktop/Engine/*.cs" />
  </ItemGroup>
</Project>
'@ | Set-Content (Join-Path $target 'Contract.csproj') -Encoding utf8
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'Tests.cs.txt') -Destination (Join-Path $target 'Program.cs')
$fixtureArgs = @($target)
if ($Preflight) { $fixtureArgs += Join-Path $target '..\Apollo-0.4.6.exe' }
& $Dotnet run --project (Join-Path $target 'Contract.csproj') -- @fixtureArgs
if ($LASTEXITCODE) { throw 'Apollo integration contract tests failed.' }
if ($QrInterop) {
    $gradle = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $HOME '.gradle' }
    $dependency = Join-Path $gradle 'caches\modules-2\files-2.1\com.google.zxing\core\3.5.3\ca1349214a356cd7958651b2d5a0e1f3811a9c4b\core-3.5.3.jar'
    if (!(Test-Path -LiteralPath $dependency)) { throw 'Build Android first so Gradle caches ZXing Core 3.5.3.' }
    if ((Get-FileHash -LiteralPath $dependency).Hash -ne '8D8064C1636FDAEF7189DD9055C7D59950A8940A12F2293956446EC3C109FD82') {
        throw 'Incorrect ZXing Core 3.5.3 digest.'
    }
    $invite = Join-Path $PSScriptRoot '..\..\android\app\src\main\java\com\limelight\OrbitInvite.java'
    & javac -encoding UTF-8 -cp $dependency -d $target $invite (Join-Path $PSScriptRoot 'TestInvite.java')
    if ($LASTEXITCODE) { throw 'Java interoperability test compilation failed.' }
    & java "-Djava.awt.headless=true" -cp "$dependency;$target" com.limelight.TestInvite $target
    if ($LASTEXITCODE) { throw 'Java QR interoperability test failed.' }
}
