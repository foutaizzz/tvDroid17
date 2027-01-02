#!/usr/bin/env bash
# Re-enable every package listed in a debloat file, restore the stock launcher as home and reset
# animation scales. Pass the same list you used with tools/disable.sh.
#
# Usage: TV_HOST=TV_IP tools/restore.sh debloat/xiaomi-mi-tv-4a/debloat.txt [stock.launcher.package]
set -euo pipefail
cd "$(dirname "$0")/.."
LIST="${1:?usage: restore.sh <debloat list> [stock launcher package]}"
STOCK="${2:-com.google.android.tvlauncher}"

# Validate the stock launcher package and every list token before anything reaches the device shell:
# a crafted value (e.g. containing ';' or '$(...)') must abort the script, not run on the TV.
if ! [[ "$STOCK" =~ ^[A-Za-z0-9_.]+$ ]]; then
  printf 'restore.sh: invalid stock launcher package %q\n' "$STOCK" >&2
  exit 1
fi
pkgs=()
while IFS= read -r raw || [ -n "$raw" ]; do
  line="${raw%%#*}"                               # strip comments
  line="$(printf '%s' "$line" | tr -d '\r')"      # tolerate CRLF files
  pkg="$(printf '%s' "$line" | awk '{print $1}')" # first token
  [ -z "$pkg" ] && continue
  if ! [[ "$pkg" =~ ^[A-Za-z0-9_.]+$ ]]; then
    printf 'restore.sh: invalid package name %q in %s\n' "$pkg" "$LIST" >&2
    exit 1
  fi
  pkgs+=("$pkg")
done < "$LIST"

. tools/pyenv.sh
export MSYS_NO_PATHCONV=1
{
  for pkg in ${pkgs[@]+"${pkgs[@]}"}; do
    printf 'pm enable %s\n' "$pkg"
  done
  echo "pm enable $STOCK"
  # resolve the stock HOME component on the TV (Android 9 needs pkg/activity, not just pkg)
  echo "cmd package set-home-activity --user 0 \$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME $STOCK | tail -n 1)"
  echo "settings put global window_animation_scale 1.0"
  echo "settings put global transition_animation_scale 1.0"
  echo "settings put global animator_duration_scale 1.0"
  echo "pm list packages -d"
} | "$PY" -I tools/tv.py --batch
