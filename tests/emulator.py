"""Smoke test on a fresh English or French Android emulator with the APK already installed.
Run python3 tests/emulator.py emulator-5554. This fixture listens only on host loopback.
"""
import hashlib
import base64
import re
import socketserver
import struct
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

from cryptography.hazmat.primitives.asymmetric import rsa, padding
from cryptography.hazmat.primitives import hashes

original = {"system screen_off_timeout": "30000", "secure screensaver_enabled": "1"}
values = original.copy()
identity = None
events = []


def respond(command):
    meta = {
        "settings get secure android_id": "abcdef1234567890",
        "settings get global device_name": "Test television",
        "getprop ro.serialno": "fixture",
        "getprop ro.product.model": "Simulated TV",
        "getprop ro.product.manufacturer": "Test",
        "getprop ro.build.version.release": "11",
        "getprop ro.build.display.id": "DEMO",
        "pm list packages com.amazon": (
            "package:com.amazon.fixture\n" * 274 + "package:com.amazon.cloud9"
        ),
    }
    if command in meta:
        return meta[command]
    if command.startswith("settings get "):
        return values.get(command[13:], "null")
    if command.startswith("settings put "):
        key, value = command[13:].rsplit(" ", 1)
        values[key] = value
        print("put", key, value, flush=True)
    if command.startswith("settings delete "):
        del values[command[16:]]
        return "Deleted 1 rows"
    return ""


class Fixture(socketserver.StreamRequestHandler):
    def receive(self, expected):
        kind, a, b, length, checksum, inv = struct.unpack("<4s5I", self.rfile.read(24))
        assert kind == expected and length <= 4096
        body = self.rfile.read(length)
        assert sum(body) == checksum
        return a, body

    def send(self, kind, a, b, body=b""):
        inv = 0xffffffff ^ int.from_bytes(kind, "little")
        self.wfile.write(struct.pack("<4s5I", kind, a, b, len(body), sum(body), inv) + body)

    def handle(self):
        global identity
        self.receive(b"CNXN")
        challenge = b"emulator fixture"
        token = hashlib.sha1(challenge).digest()
        self.send(b"AUTH", 1, 0, token)
        kind, signature = self.receive(b"AUTH")
        assert kind == 2
        if identity is None:
            self.send(b"AUTH", 1, 0, token)
            kind, blob = self.receive(b"AUTH")
            assert kind == 3
            public = base64.b64decode(blob.split()[0])
            n = int.from_bytes(public[8:264], "little")
            identity = rsa.RSAPublicNumbers(65537, n).public_key()
        identity.verify(signature, challenge, padding.PKCS1v15(), hashes.SHA1())
        events.append("verified")
        self.send(b"CNXN", 0x01000000, 4096, b"device::\0")
        while self.rfile.peek(1):
            stream, data = self.receive(b"OPEN")
            self.send(b"OKAY", 9, stream)
            reply = respond(data[6:-1].decode())
            body = (reply + "\r\n").encode()
            chunks = range(0, len(body), 4096)
            for offset in chunks:
                self.send(b"WRTE", 9, stream, body[offset:offset + 4096])
                self.receive(b"OKAY")
            self.send(b"CLSE", 9, stream)
            self.receive(b"CLSE")
            # Reproduce the Fire TV trace, including two closes after the package list.
            for _ in chunks:
                self.send(b"CLSE", 9, stream)


def shell(*args):
    return subprocess.check_output(["adb", "-s", sys.argv[1], "shell", *map(str, args)], timeout=60).decode()


def translations(locale):
    return {e.get("name"): e.text for e in ET.parse("app/src/main/res/values"+locale+"/strings.xml").getroot()}


fr = translations("-fr-rCA")
labels = {text: fr[key] for key, text in translations("").items()}


def view(label, click=True, scroll=False):
    for _ in range(9):
        time.sleep(1)
        xml = shell("uiautomator dump /sdcard/awake.xml >/dev/null && cat /sdcard/awake.xml")
        if not xml.startswith("<?xml"):
            continue
        nodes = list(ET.fromstring(xml).iter("node"))
        for node in nodes:
            if node.get("text") in (label, labels.get(label, label)) or label == node.get("class"):
                x, y, r, b = map(int, re.findall(r"\d+", node.get("bounds")))
                if click:
                    shell("input", "tap", (x+r)//2, (y+b)//2)
                print("OK", label, flush=True)
                return
        if scroll:
            w, h = map(int, re.findall(r"\d+", nodes[0].get("bounds"))[-2:])
            shell("input", "swipe", w//2, int(h*.78), w//2, int(h*.28), 400)
    raise AssertionError(label + " missing: " + xml[:300])


def launch():
    shell("am start -W -n ca.awake.firetv/ca.awake.MainActivity")


if __name__ == "__main__":
    assert re.fullmatch("emulator-[0-9]+", sys.argv[1])
    with socketserver.ThreadingTCPServer(("127.0.0.1", 5555), Fixture) as server:
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        launch()
        view("Enter IP address manually")
        view("android.widget.EditText", scroll=True)
        shell("input text 10.0.2.2")
        if "mInputShown=true" in shell("dumpsys input_method"):
            shell("input keyevent BACK")
        view("Connect", scroll=True)
        view("Keep TV Awake")
        view("Review changes", click=False)
        assert values == original
        view("Continue")
        view("Timeouts configured", click=False)
        assert values["secure sleep_timeout"] == "0"
        assert values["secure screensaver_enabled"] == "0"
        assert values["system screen_off_timeout"] == "2147460000"
        shell("am force-stop ca.awake.firetv")
        launch()
        view("Test television")
        view("Restore original settings", scroll=True)
        view("Continue")
        view("Original settings verified.", click=False)
        assert values == original and len(events) == 2
        print("PASS: signed authentication, apply, cold reconnect and restore")
