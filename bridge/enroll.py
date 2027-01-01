#!/usr/bin/env python3
"""Install a single restricted relay public key for the current SSH user."""
import base64
import os
from pathlib import Path
import subprocess
import sys

home = Path.home()
relay = home / ".local/bin/tdg-adb-listen"
if not relay.is_file() or not os.access(relay, os.X_OK):
    sys.exit("Install tdg-adb-listen first")
key = input("Bridge public key: ").strip().split()
if len(key) != 2 or key[0] != "ssh-rsa":
    sys.exit("Expected ssh-rsa and a public key")
base64.b64decode(key[1], validate=True)
subprocess.run(["ssh-keygen", "-lf", "-"], input=" ".join(key), text=True, check=True)
entry = f'restrict,command="{relay}" {" ".join(key)} tdg-adb-bridge'
path = home / ".ssh/authorized_keys"
with path.open("a+", encoding="utf-8") as keys:
    keys.seek(0)
    existing = keys.read()
    if key[1] in existing or " tdg-adb-bridge" in existing:
        sys.exit("Already enrolled. Remove the old bridge line before replacing it.")
    keys.write(("\n" if existing and not existing.endswith("\n") else "") + entry + "\n")
