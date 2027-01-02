# Windows version of restore.sh: re-enable every package listed in a debloat file, restore the
# stock launcher as home and reset animation scales. Pass the same list you used with disable.ps1.
#
# Usage: tools\restore.ps1 -TvHost TV_IP debloat\xiaomi-mi-tv-4a\debloat.txt [-Stock stock.launcher.package]
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$List,
    [string]$Stock = 'com.google.android.tvlauncher',
    [string]$TvHost = $env:TV_HOST
)
$ErrorActionPreference = 'Stop'
# Pipe plain UTF-8 to native commands; the default here prepends a BOM that corrupts the first command.
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
$repo = Split-Path -Parent $PSScriptRoot
$List = (Resolve-Path $List).Path
$py = if ($env:TV_PYTHON) { $env:TV_PYTHON } else { 'python' }
# The workspace venv is preferred: the scripts run Python with -I (isolated mode), which hides
# the per-user directory where "pip install --user" puts the ADB modules.
$venvPy = Join-Path $repo 'tools\venv\Scripts\python.exe'
if (-not $env:TV_PYTHON -and (Test-Path $venvPy)) { $py = $venvPy }
if (-not (Get-Command $py -ErrorAction SilentlyContinue)) {
    throw 'python not found; create the venv: python -m venv tools\venv ; tools\venv\Scripts\pip.exe install -r tools\requirements.txt'
}
& $py -I -c "import adb_shell" 2>$null
if ($LASTEXITCODE -ne 0) {
    throw "the ADB modules are missing for '$py'. Run: tools\venv\Scripts\pip.exe install -r tools\requirements.txt"
}
if (-not $TvHost) { throw 'pass -TvHost <tv ip> or set $env:TV_HOST' }
$env:TV_HOST = $TvHost

if (-not ($Stock -match '^[A-Za-z0-9_.]+$')) { throw "Invalid stock launcher package: $Stock" }
# Validate every package token before sending anything to the TV: a malformed line
# (e.g. one containing ';' or '$(...)') must abort the script, not reach the device shell.
$pkgs = Get-Content $List | ForEach-Object { ($_ -replace '#.*$', '').Trim() } | Where-Object { $_ } |
    ForEach-Object { ($_ -split '\s+')[0] } # first token, like awk $1
$bad = $pkgs | Where-Object { $_ -notmatch '^[A-Za-z0-9_.]+$' }
if ($bad) { throw "Invalid package name(s) in $List : $($bad -join ', ')" }
$cmds = @($pkgs | ForEach-Object { "pm enable $_" }) + @(
    "pm enable $Stock",
    # Android 9 needs pkg/activity, not just pkg: resolve the stock HOME component on the TV
    # (same command as restore.sh; the $(...) is evaluated by the device shell).
    "cmd package set-home-activity --user 0 `$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $Stock | tail -n 1)",
    'settings put global window_animation_scale 1.0',
    'settings put global transition_animation_scale 1.0',
    'settings put global animator_duration_scale 1.0',
    'pm list packages -d'
)
$cmds | & $py -I (Join-Path $repo 'tools\tv.py') --batch
