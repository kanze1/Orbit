#requires -Version 7.4
# Restore the exact headers and archives used by the pinned Artemis release.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$module = 'app/src/main/jni/moonlight-core'
$destination = Join-Path $root "android/$module"
$revision = '4de0227fb6ae5c9ad9f7cc486aed7c3571f5f62f'
$digest = '8A92719A1D88100A6579473F26132043117903EEAC4271165FD7D28C3297F507'
$cache = New-Item -Force -ItemType Directory -Path "$root/.build/android"
$archive = Join-Path $cache "artemis-$revision.zip"
if (!(Test-Path -LiteralPath $archive)) {
    curl.exe --fail --silent --show-error --location "https://codeload.github.com/ClassicOldSong/moonlight-android/zip/$revision" --output "$archive.download"
    if ((Get-FileHash -LiteralPath "$archive.download").Hash -ne $digest) { throw 'Unexpected Artemis archive. Verify upstream before updating the pin.' }
    Move-Item -LiteralPath "$archive.download" -Destination $archive
}
if ((Get-FileHash -LiteralPath $archive).Hash -ne $digest) { throw 'Cached Artemis archive failed verification.' }

$prefix = "moonlight-android-$revision/$module/"
$zip = [IO.Compression.ZipFile]::OpenRead($archive)
try {
    foreach ($entry in $zip.Entries) {
        if (!$entry.FullName.StartsWith($prefix, [StringComparison]::Ordinal)) { continue }
        $rel = $entry.FullName.Substring($prefix.Length)
        if ($rel -cnotmatch '^(libopus|openssl)/(Android\.mk|include/(openssl/)?[a-zA-Z0-9_]+\.[hH]|(arm64-v8a|x86_64)/lib(ssl|crypto|opus)\.a)$') { continue }
        $file = Join-Path $destination $rel
        if (!(Test-Path -LiteralPath $file)) {
            New-Item -ItemType Directory -Force -Path (Split-Path $file) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $file)
        }
        if ($rel.EndsWith('.a')) {
            $stream = $entry.Open()
            try { $same = (Get-FileHash -InputStream $stream).Hash -eq (Get-FileHash -LiteralPath $file).Hash }
            finally { $stream.Dispose() }
        } else {
            # An existing developer checkout can use CRLF on Windows.
            $reader = [IO.StreamReader]::new($entry.Open())
            try { $same = $reader.ReadToEnd().ReplaceLineEndings() -ceq [IO.File]::ReadAllText($file).ReplaceLineEndings() }
            finally { $reader.Dispose() }
        }
        if (!$same) { throw "Modified native dependency: $rel" }
    }
}
finally { $zip.Dispose() }
