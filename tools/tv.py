#!/usr/bin/env python3
"""Minimal ADB-over-TCP client for an Android TV using adb_shell (no adb binary needed).

Set TV_HOST to the TV's IP. Usage:
    tv.py --probe                      connect and print model / Android version
    tv.py <shell command...>           run one shell command
    tv.py --batch < commands.txt       one command per line, same connection
    tv.py --quiet-batch < commands.txt same without echoing the commands (for secrets)
    tv.py --push <local> <remote>      small files only (see b64push.py for larger ones)
    tv.py --pull <remote> <local>
"""
import os
import sys

from adb_shell.adb_device import AdbDeviceTcp
from adb_shell.auth.keygen import keygen
from adb_shell.auth.sign_pythonrsa import PythonRSASigner

HOST = os.environ.get("TV_HOST")
PORT = int(os.environ.get("TV_PORT", "5555"))
# Per-command read timeout in seconds; instrumentation runs can take minutes, so the test
# script raises this. Defaults to 120 s for ordinary shell commands.
SHELL_TIMEOUT = float(os.environ.get("TV_SHELL_TIMEOUT", "120"))
# The TV address is checked in connect(), not at import time: this module is imported by
# b64push.py, and exiting here would kill the caller instead of reporting a usable error.
KEYDIR = os.path.expanduser(os.environ.get("TV_ADB_KEY_DIR", "~/.config/tvdroid17/adbkey"))
KEY = os.path.join(KEYDIR, "adbkey")


def get_signer():
    os.makedirs(KEYDIR, exist_ok=True)
    if not os.path.exists(KEY):
        keygen(KEY)
        try:
            os.chmod(KEY, 0o600)  # the ADB private key must not be world-readable
        except OSError:
            pass  # best effort on filesystems without POSIX permissions
    with open(KEY) as f:
        priv = f.read()
    with open(KEY + ".pub") as f:
        pub = f.read()
    return PythonRSASigner(pub, priv)


def connect(timeout=120):
    if not HOST:
        sys.exit("Set TV_HOST to your TV's IP address, e.g.  TV_HOST=TV_IP tools/tv.py --probe\n"
                 "(find it under Settings → Network, or look for the TV in `arp -a`)")
    dev = AdbDeviceTcp(HOST, PORT, default_transport_timeout_s=float(timeout))
    dev.connect(rsa_keys=[get_signer()], transport_timeout_s=float(timeout), auth_timeout_s=timeout)
    return dev


def main():
    args = sys.argv[1:]
    dev = connect(timeout=SHELL_TIMEOUT)
    if not args or args == ["--probe"]:
        for p in ("ro.product.model", "ro.product.device", "ro.build.version.release",
                  "ro.build.version.sdk", "ro.build.display.id", "ro.product.manufacturer"):
            print(f"{p} = {dev.shell(f'getprop {p}').strip()}")
    elif args[0] == "--push" and len(args) == 3:
        dev.push(args[1], args[2], transport_timeout_s=300.0, read_timeout_s=300.0)
        print(f"pushed {args[1]} -> {args[2]}")
    elif args[0] == "--pull" and len(args) == 3:
        dev.pull(args[1], args[2], transport_timeout_s=300.0, read_timeout_s=300.0)
        print(f"pulled {args[1]} -> {args[2]}")
    elif args[0] in ("--batch", "--quiet-batch"):
        # one shell command per stdin line, each run separately on the same connection.
        # utf-8-sig drops the BOM Windows PowerShell may prepend to piped stdin.
        quiet = args[0] == "--quiet-batch"
        sys.stdin.reconfigure(encoding="utf-8-sig")
        for line in sys.stdin:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            out = dev.shell(line, read_timeout_s=SHELL_TIMEOUT)
            if not quiet:
                sys.stdout.write(f"$ {line}\n")
            sys.stdout.write(out)
            if out and not out.endswith("\n"):
                sys.stdout.write("\n")
            sys.stdout.flush()
    else:
        out = dev.shell(" ".join(args), read_timeout_s=SHELL_TIMEOUT)
        sys.stdout.write(out)
    dev.close()


if __name__ == "__main__":
    main()
