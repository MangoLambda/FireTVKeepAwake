"""Exercise the restricted listener on a machine with loopback port 15555 free."""
from pathlib import Path
import os
import socket
import subprocess
import unittest

listener = Path(__file__).resolve().parents[1] / "bridge/listen.py"


class BridgeTest(unittest.TestCase):
    def start(self):
        process = subprocess.Popen([listener], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.addCleanup(process.stdout.close)
        self.addCleanup(process.stdin.close)
        self.addCleanup(process.wait, 5)
        self.addCleanup(process.kill)
        self.assertEqual(process.stdout.read(1), b"R")
        return process

    def test_cancel_pending(self):
        process = self.start()
        process.stdin.close()
        self.assertEqual(process.wait(5), 0)

    def test_binary_and_disconnect(self):
        process = self.start()
        with socket.create_connection(("127.0.0.1", 15555), timeout=5) as client:
            self.assertEqual(process.stdout.read(1), b"C")
            for size in [1, 24, 4096, 65536]:
                packet = os.urandom(size)
                client.sendall(packet)
                self.assertEqual(process.stdout.read(size), packet)
                process.stdin.write(packet)
                process.stdin.flush()
                self.assertEqual(self.receive(client, size), packet)
            process.stdin.close()
            self.assertEqual(client.recv(1), b"")
        self.assertEqual(process.wait(5), 0)

    def receive(self, client, size):
        data = bytearray()
        while len(data) < size:
            chunk = client.recv(size - len(data))
            self.assertTrue(chunk)
            data.extend(chunk)
        return data


if __name__ == "__main__":
    unittest.main()
