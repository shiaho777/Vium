import argparse
import base64
import json
import re
import ssl
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def page(mode):
    protection = {}
    if mode == 'keys':
        key, kid = (options.dir / 'fixture.secret').read_text().split()
        def encode(value):
            return base64.urlsafe_b64encode(bytes.fromhex(value)).decode().rstrip('=')
        protection['org.w3.clearkey'] = {'clearkeys': {encode(kid): encode(key)}}
    return '''<!doctype html><html lang=en><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1">
<style>body{font:16px sans-serif;margin:8px}video{display:block;width:98%;height:178px;background:#333}button{height:44px;width:80px}</style>
<body><video playsinline muted></video><button id=p>Play</button><button id=s>Seek</button><button id=h>Pause</button>
<p id=info>Loading</p><p id=state></p><pre id=output></pre>
<script>
const v=document.querySelector('video')
const records=[]
function mark(key){
 const line=[key,v.currentTime.toFixed(2),v.videoWidth,v.getVideoPlaybackQuality?.().totalVideoFrames].join(' ')
 fetch('/log?'+encodeURIComponent(line)).catch(()=>{})
 document.getElementById('state').textContent=line
 if(key!=='time'){
   records.unshift(line)
   document.getElementById('output').textContent=records.slice(0,10).join('\\n')
 }
}
document.getElementById('p').onclick=()=>v.play()
document.getElementById('s').onclick=()=>v.currentTime=11
document.getElementById('h').onclick=()=>v.pause()
for(const type of ['playing','loadedmetadata','loadeddata','pause','seeked','waiting','ended','error','encrypted'])
 v.addEventListener(type,()=>mark(type))
setInterval(()=>{if(!v.paused)mark('time')},1150)
window.onerror=(message,url,line,col)=>mark('error-'+line+'-'+col+'-'+message.slice(0,90))
window.onunhandledrejection=e=>mark('promise-'+String(e.reason).slice(0,72))
</script>
<script src="/dash.all.min.js"></script>
<script>
const player=dashjs.MediaPlayer().create()
document.getElementById('info').textContent='dash.js '+player.getVersion()
player.on(dashjs.MediaPlayer.events.ERROR,e=>mark('dash-error-'+String(e.error?.message||e.error).slice(0,100)))
player.on(dashjs.MediaPlayer.events.STREAM_INITIALIZED,()=>mark('initialized'))
player.initialize(v,undefined,true)
if(PROTECTED)player.setProtectionData(PROTECTION_DATA)
player.attachSource(location.origin+(PROTECTED?'/protected.mpd':'/clear.mpd'))
</script></body></html>'''.replace('PROTECTED',str(bool(protection)).lower()).replace('PROTECTION_DATA',json.dumps(protection)).encode()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, data, mime, code=200):
        self.send_response(code)
        self.send_header('Content-Type',mime)
        self.send_header('Content-Length',str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path=urllib.parse.urlparse(self.path).path[1:]
        print(urllib.parse.unquote(self.path)[:180],flush=True)
        if path in ('plain','keys'):
            return self.send(page(path),'text/html')
        if path=='log':
            return self.send(b'','text/plain',204)
        if path=='dash.all.min.js':
            return self.send(options.script.read_bytes(),'text/javascript')
        if re.fullmatch(r'(clear|protected)\.mpd|(clear|init)\.mp4|(video|clear)-[1-8]\.m4s',path):
            return self.send((options.dir/path).read_bytes(),
                             'application/dash+xml' if path.endswith('.mpd') else 'video/mp4')
        self.send(b'','text/plain',404)


class Server(ThreadingHTTPServer):
    def get_request(self):
        client,address=super().get_request()
        client.settimeout(12)
        return context.wrap_socket(client,server_side=True,do_handshake_on_connect=False),address


if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--dir',type=Path,required=True)
    parser.add_argument('--tls',type=Path,required=True)
    parser.add_argument('--script',type=Path,required=True)
    options=parser.parse_args()
    context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(options.tls/'server.crt',options.tls/'server.key')
    Server(('127.0.0.1',8813),Handler).serve_forever()
