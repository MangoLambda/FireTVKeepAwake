#!/usr/bin/env python3
"""One loopback ADB transport per restricted SSH session."""
import os
import select
import socket
import sys
import threading


def receive(client):
    try:
        while True:
            data = os.read(0, 65536)
            if not data:
                break
            client.sendall(data)
    except OSError:
        pass
    finally:
        client.shutdown(socket.SHUT_RDWR)


def serve():
    with socket.socket() as listener:
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        listener.bind(("127.0.0.1", 15555))
        listener.listen(1)
        os.write(1, b"R")
        # Drop the listener immediately if SSH closes before adb connects.
        if 0 in select.select([0, listener], [], [])[0]:
            return
        client, _ = listener.accept()
    with client:
        os.write(1, b"C")
        threading.Thread(target=receive, args=(client,), daemon=True).start()
        while True:
            data = client.recv(65536)
            if not data:
                break
            sys.stdout.buffer.write(data)
            sys.stdout.buffer.flush()


if __name__ == "__main__":
    try:
        serve()
    except (BrokenPipeError, ConnectionResetError):
        pass
