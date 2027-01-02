# Windows version of disable.sh: disable every package listed in a debloat file on the TV
# (one package per line, # comments allowed). Packages are disabled for user 0, never uninstalled.
# Undo with tools\restore.ps1 <same file>.
#
# Usage: tools\disable.ps1 -TvHost TV_IP debloat\xiaomi-mi-tv-4a\debloat.txt
param(
    [Parameter(Mandatory = $true, Position = 0)][string]$List,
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

# Validate every package token before sending anything to the TV: a malformed line
# (e.g. one containing ';' or '$(...)') must abort the script, not reach the device shell.
$pkgs = Get-Content $List | ForEach-Object { ($_ -replace '#.*$', '').Trim() } | Where-Object { $_ } |
    ForEach-Object { ($_ -split '\s+')[0] } # first token, like awk $1
$bad = $pkgs | Where-Object { $_ -notmatch '^[A-Za-z0-9_.]+$' }
if ($bad) { throw "Invalid package name(s) in $List : $($bad -join ', ')" }
$cmds = @($pkgs | ForEach-Object { "pm disable-user --user 0 $_" }) + 'pm list packages -d'
$cmds | & $py -I (Join-Path $repo 'tools\tv.py') --batch
