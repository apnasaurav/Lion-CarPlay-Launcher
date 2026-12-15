$ErrorActionPreference = 'Stop'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
if (-not $sdk) { throw 'Set ANDROID_HOME to the Android SDK directory.' }

$signer = Join-Path $sdk 'build-tools\34.0.0\lib\apksigner.jar'
$store = Join-Path $PSScriptRoot 'my-release-key.jks'
$release = Join-Path $PSScriptRoot 'app\build\outputs\apk\release'
$unsigned = Join-Path $release 'app-release-unsigned.apk'
$signed = Join-Path $release 'LionLauncher-release.apk'
foreach ($file in $signer, $store, $unsigned) {
    if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing required file: $file" }
}
if ([string]::IsNullOrEmpty($env:LIONDRIVE_STORE_PASSWORD)) {
    throw 'Set LIONDRIVE_STORE_PASSWORD in this terminal before signing.'
}

$keyPassword = if ($env:LIONDRIVE_KEY_PASSWORD) { 'env:LIONDRIVE_KEY_PASSWORD' } else { 'env:LIONDRIVE_STORE_PASSWORD' }
$options = @('sign', '--ks', $store, '--ks-pass', 'env:LIONDRIVE_STORE_PASSWORD', '--key-pass', $keyPassword)
if ($env:LIONDRIVE_KEY_ALIAS) { $options += @('--ks-key-alias', $env:LIONDRIVE_KEY_ALIAS) }
$pending = Join-Path $release ("pending-" + [guid]::NewGuid().ToString('N') + '.apk')
try {
    & java -jar $signer @options --v4-signing-enabled false --out $pending --in $unsigned
    if ($LASTEXITCODE -ne 0) { throw 'Release signing failed. Check the local signing configuration.' }
    & java -jar $signer verify --verbose $pending
    if ($LASTEXITCODE -ne 0) { throw 'Release signature verification failed.' }
    Move-Item -LiteralPath $pending -Destination $signed -Force
    Get-Item -LiteralPath $signed | Select-Object FullName, Length
} finally {
    if (Test-Path -LiteralPath $pending) { Remove-Item -LiteralPath $pending }
}
