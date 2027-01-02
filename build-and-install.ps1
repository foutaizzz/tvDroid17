# Windows version of build-and-install.sh: build the launcher APK and install it on the TV as the
# default home screen. Uses Android Studio's bundled JDK and the default SDK location unless
# JAVA_HOME / ANDROID_HOME are set.
#
# Usage: .\build-and-install.ps1 -TvHost TV_IP [-StockLauncher com.google.android.tvlauncher] [-DisableStockLauncher]
param(
    [string]$TvHost = $env:TV_HOST,
    [string]$StockLauncher = 'com.google.android.tvlauncher',
    [switch]$DisableStockLauncher
)
$ErrorActionPreference = 'Stop'
# Pipe plain UTF-8 to native commands; the default here prepends a BOM that corrupts the first command.
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
if (-not $TvHost) { throw 'pass -TvHost <tv ip> or set $env:TV_HOST' }
$env:TV_HOST = $TvHost
Set-Location $PSScriptRoot

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $jbr = Get-ChildItem 'C:\Program Files\Android' -Directory -ErrorAction SilentlyContinue |
        ForEach-Object { Join-Path $_.FullName 'jbr' } | Where-Object { Test-Path "$_\bin\java.exe" } | Select-Object -First 1
    if (-not $jbr) { throw 'Set JAVA_HOME to a JDK 17+ (Android Studio ships one in its jbr folder)' }
    $env:JAVA_HOME = $jbr
}
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
# Always refresh the machine-specific path: the project may have been copied from Linux or another PC.
# UTF-8 without BOM: an ASCII-only write would corrupt a non-ASCII SDK path, Out-File -Encoding utf8 adds a BOM.
# A Java properties file treats ':' and '\' specially, so escape both (lint checks this too).
$sdkProperties = $sdk -replace '\\', '/' -replace ':', '\:'
[System.IO.File]::WriteAllText((Join-Path (Get-Location) 'local.properties'), "sdk.dir=$sdkProperties`n")

.\gradlew.bat assembleDebug -q --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed' }

$apk = 'app\build\outputs\apk\debug\app-debug.apk'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
if (-not (Test-Path $adb)) { throw "Android SDK adb not found at $adb" }
& $adb connect $(if ($TvHost -match ':') { $TvHost } else { "$TvHost`:5555" })
if ($LASTEXITCODE -ne 0) { throw 'Could not connect to the TV over ADB' }

function Assert-NoAdbError([object[]]$Output, [string]$Message) {
    $text = $Output | Out-String
    if ($LASTEXITCODE -ne 0 -or $text -match 'Exception|Error|Failure|permission denied|not a changeable|not found') {
        throw "$Message`n$text"
    }
}

# Do not change Home or the stock launcher until installation is confirmed.
$installOutput = & $adb install -r $apk 2>&1
$installOutput | Write-Host
if ($LASTEXITCODE -ne 0 -or -not ($installOutput | Select-String -SimpleMatch 'Success')) {
    throw 'APK installation failed; Home and the stock launcher were left unchanged'
}

$secureOutput = & $adb shell pm grant com.tvdroid17 android.permission.WRITE_SECURE_SETTINGS 2>&1
Assert-NoAdbError $secureOutput 'WRITE_SECURE_SETTINGS could not be granted; Home was left unchanged'
# Some permissions do not exist on every supported Android version (NEARBY_WIFI_DEVICES needs API 33+),
# and under ErrorActionPreference=Stop a missing permission would abort the whole install.
foreach ($permission in @('ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION', 'NEARBY_WIFI_DEVICES')) {
    try { & $adb shell pm grant com.tvdroid17 "android.permission.$permission" 2>$null } catch { }
}

# Rebind and verify SET/INPUT before changing Home. A reinstall tears the accessibility binding
# down, and re-putting the same list is a framework no-op: force a re-evaluation with an
# off/on toggle of accessibility_enabled (after force-stop), then verify the *system* binding
# through the ActivityManager. dumpsys accessibility still lists the service under "Enabled
# services" when it is stuck in "Binding services", so it cannot be used as the check.
$a11y = 0
for ($i = 0; $i -lt 5 -and $a11y -eq 0; $i++) {
    $service = 'com.tvdroid17/com.tvdroid17.SourceKeyService'
    $current = (& $adb shell settings get secure enabled_accessibility_services | Out-String).Trim()
    $services = @($current -split ':' | ForEach-Object { $_.Trim() } |
        Where-Object { $_ -and $_ -ne 'null' -and $_ -ne $service })
    $services += $service
    & $adb shell am force-stop com.tvdroid17
    & $adb shell settings put secure accessibility_enabled 0
    & $adb shell settings put secure enabled_accessibility_services ($services -join ':')
    & $adb shell settings put secure accessibility_enabled 1
    Start-Sleep -Seconds 2
    & $adb shell am start -n com.tvdroid17/.MainActivity | Out-Null
    Start-Sleep -Seconds 2
    $bound = (& $adb shell dumpsys activity services com.tvdroid17/.SourceKeyService | Out-String)
    if ($bound -match 'hasBound=true') { $a11y = 1 }
}
Write-Host "a11y-bound=$a11y"
if ($a11y -eq 0) { throw 'Accessibility binding failed; Home and the stock launcher were left unchanged' }

$homeOutput = & $adb shell cmd package set-home-activity --user 0 com.tvdroid17/.MainActivity 2>&1
Assert-NoAdbError $homeOutput 'Could not select tvDroid 17 as Home; the stock launcher was left unchanged'
if ($DisableStockLauncher) {
    $disableOutput = & $adb shell pm disable-user --user 0 $StockLauncher 2>&1
    Assert-NoAdbError $disableOutput 'tvDroid 17 is installed, but the stock launcher could not be disabled'
} else {
    Write-Host 'Stock launcher left enabled (use -DisableStockLauncher to disable it explicitly).'
}
# The TMDB read token is not compiled into the APK: it is copied onto the television, where the
# launcher reads it at startup. Keep it outside the project, in ~\.config\tvdroid17\tmdb-token.
# The legacy ~\.config\tvhome\tmdb-token is still read when the new one is absent.
$tokenFile = if ($env:TMDB_TOKEN_FILE) { $env:TMDB_TOKEN_FILE } else { Join-Path $HOME '.config\tvdroid17\tmdb-token' }
if (-not (Test-Path $tokenFile)) {
    $legacy = Join-Path $HOME '.config\tvhome\tmdb-token'
    if (Test-Path $legacy) { $tokenFile = $legacy }
}
$token = ''
if (Test-Path $tokenFile) { $token = (Get-Content $tokenFile -Raw).Trim() }
if (-not $token) { $token = $env:TMDB_READ_ACCESS_TOKEN }
if ($token) {
    $token | & $adb shell "run-as com.tvdroid17 sh -c 'cat > files/tmdb-token.txt'"
    if ($LASTEXITCODE -ne 0) { throw 'The launcher is installed, but the TMDB token could not be copied' }
    $size = & $adb shell "run-as com.tvdroid17 wc -c files/tmdb-token.txt 2>/dev/null"
    Write-Host "TMDB token copied to the TV ($size bytes)."
} else {
    Write-Host "No TMDB token in $tokenFile : trailers and French summaries will stay off."
}
# Start after the optional token copy so the first catalogue load can already use TMDB.
& $adb shell am start -n com.tvdroid17/.MainActivity
Write-Host 'Installed and selected com.tvdroid17 as the Home app.'
