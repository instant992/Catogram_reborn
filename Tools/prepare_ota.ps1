# Prepare an OTA asset locally. This script never publishes a release.
param([Parameter(Mandatory=$true)][string]$Apk, [Parameter(Mandatory=$true)][string]$BuildTools)
$ErrorActionPreference = 'Stop'
$source = (Resolve-Path -LiteralPath $Apk).Path
& (Join-Path $BuildTools 'apksigner.bat') verify $source
if ($LASTEXITCODE) { throw 'Signature verification failed' }
$badging = & (Join-Path $BuildTools 'aapt2.exe') dump badging $source
if ($LASTEXITCODE -or $badging -match '^application-debuggable' -or
    !($badging -match "^native-code: 'arm64-v8a'")) { throw 'Expected an ARM64 release' }
if ($badging[0] -notmatch "^package: name='wtf\.foxigram\.app' versionCode='([0-9]+)' versionName='([A-Za-z0-9._-]+)'") {
    throw 'Unexpected package or version'
}
$asset = Join-Path (Split-Path $source) "Catogram-$($Matches[2])-$($Matches[1])-arm64-v8a.apk"
if ($asset -ne $source) { Copy-Item -LiteralPath $source -Destination $asset -Force }
Get-FileHash -LiteralPath $asset -Algorithm SHA256
