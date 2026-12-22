#requires -Version 7.4
[CmdletBinding()]
param([switch]$UseLocalEasyTier)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$previousSdk = $env:ANDROID_HOME
$previousPassword = $env:ORBIT_KEY_PASSWORD
Push-Location (Join-Path $root 'android')
try {
    if (!$env:ANDROID_HOME) {
        $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    }
    $tools = Join-Path $env:ANDROID_HOME 'build-tools\36.0.0'
    $signer = (Resolve-Path "$tools\apksigner.bat").Path
    & "$PSScriptRoot\prepare-native.ps1"
    # Run Cargo in its own process to keep Android toolchain env vars local.
    & pwsh.exe -NoProfile -File "$PSScriptRoot\build-network.ps1" -UseLocalEasyTier:$UseLocalEasyTier
    & .\gradlew.bat :app:assembleNonRoot_gameRelease --console=plain
    $apk = (Resolve-Path 'app\build\outputs\apk\nonRoot_game\release\app-nonRoot_game-release-unsigned.apk').Path
    & "$tools\zipalign.exe" -c -P 16 4 $apk
    $archive = [System.IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $notices = @{'LICENSE' = "$root\LICENSE"}
        $noticeRoot = "$root\notices"
        foreach ($name in 'Android.md','Android-ThirdParty.md','EasyTier-LGPL3.txt',
            'android-runtime/NOTICE.txt','rust-runtime/README.txt','rust-runtime/ThirdParty.txt') {
            $notices[$name] = Join-Path $noticeRoot $name
        }
        foreach ($dir in 'android-runtime','rust-runtime') {
            foreach ($file in Get-ChildItem -LiteralPath "$noticeRoot\$dir" -File -Recurse) {
                $name = [IO.Path]::GetRelativePath($noticeRoot, $file.FullName).Replace('\','/')
                $notices[$name] = $file.FullName
            }
        }
        foreach ($name in $notices.Keys) {
            $entry = $archive.GetEntry("assets/licenses/$name")
            if (!$entry.Length) { throw "Missing Android notice: $name" }
            $content = $entry.Open()
            try { $digest = (Get-FileHash -InputStream $content -Algorithm SHA256).Hash }
            finally { $content.Dispose() }
            if ($digest -ne (Get-FileHash -LiteralPath $notices[$name]).Hash) {
                throw "Packaged notice differs from source: $name"
            }
        }
        foreach ($abi in 'arm64-v8a','x86_64') {
            foreach ($lib in 'libmoonlight-core.so','liborbit_net.so') {
                $entry = $archive.GetEntry("lib/$abi/$lib")
                if (!$entry.Length) {
                    throw "Missing Android library $abi/$lib"
                }
                # llvm-strip cannot remove embedded Rust source paths. Check
                # what Gradle actually packaged, including cached libraries.
                $buffer = [byte[]]::new($entry.Length)
                $stream = $entry.Open()
                try { $stream.ReadExactly($buffer, 0, $buffer.Length) }
                finally { $stream.Dispose() }
                $native = [Text.Encoding]::UTF8.GetString($buffer)
                foreach ($location in $HOME, $root) {
                    if ($native.Contains($location, [StringComparison]::OrdinalIgnoreCase) -or
                        $native.Contains($location.Replace('\','/'), [StringComparison]::OrdinalIgnoreCase)) {
                        throw "Local build path in $abi/$lib"
                    }
                }
            }
        }
    }
    finally { $archive.Dispose() }

    # Bind updates to one per-user keystore. Never write a password to the repo
    # or pass it as a process argument. The password file uses Windows DPAPI.
    $keys = Join-Path $env:LOCALAPPDATA 'Orbit\signing'
    $key = Join-Path $keys 'orbit.p12'
    $password = Join-Path $keys 'password.dpapi'
    New-Item -ItemType Directory -Path $keys -Force | Out-Null
    if (!(Test-Path $password) -and !(Test-Path $key)) {
        $random = [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
        $secret = ConvertTo-SecureString ([Convert]::ToBase64String($random)) -AsPlainText -Force
        ConvertFrom-SecureString $secret | Set-Content -LiteralPath $password -NoNewline
        $env:ORBIT_KEY_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
        & keytool.exe -genkeypair -alias orbit -keystore $key -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10950 -dname 'CN=Orbit Local Android' -storepass:env ORBIT_KEY_PASSWORD
    }
    else {
        if (!(Test-Path $password) -or !(Test-Path $key)) {
            throw "Incomplete Android signing identity. Restore both files in $keys to preserve upgrades."
        }
        $secret = Get-Content -Raw -LiteralPath $password | ConvertTo-SecureString
        $env:ORBIT_KEY_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
    }
    $staging = New-Item -Path "$root\.build\android" -ItemType Directory -Force
    $signed = Join-Path $staging 'Orbit-Android.apk'
    & $signer sign --ks $key --ks-key-alias orbit --ks-pass env:ORBIT_KEY_PASSWORD --v4-signing-enabled false --out $signed $apk
    & $signer verify --verbose --print-certs $signed
    $dist = Join-Path $root 'dist'
    New-Item -ItemType Directory -Path $dist -Force | Out-Null
    Copy-Item -LiteralPath $signed -Destination $dist -Force
    Get-FileHash -LiteralPath (Join-Path $dist 'Orbit-Android.apk') -Algorithm SHA256
}
finally {
    $env:ORBIT_KEY_PASSWORD = $previousPassword
    $env:ANDROID_HOME = $previousSdk
    Pop-Location
}
