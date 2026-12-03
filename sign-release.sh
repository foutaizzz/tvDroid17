#!/usr/bin/env bash
# Build and sign a release locally. No keystore, password, APK upload or TV command is involved.
set -euo pipefail
cd "$(dirname "$0")"
if [ -z "${JAVA_HOME:-}" ]; then
  for candidate in ~/android-tools/jdk /usr/lib/jvm/* /opt/homebrew/opt/openjdk@17; do
    if [ -x "$candidate/bin/java" ]; then JAVA_HOME="$candidate"; break; fi
  done
fi
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"
export PATH="$JAVA_HOME/bin:$PATH"
if [ -z "${ANDROID_HOME:-}" ]; then
  for candidate in ~/android-tools/sdk ~/Android/Sdk ~/Library/Android/sdk; do
    if [ -d "$candidate/build-tools" ]; then ANDROID_HOME="$candidate"; break; fi
  done
fi
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
KEYSTORE="${TVDROID17_KEYSTORE:-$HOME/.config/tvdroid17/release.keystore}"
KEY_ALIAS="${TVDROID17_KEY_ALIAS:-tvdroid17}"
: "${TVDROID17_STOREPASS:?set TVDROID17_STOREPASS for this signing session}"
export TVDROID17_KEYPASS="${TVDROID17_KEYPASS:-$TVDROID17_STOREPASS}"
[ -f "$KEYSTORE" ] || { printf 'Keystore not found: %s\n' "$KEYSTORE" >&2; exit 1; }
APKSIGNER="${APKSIGNER:-}"
if [ -z "$APKSIGNER" ]; then
  for candidate in "$ANDROID_HOME"/build-tools/*/apksigner; do
    [ -x "$candidate" ] && APKSIGNER="$candidate"
  done
fi
[ -n "$APKSIGNER" ] && [ -x "$APKSIGNER" ] || { printf '%s\n' 'apksigner not found in the Android SDK' >&2; exit 1; }

./gradlew assembleRelease --console=plain
RELEASE_DIR=app/build/outputs/apk/release
UNSIGNED="$RELEASE_DIR/app-release-unsigned.apk"
VERSION="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1], encoding="utf-8"))["elements"][0]["versionName"])' "$RELEASE_DIR/output-metadata.json")"
OUTPUT="$RELEASE_DIR/tvDroid17-v$VERSION.apk"
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:TVDROID17_STOREPASS --key-pass env:TVDROID17_KEYPASS \
  --out "$OUTPUT" "$UNSIGNED"
"$APKSIGNER" verify --verbose "$OUTPUT"
printf 'Signed release: %s\n' "$OUTPUT"
