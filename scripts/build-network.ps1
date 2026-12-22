param(
    [string[]]$Target=@("aarch64-linux-android","x86_64-linux-android"),
    [switch]$UseLocalEasyTier
)
$ErrorActionPreference="Stop"
$PSNativeCommandUseErrorActionPreference=$true
$root=Split-Path $PSScriptRoot
Set-Location $root
New-Item -ItemType Directory -Force -Path .build | Out-Null
if ($UseLocalEasyTier) {
    if (!(Test-Path -LiteralPath .build/easytier-src/easytier/Cargo.toml -PathType Leaf)) {
        throw 'Restore EasyTier with scripts/collect-rust-notices.py --restore Orbit-Rust-Rebuild.zip first.'
    }
} else {
    if (!(Test-Path .build/easytier-src)) {
        git clone --depth 1 --branch v2.6.4 https://github.com/EasyTier/EasyTier.git .build/easytier-src
    }
    if (!(Test-Path -LiteralPath .build/easytier-src/.git) -or
        (git -C .build/easytier-src rev-parse HEAD) -ne '8428a89d2dabc94c97d370ec607c6ca142473626') {
        throw 'Unexpected EasyTier source version. Use -UseLocalEasyTier only for a trusted local source tree.'
    }
}
$env:PROTOC="$root\.build\protoc\bin\protoc.exe"
if (!(Test-Path $env:PROTOC)) {
    curl.exe -fsSL https://github.com/protocolbuffers/protobuf/releases/download/v33.2/protoc-33.2-win64.zip -o .build/protoc.zip
    if ((Get-FileHash .build/protoc.zip).Hash -ne '376770CD4073BEB63DB56FDD339260EDB9957B3C4472E05A75F5F9EC8F98D8F5') {throw 'protoc hash mismatch'}
    Expand-Archive .build/protoc.zip .build/protoc
}
$env:CARGO_NET_GIT_FETCH_WITH_CLI="true"
$env:CARGO_TARGET_DIR=Join-Path $root ".build/net"
$sdk=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{Join-Path $env:LOCALAPPDATA 'Android/Sdk'}
$ndk=Join-Path $sdk 'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin'
$env:Path="$ndk;$env:Path"
$env:CARGO_PROFILE_RELEASE_OPT_LEVEL="2"
# rustc embeds panic locations even after stripping. Cargo passes flags as
# separate arguments so checkout paths containing spaces are safe.
$cargoHome=if($env:CARGO_HOME){$env:CARGO_HOME}else{Join-Path $HOME '.cargo'}
$env:CARGO_ENCODED_RUSTFLAGS=@(
    '-C','link-arg=-Wl,-z,max-page-size=16384',
    "--remap-path-prefix=$HOME=/home/build",
    "--remap-path-prefix=$cargoHome=/cargo",
    "--remap-path-prefix=$root=/orbit"
) -join [char]31
foreach ($abi in $Target) {
    $name=$abi.Replace("-","_")
    $clang=Join-Path $ndk "${abi}24-clang.cmd"
    Set-Item "env:CC_$name" $clang
    Set-Item "env:AR_$name" "$ndk/llvm-ar.exe"
    Set-Item "env:CARGO_TARGET_$($name.ToUpper())_LINKER" $clang
    cargo build --locked --manifest-path network/Cargo.toml --release --target $abi
    if ($LASTEXITCODE) {throw "Failed build $abi"}
    $androidAbi=@{'aarch64-linux-android'='arm64-v8a';'x86_64-linux-android'='x86_64'}[$abi]
    $out=New-Item -Force -ItemType Directory "android/app/src/main/jniLibs/$androidAbi"
    & "$ndk/llvm-strip.exe" --strip-unneeded "$env:CARGO_TARGET_DIR/$abi/release/liborbit_net.so" -o "$out/liborbit_net.so"
    if ($LASTEXITCODE) {throw "Unable to strip $abi"}
}
