import html
import re
import urllib.parse


def media(name):
    return ('''<!doctype html><html><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1">
<style>body{margin:8px;font:15px sans-serif}video{display:block;width:98%;height:176px;background:#333}button{height:45px;width:78px}</style></head>
<body><video playsinline muted></video>
<button id=play>Play</button><button id=seek>Seek</button><button id=pause>Pause</button>
<p id=status></p><pre id=log></pre>
<script>
const name="MODE", v=document.querySelector('video'), historyLog=[]
function report(key) {
  const line=[key,v.currentTime.toFixed(2),v.videoWidth,v.readyState,v.getVideoPlaybackQuality?.().totalVideoFrames].join(' ')
  document.getElementById('status').textContent=line
  if(key!=='time') {
    historyLog.unshift(line)
    document.getElementById('log').textContent=historyLog.slice(0,12).join('\\n')
  }
  fetch('/events/'+name+'?'+encodeURIComponent(line)).catch(()=>{})
}
window.addEventListener('error',e=>report('exception-'+e.lineno+'-'+e.message.slice(0,60)))
window.addEventListener('unhandledrejection',e=>report('rejected-'+e.reason?.name))
const type='video/mp4; codecs="'+(name==='widevine'?'avc1.42c01e':'avc1.42c00c')+'"'
for(const key of ['playing','loadedmetadata','waiting','ended','error','seeked','pause'])
  v.addEventListener(key,()=>report(key))
document.querySelector('#play').onclick=()=>v.play().catch(e=>report('play-'+e.name))
document.querySelector('#seek').onclick=()=>v.currentTime=11
document.querySelector('#pause').onclick=()=>v.pause()
setInterval(()=>{if(!v.paused)report('time')},1150)
async function start() {
  report('api-'+typeof MediaSource+'-'+typeof navigator.requestMediaKeySystemAccess)
  if(!MediaSource.isTypeSupported(type))throw new Error('codec')
  if(name!=='mse') {
    const access=await navigator.requestMediaKeySystemAccess(name==='widevine'?'com.widevine.alpha':'org.w3.clearkey',
      [{initDataTypes:['cenc'],videoCapabilities:[{contentType:type}],sessionTypes:['temporary']}])
    report('access')
    const keys=await access.createMediaKeys()
    await v.setMediaKeys(keys)
    report('keys')
    v.addEventListener('encrypted',async e=>{
      report('encrypted')
      const session=keys.createSession()
      session.addEventListener('keystatuseschange',()=>session.keyStatuses.forEach(s=>report('status-'+s)))
      session.addEventListener('message',async event=>{
        report('message')
        const url=name==='widevine'?'https://proxy.uat.widevine.com/proxy':name==='deny-keys'?'/denied':'/license'
        const response=await fetch(url,{method:'POST',body:event.message})
        report('license-'+response.status)
        if(!response.ok){await session.close();report('closed');return}
        await session.update(await response.arrayBuffer())
        report('usable')
      })
      await session.generateRequest(e.initDataType,e.initData)
    },{once:true})
  }
  const media=new MediaSource()
  media.addEventListener('sourceopen',async()=>{
    report('open')
    const buffer=media.addSourceBuffer(type)
    const files=name==='widevine'?['wv-test.mp4']:[name==='mse'?'clear.mp4':'init.mp4',
      ...Array.from({length:8},(_,i)=>(name==='mse'?'clear':'video')+'-'+(i+1)+'.m4s')]
    for(const file of files) {
      const data=await (await fetch('/'+file)).arrayBuffer()
      await new Promise((resolve,reject)=>{
        buffer.addEventListener('updateend',resolve,{once:true})
        buffer.addEventListener('error',reject,{once:true})
        buffer.appendBuffer(data)
      })
    }
    report('appended-'+buffer.buffered.length)
    media.endOfStream()
    await v.play()
  },{once:true})
  v.src=URL.createObjectURL(media)
}
start().catch(e=>report('start-'+e.name+'-'+String(e.message).slice(0,60)))
</script></body></html>''').replace('MODE',name).encode()


