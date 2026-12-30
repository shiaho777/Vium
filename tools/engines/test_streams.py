import argparse
import test_extensions
import base64
import html
import json
import re
import secrets
import ssl
import subprocess
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def b64(value):
    return base64.urlsafe_b64encode(bytes.fromhex(value)).decode().rstrip('=')


def prepare(root, clip, ffmpeg, packager):
    from PIL import Image, ImageDraw
    root.mkdir(exist_ok=True, parents=True)
    data = clip.read_bytes()
    if not data:
        raise ValueError('Empty input file')
    (root / 'clip.mp4').write_bytes(data)
    for filename, background, color in [('garden', '#128647', '#04623e'), ('picture', '#ff9b31', '#ff6700')]:
        image = Image.new('RGB', (120, 65), background)
        ImageDraw.Draw(image).ellipse((21, 4, 81, 63), fill=color)
        image.save(root / (filename + '.png'))
    subprocess.run([ffmpeg, '-loglevel', 'error', '-y', '-i', 'clip.mp4', '-c', 'copy', '-hls_time',
                    '1', '-hls_list_size', '0', 'playlist.m3u8'], cwd=root, check=True)
    if (root / 'playlist.m3u8').read_text().count('#EXTINF:1.000000,') != 16:
        raise ValueError('Expected a 16 second clip with a keyframe every second')
    repeats = max(1, (154 * 1024 * 1024) // len(data))
    subprocess.run([ffmpeg, '-loglevel', 'error', '-y', '-stream_loop', str(repeats), '-i', 'clip.mp4',
                    '-c', 'copy', '-movflags', '+faststart', 'large.mp4'], cwd=root, check=True)
    subprocess.run([packager, 'in=clip.mp4,stream=video,init_segment=clear.mp4,segment_template=clear-$Number$.m4s',
                    '--segment_duration', '2', '--generate_static_live_mpd', '--mpd_output', 'clear.mpd'], cwd=root, check=True)
    key, kid = secrets.token_hex(16), secrets.token_hex(16)
    (root / 'fixture.secret').write_text(key + ' ' + kid)
    subprocess.run([packager, 'in=clip.mp4,stream=video,init_segment=init.mp4,segment_template=video-$Number$.m4s',
                    '--enable_raw_key_encryption', '--keys', f'label=:key_id={kid}:key={key}',
                    '--protection_systems', 'CommonSystem', '--clear_lead', '0', '--segment_duration', '2',
                    '--generate_static_live_mpd', '--mpd_output', 'protected.mpd'], cwd=root, check=True)


def page(name):
    source = {'live': 'live.m3u8', 'large': 'large.mp4', 'plain': 'clip.mp4',
              'sequential': 'sequential.mp4', 'drm': 'protected.mpd', 'reject': 'protected.mpd'}[name]
    attrs = ''
    if name in ('drm', 'reject'):
        license_path = 'license' if name == 'drm' else 'denied'
        attrs = f'data-drm-system="org.w3.clearkey" data-license-url="/{license_path}"'
    return f"""<!doctype html><html lang="en"><meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Stream {name}</title><style>button{{width:88px;height:52px}} body{{font:16px sans-serif}}</style>
    <video width="288" height="162" preload="auto" playsinline {attrs}></video>
    <div><button onclick="v.play()">Play</button><button onclick="v.currentTime=v.duration*.94">Seek</button>
    <button onclick="v.pause()">Pause</button></div><p>{name}</p><p id="status"></p>
    <script>
    const v=document.querySelector('video');
    function report(event){{
      let state=[event,v.currentTime.toFixed(2),v.duration.toFixed(2),v.videoWidth,v.paused,v.error&&v.error.code].join(' ');
      document.getElementById('status').textContent=state;
      fetch('/events/{name}?'+encodeURIComponent(state)).catch(()=>{{}});
    }}
    for (let key of ['loadedmetadata','playing','pause','seeked','ended','error','waiting'])
        v.addEventListener(key,()=>report(key));
    v.src='/{source}';
    setInterval(()=>{{if(!v.paused)report('progress')}},1200);
    </script></html>""".encode()


def article(name):
    text = ("The botanists visited a small garden by the river in the morning. "
            "They counted the birds and recorded the weather. The trees were flowering, "
            "and children from the village came to see how the plants had grown.")
    origin = f'https://127.0.0.1:{args.port+1}'
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8">
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <meta property="og:type" content="article"><title>Vium {html.escape(name)}</title>
      <link rel="stylesheet" href="{origin}/theme/styles.css"></head>
      <body><article><h1>Vium {html.escape(name)}</h1><img width="120" height="65" src="{origin}/picture.png">
      <div class="cover">Green garden</div>{''.join(f'<p>{text}</p>' for _ in range(6))}
      <input type="password" value="secret-test-value"></article></body></html>""".encode()


class FixtureServer(ThreadingHTTPServer):
    request_queue_size = 64

    def get_request(self):
        channel, address = super().get_request()
        channel.settimeout(12)
        return ctx.wrap_socket(channel, server_side=True, do_handshake_on_connect=False), address


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *unused):
        pass

    def send(self, data, mime, code=200):
        self.send_response(code)
        self.send_header('Content-Type', mime)
        if mime == 'font/ttf':
            self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        data = self.rfile.read(int(self.headers['Content-Length']))
        if test_extensions.signin(self,data):
            return
        key, kid = (args.dir / 'fixture.secret').read_text().split()
        authorized = self.path == '/license' and json.loads(data).get('kids') == [b64(kid)]
        print(self.path, 'authorized' if authorized else 'refused', flush=True)
        if not authorized:
            return self.send(b'', 'application/json', 403)
        response = dict(keys=[dict(kty='oct', kid=b64(kid), k=b64(key))], type='temporary')
        self.send(json.dumps(response).encode(), 'application/json')

    def do_GET(self):
        path = urllib.parse.urlsplit(self.path).path.strip('/')
        print(time.strftime('%T'), self.server.server_port, urllib.parse.unquote(self.path),
              self.headers.get('Range', ''), 'cookie' if self.headers.get('Cookie') else '', flush=True)
        if path.startswith('events/'):
            return self.send(b'', 'text/plain', 204)
        if test_extensions.extra(self,path,args.dir,args.port):
            return
        if path.startswith('article/'):
            return self.send(article(path.split('/')[-1]), 'text/html')
        if path == 'theme/styles.css':
            styles = b"@import 'base.css'; .cover {background-image:url(../garden.png);height:64px;color:white} h1{color:#1b604e}"
            if (args.dir/'sample.ttf').is_file():
                styles += b"@font-face{font-family:Sample;src:url(../sample.ttf)} .cover{font-family:Sample}"
            return self.send(styles, 'text/css')
        if path == 'sample.ttf' and (args.dir/path).is_file():
            return self.send((args.dir/path).read_bytes(), 'font/ttf')
        if path == 'theme/base.css':
            return self.send(b'body{font:18px sans-serif;background:#e5fbff}', 'text/css')
        if path in ('garden.png', 'picture.png'):
            return self.send((args.dir/path).read_bytes(), 'image/png')
        if path in ('live', 'large', 'drm', 'reject', 'plain', 'sequential'):
            return self.send(page(path), 'text/html')
        if path == 'live.m3u8':
            start = int(time.monotonic() - epoch)
            playlist = f'#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:{start}\n#EXT-X-DISCONTINUITY-SEQUENCE:{start//16}\n'
            for index in range(start, start+6):
                if index != start and index % 16 == 0:
                    playlist += '#EXT-X-DISCONTINUITY\n'
                playlist += f'#EXTINF:1.000000,\n/segment-{index}.ts\n'
            return self.send(playlist.encode(), 'application/vnd.apple.mpegurl')
        segment = re.fullmatch(r'segment-(\d+)\.ts', path)
        if segment:
            file = args.dir / f'playlist{int(segment.group(1)) % 16}.ts'
            return self.send(file.read_bytes(), 'video/mp2t')
        if path == 'protected.mpd':
            return self.send((args.dir/path).read_bytes(), 'application/dash+xml')
        if not re.fullmatch(r'(large|sequential|init|clip)\.mp4|video-\d+\.m4s', path):
            return self.send(b'', 'text/plain', 404)
        file = args.dir/('large.mp4' if path == 'sequential.mp4' else path)
        size = file.stat().st_size
        byte_range = re.fullmatch(r'bytes=(\d+)-(\d*)', self.headers.get('Range', ''))
        first, last = 0, size - 1
        if byte_range and path != 'sequential.mp4':
            first = int(byte_range.group(1))
            last = min(last, int(byte_range.group(2) or last))
            if first > last:
                return self.send(b'', 'video/mp4', 416)
            self.send_response(206)
            self.send_header('Content-Range', f'bytes {first}-{last}/{size}')
            self.send_header('Accept-Ranges', 'bytes')
        else:
            self.send_response(200)
        self.send_header('Content-Length', str(last-first+1))
        self.send_header('Content-Type', 'video/mp4')
        self.end_headers()
        with file.open('rb') as src:
            src.seek(first)
            while src.tell() <= last:
                try:
                    self.wfile.write(src.read(min(last-src.tell()+1,65536)))
                except OSError:
                    break
                if size > 100000000:
                    time.sleep(.035)
            print('served', path, first, src.tell()-first, flush=True)


parser = argparse.ArgumentParser()
parser.add_argument('--port', type=int, default=8811)
parser.add_argument('--tls', type=Path, required=True)
parser.add_argument('--dir', type=Path, required=True)
parser.add_argument('--prepare', type=Path)
parser.add_argument('--ffmpeg', default='ffmpeg')
parser.add_argument('--packager', default='packager')
args = parser.parse_args()
if args.prepare:
    prepare(args.dir, args.prepare, args.ffmpeg, args.packager)
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain(args.tls/'server.crt', args.tls/'server.key')
epoch = time.monotonic()
for port in (args.port+1, args.port):
    server = FixtureServer(('127.0.0.1',port), Handler)
    if port == args.port:
        server.serve_forever()
    else:
        threading.Thread(target=server.serve_forever,daemon=True).start()
