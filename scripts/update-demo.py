"""Simulate the three GitHub release endpoints over adb reverse for updateDemo."""
import argparse
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import shutil
import socket
from threading import Thread

PORT = 18765
ORIGIN = f"http://127.0.0.1:{PORT}/releases"
NAME = "KartingSPb-arm64-v8a.apk"
PATH = f"/releases/download/v0.1.2/{NAME}"
APK = Path(__file__).resolve().parents[1] / ".tools/update-demo/0.1.2.apk"


class IPv6Server(ThreadingHTTPServer):
    address_family = socket.AF_INET6


class Handler(BaseHTTPRequestHandler):
    def do_HEAD(self):
        if self.path == "/releases/latest":
            self.send_response(302)
            self.send_header("Location", f"{ORIGIN}/tag/v0.1.2")
            self.end_headers()
        elif self.path == PATH:
            self.headers_for_apk()
        else:
            self.send_error(404)

    def headers_for_apk(self):
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.android.package-archive")
        self.send_header("Content-Length", str(APK.stat().st_size))
        self.end_headers()

    def do_GET(self):
        if self.path == PATH + ".sha256":
            self.send_response(200)
            self.send_header("Content-Length", str(len(self.server.checksum)))
            self.end_headers()
            self.wfile.write(self.server.checksum)
        elif self.path == PATH:
            self.headers_for_apk()
            with APK.open("rb") as source:
                if self.server.corrupt:
                    self.wfile.write(bytes([source.read(1)[0] ^ 1]))
                shutil.copyfileobj(source, self.wfile)
        else:
            self.send_error(404)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corrupt", action="store_true", help="Flip the first byte during download.")
    args = parser.parse_args()
    digest = hashlib.sha256()
    with APK.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    # adb on macOS may connect to ::1 even when the device uses 127.0.0.1.
    with ThreadingHTTPServer(("127.0.0.1", PORT), Handler) as ipv4, IPv6Server(("::1", PORT), Handler) as ipv6:
        for server in (ipv4, ipv6):
            server.checksum = f"{digest.hexdigest()}  {NAME}\n".encode()
            server.corrupt = args.corrupt
        Thread(target=ipv6.serve_forever, daemon=True).start()
        print(f"Serving {APK.name} at {ORIGIN} (corrupt={args.corrupt})", flush=True)
        try:
            ipv4.serve_forever()
        except KeyboardInterrupt:
            ipv6.shutdown()
