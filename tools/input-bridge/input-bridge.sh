#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOURCE="$SCRIPT_DIR/native-input-bridge.c"
BINARY="$SCRIPT_DIR/build/armeabi-v7a/tvdroid17-input-bridge"
ADB="${ADB:-adb}"
ACTION="${1:-status}"
DEVICE_BINARY=/data/local/tmp/tvdroid17-input-bridge
DEVICE_LOG=/data/local/tmp/tvdroid17-input-bridge.log
DEVICE_PID=/data/local/tmp/tvdroid17-input-bridge.pid
DEACTIVATE=com.tvdroid17.action.DEACTIVATE_SHELL_KEYS

find_ndk() {
    if [ -n "${ANDROID_NDK_HOME:-}" ]; then
        printf '%s\n' "$ANDROID_NDK_HOME"
        return
    fi
    if [ -n "${ANDROID_NDK_ROOT:-}" ]; then
        printf '%s\n' "$ANDROID_NDK_ROOT"
        return
    fi
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
    local candidate
    for candidate in "$sdk"/ndk/*; do
        [ -d "$candidate" ] && printf '%s\n' "$candidate"
    done
}

build_bridge() {
    local ndk host_tag compiler
    local last=""
    while IFS= read -r line; do last="$line"; done < <(find_ndk | sort)
    ndk="$last"
    [ -n "$ndk" ] || { printf '%s\n' 'NDK introuvable : définis ANDROID_NDK_HOME.' >&2; return 1; }
    case "$(uname -s)" in
        Linux) host_tag=linux-x86_64 ;;
        Darwin) host_tag=darwin-x86_64 ;;
        *) printf 'Hôte non pris en charge : %s\n' "$(uname -s)" >&2; return 1 ;;
    esac
    compiler="$ndk/toolchains/llvm/prebuilt/$host_tag/bin/armv7a-linux-androideabi26-clang"
    [ -x "$compiler" ] || { printf 'Compilateur NDK introuvable : %s\n' "$compiler" >&2; return 1; }
    mkdir -p "$(dirname "$BINARY")"
    "$compiler" -O2 -fPIE -pie -ffunction-sections -fdata-sections -Wl,--gc-sections \
        -Wall -Wextra -Werror -o "$BINARY" "$SOURCE"
    printf 'Démon compilé : %s\n' "$BINARY"
}

connect_device() {
    : "${TV_HOST:?TV_HOST=ADRESSE_IP_DE_LA_TV $0 start|stop|status}"
    SERIAL="$TV_HOST"
    case "$SERIAL" in *:*) ;; *) SERIAL="$SERIAL:5555" ;; esac
    "$ADB" connect "$SERIAL" >/dev/null 2>&1 || true
    "$ADB" -s "$SERIAL" get-state >/dev/null
}

read_pid() {
    REMOTE_PID="$("$ADB" -s "$SERIAL" shell cat "$DEVICE_PID" 2>/dev/null | tr -d '\r' || true)"
}

bridge_running() {
    [ -n "${REMOTE_PID:-}" ] || return 1
    local args
    args="$("$ADB" -s "$SERIAL" shell ps -A -o PID,ARGS 2>/dev/null | tr -d '\r' \
        | grep -E "^[[:space:]]*$REMOTE_PID[[:space:]]" || true)"
    [[ "$args" == *tvdroid17-input-bridge* && "$args" != *grep* ]]
}

stop_bridge() {
    read_pid
    if bridge_running; then
        "$ADB" -s "$SERIAL" shell kill "$REMOTE_PID" >/dev/null 2>&1 || true
        local attempt=0
        while bridge_running && [ "$attempt" -lt 5 ]; do
            sleep 1
            attempt=$((attempt + 1))
        done
        if bridge_running; then
            "$ADB" -s "$SERIAL" shell kill -KILL "$REMOTE_PID" >/dev/null 2>&1 || true
        fi
    fi
    "$ADB" -s "$SERIAL" shell am broadcast -n com.tvdroid17/.ShellKeyBridge \
        -a "$DEACTIVATE" >/dev/null 2>&1 || true
    "$ADB" -s "$SERIAL" shell rm -f "$DEVICE_PID" >/dev/null 2>&1 || true
    printf '%s\n' 'Mode ADB arrêté : télécommande physique libérée, service normal réactivé.'
}

start_bridge() {
    read_pid
    if bridge_running; then
        printf '%s\n' 'Le mode ADB est déjà actif.'
        return
    fi
    if [ ! -f "$BINARY" ] || [ "$SOURCE" -nt "$BINARY" ]; then build_bridge; fi
    "$ADB" -s "$SERIAL" push "$BINARY" "$DEVICE_BINARY" >/dev/null
    "$ADB" -s "$SERIAL" shell chmod 755 "$DEVICE_BINARY"
    "$ADB" -s "$SERIAL" shell rm -f "$DEVICE_LOG" "$DEVICE_PID"
    "$ADB" -s "$SERIAL" shell 'nohup /data/local/tmp/tvdroid17-input-bridge </dev/null >/data/local/tmp/tvdroid17-input-bridge.log 2>&1 & printf "%s\n" "$!" > /data/local/tmp/tvdroid17-input-bridge.pid'

    local attempt=0 ready=0
    while [ "$attempt" -lt 6 ]; do
        sleep 1
        if "$ADB" -s "$SERIAL" shell cat "$DEVICE_LOG" 2>/dev/null | grep -q NATIVE_BRIDGE_READY; then
            ready=1
            break
        fi
        read_pid
        if ! bridge_running; then break; fi
        attempt=$((attempt + 1))
    done
    if [ "$ready" -ne 1 ]; then
        "$ADB" -s "$SERIAL" shell cat "$DEVICE_LOG" 2>/dev/null || true
        stop_bridge >/dev/null
        printf '%s\n' 'Échec du démarrage du démon ADB.' >&2
        return 1
    fi
    local filter=""
    attempt=0
    while [ "$attempt" -lt 6 ]; do
        filter="$("$ADB" -s "$SERIAL" shell dumpsys input | tr -d '\r' | grep -m 1 InputFilterEnabled: || true)"
        [[ "$filter" != *true* ]] && break
        sleep 1
        attempt=$((attempt + 1))
    done
    if [[ "$filter" == *true* ]]; then
        stop_bridge >/dev/null
        printf '%s\n' 'Le démon tourne, mais le pont applicatif ne répond pas. Installe la version 1.8 contenant ShellKeyBridge.' >&2
        return 1
    fi
    printf '%s\n' 'Mode ADB actif : volume natif et SET/INPUT via la télécommande virtuelle.'
}

case "$ACTION" in
    build) build_bridge ;;
    start) connect_device; start_bridge ;;
    stop) connect_device; stop_bridge ;;
    status)
        connect_device
        read_pid
        if bridge_running; then printf 'Mode ADB actif (PID %s).\n' "$REMOTE_PID"; else printf '%s\n' 'Mode ADB inactif.'; fi
        "$ADB" -s "$SERIAL" shell dumpsys input | tr -d '\r' | grep -m 1 InputFilterEnabled: || true
        ;;
    *) printf 'Usage: %s build|start|stop|status\n' "$0" >&2; exit 2 ;;
esac
