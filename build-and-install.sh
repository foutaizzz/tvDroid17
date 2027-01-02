#!/usr/bin/env bash
# Build the launcher APK and install it on the TV as the default home screen.
set -euo pipefail
cd "$(dirname "$0")"
: "${TV_HOST:?set TV_HOST to the TV IP address, e.g. TV_HOST=TV_IP $0}"
STOCK_LAUNCHER="${STOCK_LAUNCHER:-com.google.android.tvlauncher}"
DISABLE_STOCK_LAUNCHER="${DISABLE_STOCK_LAUNCHER:-0}"
# Find a JDK and an Android SDK without Android Studio (Linux first, then macOS/Windows).
if [ -z "${JAVA_HOME:-}" ]; then
  for candidate in ~/android-tools/jdk /usr/lib/jvm/* /opt/homebrew/opt/openjdk@17; do
    if [ -x "$candidate/bin/java" ]; then JAVA_HOME="$candidate"; break; fi
  done
fi
: "${JAVA_HOME:?no JDK found; set JAVA_HOME}"
export PATH="$JAVA_HOME/bin:$PATH"
if [ -z "${ANDROID_HOME:-}" ] && [ -z "${ANDROID_SDK_ROOT:-}" ]; then
  for candidate in ~/android-tools/sdk ~/Android/Sdk ~/Library/Android/sdk; do
    if [ -d "$candidate/platforms" ]; then ANDROID_HOME="$candidate"; break; fi
  done
fi
: "${ANDROID_HOME:?no Android SDK found; set ANDROID_HOME}"
export ANDROID_HOME ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
# local.properties points at this machine's SDK, so always rewrite it: a copy carried over from
# another machine (e.g. a Windows path) would point nowhere and break the build. A Java
# properties file treats ':' and '\' specially, so escape both (lint checks this too).
esdk="$(printf '%s' "$ANDROID_HOME" | sed -e 's/\\/\\\\/g' -e 's/:/\\:/g')"
printf 'sdk.dir=%s\n' "$esdk" > local.properties
./gradlew assembleDebug -q --console=plain
# Picks a Python that can import the ADB modules (workspace venv first) and explains how to
# install them if none can.
. tools/pyenv.sh
export MSYS_NO_PATHCONV=1
APK=app/build/outputs/apk/debug/app-debug.apk
"$PY" -I tools/b64push.py "$APK" /data/local/tmp/tvdroid17.apk

tv() { "$PY" -I tools/tv.py "$@"; }
has_command_error() {
  printf '%s' "$1" | grep -qiE 'exception|error|failure|permission denied|not a changeable|not found'
}

# No Home or package state is changed until the APK installation is confirmed.
install_status=0
install_output="$(tv "pm install -r /data/local/tmp/tvdroid17.apk" 2>&1)" || install_status=$?
printf '%s\n' "$install_output"
tv "rm -f /data/local/tmp/tvdroid17.apk" >/dev/null 2>&1 || true
if [ "$install_status" -ne 0 ] || ! printf '%s' "$install_output" | grep -qi 'Success'; then
  printf '%s\n' "APK installation failed; Home and the stock launcher were left unchanged." >&2
  exit 1
fi

secure_output="$(tv "pm grant com.tvdroid17 android.permission.WRITE_SECURE_SETTINGS" 2>&1)"
printf '%s\n' "$secure_output"
if has_command_error "$secure_output"; then
  printf '%s\n' "WRITE_SECURE_SETTINGS could not be granted; installation stopped before Home selection." >&2
  exit 1
fi
# Some permissions do not exist on every supported Android version.
tv "pm grant com.tvdroid17 android.permission.ACCESS_FINE_LOCATION 2>/dev/null; pm grant com.tvdroid17 android.permission.ACCESS_COARSE_LOCATION 2>/dev/null; pm grant com.tvdroid17 android.permission.NEARBY_WIFI_DEVICES 2>/dev/null" >/dev/null

# A reinstall tears the accessibility binding down and re-putting the same list is a framework no-op:
# force a re-evaluation with an off/on toggle of accessibility_enabled (after force-stop), then verify
# the *system* binding through the ActivityManager. dumpsys accessibility still lists the service under
# "Enabled services" when it is stuck in "Binding services", so it cannot be used as the check.
A11Y_BIND_COMMAND='settings put secure accessibility_enabled 0; current=$(settings get secure enabled_accessibility_services); [ "$current" = "null" ] && current=; case ":$current:" in *":com.tvdroid17/com.tvdroid17.SourceKeyService:"*) ;; *) current="${current:+$current:}com.tvdroid17/com.tvdroid17.SourceKeyService";; esac; settings put secure enabled_accessibility_services "$current"; settings put secure accessibility_enabled 1'
a11y_output="$(tv "c=0; for i in 1 2 3 4 5; do am force-stop com.tvdroid17; $A11Y_BIND_COMMAND; sleep 2; am start -n com.tvdroid17/.MainActivity >/dev/null; sleep 2; c=\$(dumpsys activity services com.tvdroid17/.SourceKeyService | grep -c hasBound=true); [ \$c -gt 0 ] && break; sleep 2; done; echo a11y-bound=\$c")"
printf '%s\n' "$a11y_output"
if ! printf '%s' "$a11y_output" | grep -qE 'a11y-bound=[1-9][0-9]*'; then
  printf '%s\n' "Accessibility binding failed; Home and the stock launcher were left unchanged." >&2
  exit 1
fi

home_output="$(tv "cmd package set-home-activity --user 0 com.tvdroid17/.MainActivity" 2>&1)"
printf '%s\n' "$home_output"
if has_command_error "$home_output"; then
  printf '%s\n' "Could not select tvDroid 17 as Home; the stock launcher was left unchanged." >&2
  exit 1
fi

if [ "$DISABLE_STOCK_LAUNCHER" = "1" ]; then
  disable_output="$(tv "pm disable-user --user 0 $STOCK_LAUNCHER" 2>&1)"
  printf '%s\n' "$disable_output"
  if has_command_error "$disable_output"; then
    printf '%s\n' "tvDroid 17 is installed, but the stock launcher could not be disabled." >&2
    exit 1
  fi
else
  printf '%s\n' "Stock launcher left enabled (set DISABLE_STOCK_LAUNCHER=1 to disable it explicitly)."
fi
# The TMDB read token is not compiled into the APK: it is copied onto the television, where the
# launcher reads it at startup. Keep it outside the project, in ~/.config/tvdroid17/tmdb-token.
# The legacy ~/.config/tvhome/tmdb-token is still read when the new one is absent.
TOKEN_FILE="${TMDB_TOKEN_FILE:-$HOME/.config/tvdroid17/tmdb-token}"
[ -f "$TOKEN_FILE" ] || [ ! -f "$HOME/.config/tvhome/tmdb-token" ] || TOKEN_FILE="$HOME/.config/tvhome/tmdb-token"
TOKEN=""
if [ -f "$TOKEN_FILE" ]; then
  TOKEN="$(tr -d '\r\n' < "$TOKEN_FILE")"
fi
if [ -z "$TOKEN" ]; then
  TOKEN="${TMDB_READ_ACCESS_TOKEN:-}"
fi
if [ -z "$TOKEN" ]; then
  printf '%s\n' "No TMDB token found at $TOKEN_FILE: trailers and French summaries will stay off."
  printf '%s\n' "Put the token in that file (one line, no quotes) to enable them."
else
  # Copy the token without putting it on a shell command line: push a 600-permission temp file
  # (kept next to the token itself, never inside the repository), then cp it into the app's
  # private storage with run-as. The remote command line only carries paths.
  mkdir -p "$HOME/.config/tvdroid17"
  TOKEN_TMP="$(mktemp "$HOME/.config/tvdroid17/.tmdb-token.XXXXXX")"
  trap 'rm -f "$TOKEN_TMP"' EXIT
  printf '%s' "$TOKEN" > "$TOKEN_TMP"
  # MSYS_NO_PATHCONV is set: hand the local path to the Python interpreter in native form.
  TOKEN_TMP_PY="$(cygpath -w "$TOKEN_TMP" 2>/dev/null || printf '%s' "$TOKEN_TMP")"
  if ! "$PY" -I tools/tv.py --push "$TOKEN_TMP_PY" /data/local/tmp/tvdroid17-tmdb-token.txt; then
    printf '%s\n' "The launcher is installed, but the TMDB token could not be pushed." >&2
    exit 1
  fi
  if ! cp_output="$(tv "run-as com.tvdroid17 cp /data/local/tmp/tvdroid17-tmdb-token.txt files/tmdb-token.txt && rm -f /data/local/tmp/tvdroid17-tmdb-token.txt && run-as com.tvdroid17 wc -c files/tmdb-token.txt" 2>&1)"; then
    tv "rm -f /data/local/tmp/tvdroid17-tmdb-token.txt" >/dev/null 2>&1 || true
    printf '%s\n' "The launcher is installed, but the TMDB token could not be copied." >&2
    exit 1
  fi
  printf '%s\n' "$cp_output"
  rm -f "$TOKEN_TMP"
  trap - EXIT
fi
# Start after the optional token copy so the first catalogue load can already use TMDB.
tv "am start -n com.tvdroid17/.MainActivity" >/dev/null
printf '%s\n' "Installed. Press Home on the remote to see it."
