#requires -Version 7.4
# Run after scripts/prepare-native.ps1 on a VS 2022 C++ build host.
# Compiles the real Moonlight adapter for the host. No device or account needed.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = (Resolve-Path "$PSScriptRoot/../../..").Path
$native = "$root/.build/oss-native"
$out = "$native/interop"
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$cmake = "$sdk/cmake/3.22.1/bin/cmake.exe"

if (!(Test-Path -LiteralPath "$native/sources.mk")) {
    throw 'Run scripts/prepare-native.ps1 first.'
}
& $cmake -S $PSScriptRoot -B $out -G 'Visual Studio 17 2022' -A x64
& $cmake --build $out --config Release --target orbit_interop --parallel 6
& "$out/Release/orbit_interop.exe"