def member(name, port):
    return f'''<!doctype html><html lang=en><head><title>Vium {html.escape(name)}</title>
<meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<link rel=stylesheet href="https://127.0.0.1:{port+1}/private/styles.css">
</head><body><h2>Vium {html.escape(name)}</h2>
<article data-secret="session-test-value"></article>
<div id=panel></div>
<img width=120 height=65 src="https://127.0.0.1:{port+1}/private/picture.png">
<div class=cover>Member garden</div>
<iframe width=300 height=46 src="/private/frame"></iframe>
<details><summary>Field notes</summary><p>Expanded entry</p></details>
<input type=password value="secret-test-value">
<script>
document.querySelector("details").open=true
const widget=document.getElementById("panel")
if(widget.attachShadow)widget.attachShadow({{mode:'open'}}).innerHTML='<strong style="color:#086e43">Shadow panel</strong>'
fetch('/private/text').then(r=>r.text()).then(body=>document.querySelector('article').textContent=body)
</script></body></html>'''.encode()


def extra(handler, path, root, port):
    if path in ('mse','eme','deny-keys','widevine'):
        handler.send(media(path),'text/html')
        return True
    if re.fullmatch(r'clear\.mp4|clear-\d+\.m4s|wv-test\.mp4',path):
        handler.send((root/path).read_bytes(),'video/mp4')
        return True
    if re.fullmatch(r'login/[a-zA-Z0-9]+',path):
        handler.send(('''<!doctype html><meta name=viewport content="width=device-width,initial-scale=1">
<form action="/signin/'''+path.split('/')[1]+'''" method=post><input name=user value=tester>
<input type=password name=password value="fixture-only"><button style="position:fixed;top:130px;left:20px;width:170px;height:65px">Sign in</button></form>''').encode(),'text/html')
        return True
    if path.startswith('member/') or path.startswith('private/'):
        if 'ViumMember=fixture-only' not in handler.headers.get('Cookie',''):
            handler.send(b'Access denied','text/plain',403)
            return True
        if path.startswith('member/'):
            handler.send(member(path.split('/')[-1],port),'text/html')
            return True
        file=path.split('/')[-1]
        if file in ('picture.png','garden.png','sample.ttf'):
            data=(root/file).read_bytes()
            mime='image/png' if file.endswith('.png') else 'font/ttf'
        else:
            data,mime={
                'styles.css':(b'@import "base.css"; .cover{height:66px;background-image:url(garden.png)} @font-face{font-family:Member;src:url(sample.ttf)} body{font-family:Member,sans-serif}', 'text/css'),
                'base.css':(b'body{background:#e5fbff;color:#004c3e}', 'text/css'),
                'text':(b'Loaded after login','text/plain'),
                'frame':(b'<strong>Private frame</strong><script>document.title="active"</script>','text/html')
            }[file]
        handler.send_response(200)
        handler.send_header('Content-Type',mime)
        handler.send_header('Content-Length',str(len(data)))
        handler.send_header('Access-Control-Allow-Origin',f'https://127.0.0.1:{port}')
        handler.send_header('Access-Control-Allow-Credentials','true')
        handler.send_header('Cache-Control','private, no-store')
        handler.end_headers()
        handler.wfile.write(data)
        return True
    return False


def signin(handler, data):
    if not re.fullmatch('/signin/[a-zA-Z0-9]+',handler.path):
        return False
    if urllib.parse.parse_qs(data.decode()) != {'user':['tester'],'password':['fixture-only']}:
        handler.send(b'Unauthorized','text/plain',403)
        return True
    handler.send_response(303)
    handler.send_header('Location','/member/'+handler.path.split('/')[-1])
    handler.send_header('Set-Cookie','ViumMember=fixture-only; Path=/; HttpOnly; Secure; SameSite=Lax')
    handler.end_headers()
    return True
