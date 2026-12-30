import argparse
import ssl
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs

HEADER = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Vium form</title>
<style>body{background:#e0f8ee;margin:0;padding:12px;font:18px sans-serif}
h1{font-size:20px;height:35px;margin:0}
input,button{font-size:20px;display:block;box-sizing:border-box;width:100%;height:46px;margin:0 0 10px}
button{background:#154970;border:0;border-radius:8px;color:white}</style>"""
LOGIN = """<h1>Vium login</h1>
<form method="post" action="/accepted">
<input name="account" autocomplete="username" placeholder="Test account" required>
<input type="password" name="credential" autocomplete="current-password" placeholder="Test password" required>
<button>Sign in</button></form>
<p id="check">Empty</p>
<script>
const check=()=>document.querySelector('#check').textContent=
    document.querySelector('input[type=password]').value ? 'Password present' : 'Empty'
document.addEventListener('input',check)
</script>"""
CONTACT = """<h1>Shipping details</h1>
<form method="post" action="/contact">
<input name="name" autocomplete="name" placeholder="Name">
<input name="email" autocomplete="email" placeholder="Email">
<input name="street" autocomplete="street-address" placeholder="Street">
<input name="city" autocomplete="address-level2" placeholder="City">
<input name="state" autocomplete="address-level1" placeholder="State">
<input name="zip" autocomplete="postal-code" placeholder="ZIP">
<input name="country" autocomplete="country" placeholder="Country">
<button>Submit</button></form>"""


PAYMENT = """<h1>Payment details</h1>
<form method="post" action="/payment">
<input name="name" autocomplete="cc-name" placeholder="Cardholder">
<input name="number" autocomplete="cc-number" placeholder="Number">
<input name="expiry" autocomplete="cc-exp" placeholder="MM/YYYY">
<button>Submit</button></form>"""


class Handler(BaseHTTPRequestHandler):
    def page(self, content):
        body = (HEADER + content).encode()
        self.send_response(200)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == '/favicon.ico':
            return self.send_error(404)
        print(self.headers.get('User-Agent', ''), flush=True)
        if self.path == '/replace':
            return self.page(LOGIN + """<script>
const first=document.querySelector('[type=password]')
first.addEventListener('focus',()=>setTimeout(()=>{
    const fresh=first.cloneNode()
    first.replaceWith(fresh)
    first.addEventListener('input',()=>fetch('/unexpected'))
    fresh.addEventListener('input',()=>fetch('/unexpected'))
    document.querySelector('#check').textContent='Replaced'
},750))
</script>""")
        self.page({'/contact':CONTACT,'/payment':PAYMENT}.get(self.path,LOGIN))

    def do_POST(self):
        length = self.headers.get('Content-Length','')
        if not length.isdecimal() or not 0 < int(length) <= 4096:
            return self.send_error(400)
        values = parse_qs(self.rfile.read(int(length)).decode())
        if self.path == '/accepted':
            accepted = values == {'account':['viumtest'],'credential':['OnlyDemo782']}
        elif self.path == '/contact':
            accepted = values == {'name':['Test Vium'],'email':['vium@example.test'],
                                  'street':['101 Test Street'],'city':['San Francisco'],
                                  'state':['CA'],'zip':['94107'],'country':['US']}
        elif self.path == '/payment':
            accepted = (values.get('name') == ['Test Vium']
                        and values.get('number') == ['4111111111111111']
                        and values.get('expiry') == ['12/2032'])
        else:
            return self.send_error(404)
        print(self.path, 'matched' if accepted else 'mismatch', flush=True)
        self.page('<h1>Accepted</h1><a href="/login">Return to form</a>' if accepted else '<h1>Retry</h1>'+LOGIN)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port',type=int,default=8772)
    parser.add_argument('--tls',type=Path,required=True)
    args = parser.parse_args()
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(args.tls / 'server.crt',args.tls / 'server.key')
    with ThreadingHTTPServer(('127.0.0.1',args.port),Handler) as server:
        server.socket = context.wrap_socket(server.socket,server_side=True)
        server.serve_forever()
