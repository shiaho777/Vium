import argparse
import gzip
import hashlib
import re
import threading
import time
import uuid
from http.server import ThreadingHTTPServer
from pathlib import Path

from reference_smoke import AndroidBrowser, FixtureHandler


def run(browser, mode):
    if not browser.serial.startswith("emulator-"):
        raise ValueError("Use an Android emulator with the host loopback alias")
    token = uuid.uuid4().hex[:10]
    name = f"vium-{mode}-{token}.txt"
    body = (f"Vium {token} verified attachment.\n".encode() * 320000)
    encoded = gzip.compress(body) if mode == "gzip" else body
    label = f"Download {token}"
    requests = []
    validator = "Sun, 06 Nov 1994 08:49:37 GMT" if mode == "date" else f'"{token}"'
    header = "Last-Modified" if mode == "date" else "ETag"

    class Attachment(FixtureHandler):
        def do_GET(self):
            if self.path != "/file":
                self.send_page(b'<meta name="viewport" content="width=device-width">'
                               b'<h1>Vium download</h1><a style="display:block;padding:40px 4px;margin-top:100px" href="/file">'
                               + label.encode() + b"</a>")
                return
            requested = self.headers.get("Range")
            start = int(re.fullmatch(r"bytes=(\d+)-", requested)[1]) if requested else 0
            requests.append((start, self.headers.get("If-Range")))
            print("Request", requests[-1], flush=True)
            self.send_response(206 if requested else 200)
            self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Disposition", f'attachment; filename="{name}"')
            self.send_header(header, validator)
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(len(encoded) - start))
            if mode == "gzip":
                self.send_header("Content-Encoding", "gzip")
            if requested:
                end = len(encoded) - (2 if mode == "bad-range" else 1)
                self.send_header("Content-Range", f"bytes {start}-{end}/{len(encoded)}")
            self.end_headers()
            try:
                for offset in range(start, len(encoded), 32768):
                    chunk = encoded[offset:offset + 32768]
                    if requested and mode == "bad-range":
                        chunk = b"x" * len(chunk)
                    self.wfile.write(chunk)
                    if len(requests) <= 2 and mode != "gzip":
                        time.sleep(0.095)
            except (BrokenPipeError, ConnectionResetError):
                pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Attachment) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        url = f"http://10.0.2.2:{server.server_port}/start"
        try:
            browser.open_url(url)
            browser.find(text=label, timeout=35)
            time.sleep(1)
            browser.tap(text=label)
            for confirmation in ["Download", "Continue", "OK"]:
                if len(requests) >= 2:
                    break
                try:
                    browser.tap(text=confirmation, timeout=3)
                    break
                except AssertionError:
                    pass
            deadline = time.monotonic() + 20
            while len(requests) < 2 and time.monotonic() < deadline:
                time.sleep(0.25)
            if len(requests) < 2:
                raise AssertionError("App transfer did not start")
            if mode != "gzip":
                time.sleep(2)
                browser.adb("shell", "am", "force-stop", browser.package)
                time.sleep(1)
                browser.open_url(url)
            expected = hashlib.sha256(body).hexdigest()
            deadline = time.monotonic() + 95
            while time.monotonic() < deadline:
                actual = browser.adb("shell", f"sha256sum /sdcard/Download/{name} 2>/dev/null || true")
                if actual.strip():
                    if actual.decode().split()[0] != expected:
                        raise AssertionError("Published bytes do not match source")
                    break
                time.sleep(1)
            else:
                raise AssertionError("File missing")
            if mode != "gzip" and not any(n > 0 and tag == validator for n, tag in requests):
                raise AssertionError("Missing validated range request")
            if mode == "bad-range" and requests[-1] != (0, None):
                raise AssertionError("Bad range did not trigger a clean request")
            print(mode, name, len(body), expected, "passed")
        finally:
            server.shutdown()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--device", required=True)
    parser.add_argument("--package", default="org.chromium.chrome")
    parser.add_argument("--artifacts", type=Path, required=True)
    parser.add_argument("--mode", choices=["gzip", "date", "etag", "bad-range"], required=True)
    args = parser.parse_args()
    run(AndroidBrowser(args.device, args.package, args.artifacts), args.mode)
