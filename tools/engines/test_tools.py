import argparse
import html
import http.server
import re
import ssl
import urllib.parse
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--port', type=int, default=8791)
parser.add_argument('--tls', type=Path)
parser.add_argument('--video', type=Path, required=True)
args = parser.parse_args()

article = """Le jardin est ouvert tous les jours de la semaine. Les enfants regardent les oiseaux
près de la rivière et les parents se promènent sous les arbres. Les fleurs sont très belles
au printemps. Chaque matin nous préparons du pain frais et du café pour le petit déjeuner."""

reader = """The garden opens every morning at sunrise. Children watch the birds near the river
while their parents walk through the trees. The flowers bloom in spring and the leaves change
color in the autumn. Volunteers from the neighborhood welcome visitors every day."""

media = """
<video id="v" width="288" height="162" playsinline preload="auto" src="/clip.mp4"></video>
<div><button id="play">Play</button><button id="pause">Pause</button><button id="seek">Seek</button>
<button id="full">Full</button></div><p id="status"></p>
<script>
const movie = document.querySelector('video');
document.getElementById('play').onclick=()=>movie.play().catch(e=>report(e.name));
document.getElementById('pause').onclick=()=>movie.pause();
document.getElementById('seek').onclick=()=>movie.currentTime=5;
document.getElementById('full').onclick=()=>movie.requestFullscreen().catch(e=>report(e.name));
function report(event){
 const text=[event, movie.currentTime.toFixed(1), movie.videoWidth, movie.paused, !!document.fullscreenElement,
             movie.muted, movie.error && movie.error.code].join(' ');
 document.getElementById('status').textContent=text;
 fetch('/events?'+encodeURIComponent(text)).catch(()=>{});
}
for(const e of ['loadedmetadata','playing','pause','seeked','ended','error','volumechange'])
 movie.addEventListener(e,()=>report(e));
report('init');
document.addEventListener('fullscreenchange',()=>report('fullscreen'));
setInterval(()=>{if(!movie.paused) report('progress')},1500);
</script>"""

def page(path):
    name = html.escape(path.rsplit('/', 1)[-1])
    language = 'fr' if path.startswith('/french/') else 'en'
    body = f"""<article><h1 id="title">Original</h1><canvas width="160" height="38"></canvas>
    <script>
    document.getElementById('title').textContent="Vium {name}";
    let context=document.querySelector('canvas').getContext('2d');
    context.fillStyle='#008157';context.fillRect(0,0,160,38);
    context.fillStyle='#fff';context.font='20px sans-serif';context.fillText('Green garden',14,25);
    </script>
    {''.join(f'<p>{article if language=="fr" else reader}</p>' for _ in range(8))}
    <p>Last line {name}</p><input type="password" value="secret-test-value"></article>"""
    if path.startswith('/media/'):
        body = media
    return f"""<!doctype html><html lang="{language}"><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <meta property="og:type" content="article"><title>Vium {name}</title>
    <style>body{{font:18px sans-serif;margin:12px}}h1{{color:#074b83;font-size:26px}}
    button{{height:55px;width:21%;margin:4px;font-size:16px}}</style></head>
    <body>{body}<span hidden data-padding="{'x'*14000}"></span></body></html>""".encode()

class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        path = urllib.parse.urlsplit(self.path).path
        if path == '/events':
            self.send_response(204)
            self.end_headers()
            return
        is_video = path == '/clip.mp4'
        data = args.video.read_bytes() if is_video else page(path)
        first, last = 0, len(data)-1
        request = re.fullmatch(r'bytes=(\d+)-(\d*)', self.headers.get('Range', '')) if is_video else None
        if request:
            first = int(request[1])
            last = min(last, int(request[2] or last))
            if not 0 <= first <= last:
                self.send_error(416)
                return
            self.send_response(206)
            self.send_header('Content-Range',f'bytes {first}-{last}/{len(data)}')
        else:
            self.send_response(200)
        self.send_header('Cache-Control','no-store')
        self.send_header('Content-Type','video/mp4' if is_video else 'text/html; charset=utf-8')
        self.send_header('Accept-Ranges','bytes')
        self.send_header('Content-Length',str(last-first+1))
        self.end_headers()
        self.wfile.write(data[first:last+1])
        print(self.path, self.headers.get('User-Agent'),flush=True)

server = http.server.ThreadingHTTPServer(('127.0.0.1',args.port),Handler)
if args.tls:
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(args.tls/'server.crt',args.tls/'server.key')
    server.socket = ctx.wrap_socket(server.socket,server_side=True)
server.serve_forever()
