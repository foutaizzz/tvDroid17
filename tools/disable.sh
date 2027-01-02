#!/usr/bin/env bash
# Disable every package listed in a debloat file on the TV (one package per line, # comments allowed).
# Packages are disabled for user 0, never uninstalled. Undo with tools/restore.sh <same file>.
#
# Usage: TV_HOST=TV_IP tools/disable.sh debloat/xiaomi-mi-tv-4a/debloat.txt
set -euo pipefail
cd "$(dirname "$0")/.."
LIST="${1:?usage: disable.sh <debloat list>}"

# Validate every package token before sending anything to the TV: a malformed line
# (e.g. one containing ';' or '$(...)') must abort the script, not reach the device shell.
pkgs=()
while IFS= read -r raw || [ -n "$raw" ]; do
  line="${raw%%#*}"                               # strip comments
  line="$(printf '%s' "$line" | tr -d '\r')"      # tolerate CRLF files
  pkg="$(printf '%s' "$line" | awk '{print $1}')" # first token
  [ -z "$pkg" ] && continue
  if ! [[ "$pkg" =~ ^[A-Za-z0-9_.]+$ ]]; then
    printf 'disable.sh: invalid package name %q in %s\n' "$pkg" "$LIST" >&2
    exit 1
  fi
  pkgs+=("$pkg")
done < "$LIST"

. tools/pyenv.sh
export MSYS_NO_PATHCONV=1
{
  for pkg in ${pkgs[@]+"${pkgs[@]}"}; do
    printf 'pm disable-user --user 0 %s\n' "$pkg"
  done
  echo "pm list packages -d"
} | "$PY" -I tools/tv.py --batch
