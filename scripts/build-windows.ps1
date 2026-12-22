#requires -Version 7.4
[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    New-Item -Path .build/apollo,dist,logs/windows -ItemType Directory -Force | Out-Null
    function Get-OrbitDependency([string]$Uri,[string]$File,[string]$Sha256) {
        if(!(Test-Path -LiteralPath $File)){
            curl.exe -fsSL $Uri -o "$File.download"
            if ((Get-FileHash "$File.download").Hash -ne $Sha256) {throw "Invalid download: $File"}
            Move-Item -LiteralPath "$File.download" -Destination $File
        }
        if ((Get-FileHash $File).Hash -ne $Sha256) {throw "Hash mismatch: $File"}
    }
    Get-OrbitDependency 'https://github.com/ClassicOldSong/Apollo/releases/download/v0.4.6/Apollo-0.4.6.exe' '.build/apollo/Apollo-0.4.6.exe' '42B2AEFAACB3474511517A56B96EE9F0517F30AC38B5DD2FDA9FD5B478F5021A'
    Get-OrbitDependency 'https://github.com/EasyTier/EasyTier/releases/download/v2.6.4/easytier-windows-x86_64-v2.6.4.zip' '.build/et.zip' '27AF91E270E554709B048BD32327FEFD2DFCE5062AE1E8701AF7550C6F525F84'
    tar -xf .build/et.zip -C .build
    $sdk=if(Test-Path .build/dotnet/dotnet.exe){ "$root\.build\dotnet\dotnet.exe" } else { (Get-Command dotnet.exe).Source }
    $iscc="$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe"
    if(!(Test-Path $iscc)){ $iscc=(Get-Command ISCC.exe).Source }
    & $sdk restore desktop/Orbit.csproj --locked-mode
    & $sdk publish desktop/Orbit.csproj --no-restore -c Release -o .build/win -p:DebugType=None -p:DebugSymbols=false
    & $iscc /Q desktop/Orbit.iss
    Get-FileHash dist/Orbit-Windows-Setup.exe
} finally {Pop-Location}
