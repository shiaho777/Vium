import argparse
import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        address = urlsplit(self.path)
        match = re.fullmatch(r"/(write|read|report)/([a-zA-Z0-9_-]{1,40})", address.path)
        if not match:
            self.send_error(404)
            return
        action, label = match.groups()
        cookie = re.search(r"(?:^|; *)vium_probe=([a-zA-Z0-9_-]{1,40})(?:;|$)", self.headers.get("Cookie", ""))
        if action == "report":
            values = parse_qs(address.query)
            storage = values.get("storage", ["empty"])[0]
            if not re.fullmatch(r"[a-zA-Z0-9_-]{1,40}", storage):
                storage = "unexpected"
            print(json.dumps(dict(label=label, cookie=cookie[1] if cookie else "empty",
                                  storage=storage, agent=self.headers.get("User-Agent", "")[:180])), flush=True)
            self.send_response(204)
            self.end_headers()
            return
        self.send_response(200)
        if action == "write":
            self.send_header("Set-Cookie", f"vium_probe={label}; HttpOnly; Max-Age=1800; SameSite=Lax; Path=/")
        body = f"""<!doctype html><meta name=viewport content="width=device-width,initial-scale=1">
        <title>Storage {label}</title><style>body{{font:22px sans-serif;padding:20px}}section{{height:2800px}}</style>
        <h1>{label}</h1><p id=result>Waiting</p><a href="/read/back-{label}">Next page</a><section></section>
        <script>
        let value='blocked';
        try {{
            if ('{action}'==='write') localStorage.setItem('vium_probe','{label}');
            value=localStorage.getItem('vium_probe')||'empty';
        }} catch(e) {{}}
        document.getElementById('result').textContent='Local storage '+value;
        fetch('/report/{label}?storage='+encodeURIComponent(value));
        </script>""".encode()
        self.send_header("Content-Type", "text/html;charset=UTF-8")
        self.send_header("Cache-Control","no-store")
        self.send_header("Content-Length",str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port",type=int,default=8876)
    ThreadingHTTPServer(("127.0.0.1",parser.parse_args().port), Handler).serve_forever()
