[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [ValidateSet('build', 'start', 'stop', 'status')]
    [string]$Action = 'status',
    [string]$TvHost = $env:TV_HOST,
    [string]$Ndk = $env:ANDROID_NDK_HOME
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$Source = Join-Path $PSScriptRoot 'native-input-bridge.c'
$Binary = Join-Path $PSScriptRoot 'build/armeabi-v7a/tvdroid17-input-bridge'
$Adb = if ($env:ADB) { $env:ADB } else { 'adb' }
$DeviceBinary = '/data/local/tmp/tvdroid17-input-bridge'
$DeviceLog = '/data/local/tmp/tvdroid17-input-bridge.log'
$DevicePid = '/data/local/tmp/tvdroid17-input-bridge.pid'
$Deactivate = 'com.tvdroid17.action.DEACTIVATE_SHELL_KEYS'

function Invoke-Adb {
    param([string[]]$Arguments, [switch]$AllowFailure)
    $output = & $script:Adb -s $script:Serial @Arguments 2>&1
    $status = $LASTEXITCODE
    if (-not $AllowFailure -and $status -ne 0) {
        throw "Échec ADB ($status) : $($output | Out-String)"
    }
    return $output
}

function Find-Ndk {
    if ($script:Ndk) { return $script:Ndk }
    if ($env:ANDROID_NDK_ROOT) { return $env:ANDROID_NDK_ROOT }
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME }
        elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
        else { Join-Path $HOME 'Android/Sdk' }
    $ndkParent = Join-Path $sdk 'ndk'
    if (Test-Path $ndkParent) {
        $candidate = Get-ChildItem $ndkParent -Directory | Sort-Object Name -Descending | Select-Object -First 1
        if ($candidate) { return $candidate.FullName }
    }
    throw 'NDK introuvable : renseigne -Ndk ou ANDROID_NDK_HOME.'
}

function Build-Bridge {
    $ndkRoot = Find-Ndk
    $compilerBase = Join-Path $ndkRoot 'toolchains/llvm/prebuilt/windows-x86_64/bin/armv7a-linux-androideabi26-clang'
    $compiler = @('.exe', '.cmd') | ForEach-Object { "$compilerBase$_" } |
        Where-Object { Test-Path $_ } | Select-Object -First 1
    if (-not $compiler) { throw "Compilateur NDK introuvable : $compilerBase.exe" }
    New-Item -ItemType Directory -Force -Path (Split-Path $Binary) | Out-Null
    & $compiler -O2 -fPIE -pie -ffunction-sections -fdata-sections '-Wl,--gc-sections' `
        -Wall -Wextra -Werror -o $Binary $Source
    if ($LASTEXITCODE -ne 0) { throw 'La compilation du démon ADB a échoué.' }
    Write-Host "Démon compilé : $Binary"
}

function Connect-Device {
    if (-not $TvHost) { throw 'Renseigne -TvHost ou TV_HOST.' }
    $script:Serial = if ($TvHost.Contains(':')) { $TvHost } else { "$TvHost`:5555" }
    & $script:Adb connect $script:Serial 2>&1 | Out-Null
    Invoke-Adb -Arguments @('get-state') | Out-Null
}

function Read-BridgePid {
    $script:RemotePid = ((Invoke-Adb -Arguments @('shell', 'cat', $DevicePid) -AllowFailure) | Out-String).Trim()
}

function Test-BridgeRunning {
    if ([string]::IsNullOrWhiteSpace($script:RemotePid)) { return $false }
    $processes = (Invoke-Adb -Arguments @('shell', 'ps', '-A', '-o', 'PID,ARGS') -AllowFailure) | Out-String
    $pidPattern = "(?m)^\s*$([regex]::Escape($script:RemotePid))\s+.*tvdroid17-input-bridge"
    return ($processes -match $pidPattern -and $processes -notmatch 'grep tvdroid17-input-bridge')
}

