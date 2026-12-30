import argparse
import hashlib
from email import policy
from email.parser import BytesParser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit


DATA = b'Vium integration: ' + bytes(range(32, 127)) * 10000
PAGE = """<!doctype html><html><meta name="viewport" content="width=device-width,initial-scale=1"><title>{title} - Vium</title><style>body{margin:10px;font:16px sans-serif;background:{color}}*{box-sizing:border-box}h2{margin:5px 0}button,a,input{display:block;width:100%;height:42px;background:white;margin:7px 0;font-size:16px;border-radius:8px;padding:9px;color:black;border:1px solid #777}a{text-decoration:none}#status{font-weight:bold;background:#fff;padding:5px}p{overflow-wrap:anywhere;font-size:13px}</style><h2>{title} / Test</h2><a href="{link}">Next page</a><input type=file name="item" id="up" accept="text/plain"><a href="/download" download>Download file</a><button id="geo">Location</button><button id="media">Microphone</button><button id="confirm">Dialog</button><div id="status">Ready</div><p id="user"></p><button id="camera">Camera</button><script>
const byId=k=>document.getElementById(k)
const show=s=>{byId("status").textContent=s;fetch('/event?v='+encodeURIComponent(s))}
byId("user").textContent=navigator.userAgent
byId("geo").onclick=()=>navigator.geolocation?navigator.geolocation.getCurrentPosition(p=>show('location ok'),e=>show('location '+e.code),{timeout:10000}):show("geo missing")
async function capture(device) {
  try {
    const stream=await navigator.mediaDevices.getUserMedia({[device]:true})
    try {
      const track=stream.getTracks()[0]
      if (!track || track.readyState!=='live') throw Error('track unavailable')
      if (device==='video') {
        const video=document.createElement('video')
        video.playsInline=video.autoplay=video.muted=true
        video.style.width='180px'
        document.body.append(video)
        video.srcObject=stream
        await Promise.race([new Promise((resolve,reject)=>{
          const timeout=setTimeout(()=>reject(Error('frame timeout')),12000)
          const check=()=>{
            if (video.videoWidth>0 && video.currentTime>0.1 && !track.muted) {
              clearTimeout(timeout)
              resolve()
            } else if (track.readyState==='live') setTimeout(check,100)
          }
          check()
        }),video.play().then(()=>new Promise(()=>{}))])
        show('video '+video.videoWidth+'x'+video.videoHeight)
      } else {
        await new Promise(resolve=>setTimeout(resolve,600))
        show(track.muted || track.readyState!=='live' ? 'audio inactive' : 'audio live')
      }
    } finally {stream.getTracks().forEach(t=>t.stop())}
  } catch(e) {show(e.name==='Error'?e.message:e.name)}
}
byId("media").onclick=()=>capture('audio')
byId("camera").onclick=()=>capture('video')
byId("confirm").onclick=()=>show("confirm "+window.confirm("Vium test?"))
byId("up").onchange=async()=>{const data=new FormData();data.append("item",byId("up").files[0]);show(await (await fetch('/upload',{method:'POST',body:data})).text())}
</script></html>"""


BOTH = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Camera and microphone</title><style>body{margin:0;background:#d5ebff;font:18px sans-serif}
button{width:100%;margin-top:34px;height:55px}video{width:90%}</style>
<button>Start camera and microphone</button><p>Ready</p><video muted autoplay playsinline></video>
<script>
const report=value=>{document.querySelector('p').textContent=value;fetch('/event?v='+encodeURIComponent(value))}
document.querySelector('button').onclick=async()=>{
  const player=document.querySelector('video')
  let stream
  try {
    stream=await navigator.mediaDevices.getUserMedia({audio:true,video:true})
    const audio=stream.getAudioTracks()[0],video=stream.getVideoTracks()[0]
    player.srcObject=stream
    player.play().catch(()=>{})
    const start=Date.now()
    while ((!player.videoWidth || player.currentTime<0.4 || audio.muted || video.muted)
      && Date.now()-start<12000) await new Promise(ok=>setTimeout(ok,100))
    if (!player.videoWidth || player.currentTime<0.4 || [audio,video].some(t=>t.muted || t.readyState!=='live'))
      throw Error('Stream unavailable')
    stream.getTracks().forEach(t=>t.stop())
    if (stream.getTracks().some(t=>t.readyState!=='ended')) throw Error('Stop failed')
    report('Audio + video '+player.videoWidth+'x'+player.videoHeight+' stopped')
  } catch(e) { report(e.name==='Error'?e.message:e.name) }
  finally { if(stream) stream.getTracks().forEach(t=>t.stop()) }
}
</script>"""


class Handler(BaseHTTPRequestHandler):
    def respond(self, body, mime='text/html; charset=utf-8', download=False):
        self.send_response(200)
        self.send_header('Content-Type', mime)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        if download:
            self.send_header('Content-Disposition', 'attachment; filename="viumpage.txt"')
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = urlsplit(self.path).path
        print(self.headers.get('User-Agent', ''), flush=True)
        if path == '/both':
            return self.respond(BOTH.encode())
        if path == '/download':
            return self.respond(DATA, 'application/octet-stream', True)
        if path in ('/event', '/favicon.ico'):
            return self.respond(b'', 'text/plain')
        if path in ('/article', '/long'):
            body = '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">'
            body += '<title>A walk in the park</title><article><h1>A walk in the park</h1>'
            body += '<button onclick="alert(\'Vium alert\')">Alert</button>'
            for i in range(1, 501 if path == '/long' else 13):
                body += f'<p>Part {i}. On our walk through the park we followed the river to the old mill. '
                body += 'We stopped to watch the ducks by the bridge, then took the winding path back home.</p>'
            return self.respond((body + '</article>').encode())
        if path not in ('/', '/one', '/two'):
            return self.send_error(404)
        second = path == '/two'
        body = PAGE.replace('{title}', 'Second' if second else 'First')
        body = body.replace('{color}', '#ffdb99' if second else '#b6e4ff')
        self.respond(body.replace('{link}', '/one' if second else '/two').encode())

    def do_POST(self):
        length = self.headers.get('Content-Length', '')
        if self.path != '/upload' or not length.isdecimal() or int(length) > 1048576:
            return self.send_error(400)
        header = 'Content-Type: ' + self.headers.get('Content-Type', '') + '\r\n\r\n'
        form = BytesParser(policy=policy.default).parsebytes(header.encode() + self.rfile.read(int(length)))
        for item in form.iter_parts():
            if item.get_filename():
                data = item.get_payload(decode=True)
                if data != DATA:
                    return self.respond(b'upload mismatch', 'text/plain')
                print('upload ok', len(data), hashlib.sha256(data).hexdigest(), flush=True)
                return self.respond(b'upload ok', 'text/plain')
        self.send_error(400)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, default=8764)
    parser.add_argument('--fixture', type=Path)
    args = parser.parse_args()
    if args.fixture:
        with args.fixture.open('xb') as fixture:
            fixture.write(DATA)
    print('expected', len(DATA), hashlib.sha256(DATA).hexdigest(), flush=True)
    with ThreadingHTTPServer(('127.0.0.1', args.port), Handler) as server:
        server.serve_forever()
