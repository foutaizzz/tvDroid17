# Build and sign a release locally. No keystore, password, APK upload or TV command is involved.
param(
    [string]$Keystore = $(if ($env:TVDROID17_KEYSTORE) { $env:TVDROID17_KEYSTORE } else { Join-Path $HOME '.config\tvdroid17\release.keystore' }),
    [string]$KeyAlias = $(if ($env:TVDROID17_KEY_ALIAS) { $env:TVDROID17_KEY_ALIAS } else { 'tvdroid17' })
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $jbr = Get-ChildItem 'C:\Program Files\Android' -Directory -ErrorAction SilentlyContinue |
        ForEach-Object { Join-Path $_.FullName 'jbr' } | Where-Object { Test-Path "$_\bin\java.exe" } | Select-Object -First 1
    if (-not $jbr) { throw 'Set JAVA_HOME to a JDK 17 installation' }
    $env:JAVA_HOME = $jbr
}
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
if (-not $env:TVDROID17_STOREPASS) { throw 'Set TVDROID17_STOREPASS for this signing session' }
if (-not $env:TVDROID17_KEYPASS) { $env:TVDROID17_KEYPASS = $env:TVDROID17_STOREPASS }
if (-not (Test-Path $Keystore)) { throw "Keystore not found: $Keystore" }
# Refuse a keystore inside the repository: it would be committed by a careless `git add -A`.
$repoRoot = (Resolve-Path $PSScriptRoot).Path.TrimEnd('\')
$keystoreDir = (Resolve-Path (Split-Path -Parent (Convert-Path $Keystore))).Path.TrimEnd('\')
if ($keystoreDir.Equals($repoRoot, [System.StringComparison]::OrdinalIgnoreCase) -or
    $keystoreDir.StartsWith($repoRoot + '\', [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "Keystore must live outside the repository: $Keystore"
}
$apksigner = if ($env:APKSIGNER) { $env:APKSIGNER } else {
    $toolchain = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
    if ($toolchain) { Join-Path $toolchain.FullName 'apksigner.bat' }
}
if (-not $apksigner -or -not (Test-Path $apksigner)) { throw 'apksigner not found in the Android SDK' }

.\gradlew.bat assembleRelease --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Gradle release build failed' }
$releaseDir = 'app\build\outputs\apk\release'
$unsigned = Join-Path $releaseDir 'app-release-unsigned.apk'
$metadata = Get-Content (Join-Path $releaseDir 'output-metadata.json') -Raw | ConvertFrom-Json
$output = Join-Path $releaseDir "tvDroid17-v$($metadata.elements[0].versionName).apk"
& $apksigner sign --ks $Keystore --ks-key-alias $KeyAlias `
    --ks-pass env:TVDROID17_STOREPASS --key-pass env:TVDROID17_KEYPASS `
    --out $output $unsigned
if ($LASTEXITCODE -ne 0) { throw 'APK signing failed' }
& $apksigner verify --verbose $output
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed' }
Write-Host "Signed release: $output"
