#requires -Version 7.4
# Build the Moonlight audio and crypto backends from public release sources.
# Source archives can also be placed in .build/oss-native before an offline build.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$cache = (New-Item -ItemType Directory -Path "$root/.build/oss-native" -Force).FullName
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$cmake = "$sdk/cmake/3.22.1/bin/cmake.exe"
$ninja = "$sdk/cmake/3.22.1/bin/ninja.exe"
$toolchain = "$sdk/ndk/28.2.13676358/build/cmake/android.toolchain.cmake"
foreach ($file in $cmake, $ninja, $toolchain) {
    if (!(Test-Path -LiteralPath $file)) { throw "Missing $file. Install Android SDK CMake 3.22.1 and NDK 28.2.13676358." }
}

function Get-OrbitNativeSource([string]$Url, [string]$Sha256) {
    $archive = Join-Path $cache ([IO.Path]::GetFileName($Url))
    if (!(Test-Path -LiteralPath $archive)) {
        curl.exe --fail --silent --show-error --location $Url --output "$archive.download"
        if ((Get-FileHash -LiteralPath "$archive.download").Hash -ne $Sha256) {
            throw "Invalid source archive for $Url"
        }
        Move-Item -LiteralPath "$archive.download" -Destination $archive
    }
    if ((Get-FileHash -LiteralPath $archive).Hash -ne $Sha256) { throw "Invalid cached archive: $archive" }
    $source = [IO.Path]::GetFileName($archive) -replace '\.tar\.(gz|bz2)$', ''
    tar.exe -xf $archive -C $cache
    return $source
}

$mbedtls = Get-OrbitNativeSource 'https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-3.6.8/mbedtls-3.6.8.tar.bz2' 'BC54B818E87F49C0B3281DD85D24ADAEDE0E63B4E822E3FBD49C005A38B9595B'
$opus = Get-OrbitNativeSource 'https://downloads.xiph.org/releases/opus/opus-1.6.1.tar.gz' '6FFCB593207BE92584DF15B32466ED64BBEC99109F007C82205F0194572411A1'

function Build-OrbitNativeLibrary([string]$Abi, [string]$Source, [string]$Target, [string[]]$Options) {
    $out = Join-Path $cache "$Abi/$Target"
    $configure = @(
        '-G', 'Ninja', "-DCMAKE_MAKE_PROGRAM=$ninja", "-DCMAKE_TOOLCHAIN_FILE=$toolchain",
        "-DANDROID_ABI=$Abi", '-DANDROID_PLATFORM=android-24', '-DCMAKE_BUILD_TYPE=Release',
        '-DCMAKE_POSITION_INDEPENDENT_CODE=ON', '-DBUILD_SHARED_LIBS=OFF',
        "-DCMAKE_C_FLAGS=-ffile-prefix-map=$($cache.Replace('\','/'))=orbit-native",
        '-S', "$cache/$Source", '-B', $out
    )
    & $cmake @configure @Options
    & $cmake --build $out --target $Target --parallel ([Math]::Min(8, [Environment]::ProcessorCount))
}

foreach ($abi in 'arm64-v8a', 'x86_64') {
    Build-OrbitNativeLibrary $abi $mbedtls 'mbedcrypto' @('-DENABLE_PROGRAMS=OFF', '-DENABLE_TESTING=OFF')
    Build-OrbitNativeLibrary $abi $opus 'opus' @('-DOPUS_BUILD_TESTING=OFF', '-DOPUS_BUILD_PROGRAMS=OFF')
}

# Keep ndk-build paths relative. Neither host paths nor legacy Artemis .a files
# are inputs to the Android application.
@("ORBIT_MBEDTLS := $mbedtls", "ORBIT_OPUS := $opus") | Set-Content -LiteralPath "$cache/sources.mk" -Encoding ascii