function Stop-Bridge {
    Read-BridgePid
    if (Test-BridgeRunning) {
        Invoke-Adb -Arguments @('shell', 'kill', $script:RemotePid) -AllowFailure | Out-Null
        $attempt = 0
        while ((Test-BridgeRunning) -and $attempt -lt 5) {
            Start-Sleep -Seconds 1
            $attempt++
        }
        if (Test-BridgeRunning) {
            Invoke-Adb -Arguments @('shell', 'kill', '-KILL', $script:RemotePid) -AllowFailure | Out-Null
        }
    }
    Invoke-Adb -Arguments @('shell', 'am', 'broadcast', '-n', 'com.tvdroid17/.ShellKeyBridge', '-a', $Deactivate) -AllowFailure | Out-Null
    Invoke-Adb -Arguments @('shell', 'rm', '-f', $DevicePid) -AllowFailure | Out-Null
    Write-Host 'Mode ADB arrêté : télécommande physique libérée, service normal réactivé.'
}

function Start-Bridge {
    Read-BridgePid
    if (Test-BridgeRunning) {
        Write-Host 'Le mode ADB est déjà actif.'
        return
    }
    if (-not (Test-Path $Binary) -or (Get-Item $Source).LastWriteTimeUtc -gt (Get-Item $Binary).LastWriteTimeUtc) {
        Build-Bridge
    }
    Invoke-Adb -Arguments @('push', $Binary, $DeviceBinary) | Out-Null
    Invoke-Adb -Arguments @('shell', 'chmod', '755', $DeviceBinary) | Out-Null
    Invoke-Adb -Arguments @('shell', 'rm', '-f', $DeviceLog, $DevicePid) | Out-Null
    $launch = 'nohup /data/local/tmp/tvdroid17-input-bridge </dev/null >/data/local/tmp/tvdroid17-input-bridge.log 2>&1 & printf "%s\n" "$!" > /data/local/tmp/tvdroid17-input-bridge.pid'
    Invoke-Adb -Arguments @('shell', $launch) | Out-Null

    $ready = $false
    for ($attempt = 0; $attempt -lt 6; $attempt++) {
        Start-Sleep -Seconds 1
        $log = (Invoke-Adb -Arguments @('shell', 'cat', $DeviceLog) -AllowFailure) | Out-String
        if ($log.Contains('NATIVE_BRIDGE_READY')) { $ready = $true; break }
        Read-BridgePid
        if (-not (Test-BridgeRunning)) { break }
    }
    if (-not $ready) {
        Write-Host $log
        Stop-Bridge
        throw 'Échec du démarrage du démon ADB.'
    }
    $filter = $null
    for ($attempt = 0; $attempt -lt 6; $attempt++) {
        $filter = (Invoke-Adb -Arguments @('shell', 'dumpsys', 'input')) |
            Where-Object { $_.ToString().Contains('InputFilterEnabled:') } | Select-Object -First 1
        if ($filter -notmatch 'true') { break }
        Start-Sleep -Seconds 1
    }
    if ($filter -match 'true') {
        Stop-Bridge
        throw 'Le pont applicatif ne répond pas. Installe la version 1.8 contenant ShellKeyBridge.'
    }
    Write-Host 'Mode ADB actif : volume natif et SET/INPUT via la télécommande virtuelle.'
}

switch ($Action) {
    'build' { Build-Bridge }
    'start' { Connect-Device; Start-Bridge }
    'stop' { Connect-Device; Stop-Bridge }
    'status' {
        Connect-Device
        Read-BridgePid
        if (Test-BridgeRunning) { Write-Host "Mode ADB actif (PID $script:RemotePid)." }
        else { Write-Host 'Mode ADB inactif.' }
        Invoke-Adb -Arguments @('shell', 'dumpsys', 'input') |
            Where-Object { $_.ToString().Contains('InputFilterEnabled:') } | Select-Object -First 1
    }
}
