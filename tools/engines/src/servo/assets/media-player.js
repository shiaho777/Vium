'use strict'
const ephemeral=document.body?.dataset?.private==='true'
const sources=new Map(), buffers=new Map(), access=new Map(), keys=new Map(), sessions=new Map()
const emit=(...args)=>Channel.emit(JSON.stringify(args))
const error=(id,e)=>emit('reject',id,e.name||'OperationError')
const video=document.createElement('video')
video.playsInline=true
video.controls=true
video.controlsList='nodownload noremoteplayback'
video.disablePictureInPicture=true
document.body.append(video)
let visible=true, silent=false, wanted=false, muted=false, objectURL='', current=0
const encode=data=>{
  const bytes=new Uint8Array(data)
  let s=''
  for(let i=0;i<bytes.length;i+=8192) s+=String.fromCharCode(...bytes.subarray(i,i+8192))
  return btoa(s)
}
const decode=data=>Uint8Array.from(atob(data),c=>c.charCodeAt(0))
const ranges=r=>Array.from({length:r.length},(_,i)=>[r.start(i),r.end(i)])
const state=event=>{
  if(!current)return
  emit('video',current,event,video.currentTime,String(video.duration),video.videoWidth,video.videoHeight,
    video.readyState,video.paused,video.seeking,video.ended,ranges(video.buffered),ranges(video.seekable),
    video.error?.code||0,video.getVideoPlaybackQuality?.().totalVideoFrames||0,video.getVideoPlaybackQuality?.().droppedVideoFrames||0)
}
for(const type of ['loadstart','loadedmetadata','loadeddata','canplay','canplaythrough','durationchange','progress',
  'playing','play','pause','waiting','waitingforkey','timeupdate','seeking','seeked','ended','error','resize','stalled','ratechange','volumechange']) {
  video.addEventListener(type,()=>{
    if(type==='ended'||(type==='pause'&&visible&&video.paused))wanted=false
    if(type==='play')wanted=true
    if(type==='volumechange'&&!silent)muted=video.muted
    if(type==='volumechange'&&silent&&!video.muted)video.muted=true
    if(current&&(type==='volumechange'||type==='ratechange'))
      emit('settings',current,muted,video.volume,video.playbackRate)
    if(visible||type!=='pause')state(type)
  })
}
video.onencrypted=e=>emit('encrypted',current,e.initDataType,encode(e.initData))
function visibility(active,quiet) {
  visible=active
  silent=quiet
  video.muted=muted||silent
  if(!visible) video.pause()
  else if(wanted&&video.paused) video.play().catch(()=>state('error'))
}
function dispose() {
  const source=sources.get(current)
  current=0
  wanted=false
  video.pause()
  video.removeAttribute('src')
  video.load()
  if(objectURL) URL.revokeObjectURL(objectURL)
  objectURL=''
  for(const [id,b] of buffers) if(b.source===source)buffers.delete(id)
}
function createSource(id) {
  if(sources.size>=12)throw new DOMException('Too many media sources','QuotaExceededError')
  const media=new MediaSource()
  sources.set(id,media)
  for(const type of ['sourceopen','sourceended','sourceclose'])media.addEventListener(type,()=>{
    emit('source',id,type,media.readyState,String(media.duration))
    if(type==='sourceclose')sources.delete(id)
  })
}
function add(id,mid,mime) {
  const source=sources.get(mid), buffer=source.addSourceBuffer(mime)
  buffers.set(id,{source,buffer,parts:[],length:0})
  for(const type of ['update','error','abort','updateend'])buffer.addEventListener(type,()=>{
    emit('buffer',id,type,ranges(buffer.buffered),String(source.duration),buffer.timestampOffset)
  })
}
function append(entry,part,last) {
  const bytes=decode(part)
  if(entry.length+bytes.length>32*1024*1024)throw new DOMException('Buffer quota','QuotaExceededError')
  entry.parts.push(bytes)
  entry.length+=bytes.length
  if(!last)return
  const data=new Uint8Array(entry.length)
  let offset=0
  for(const chunk of entry.parts){data.set(chunk,offset);offset+=chunk.length}
  entry.parts=[]
  entry.length=0
  entry.buffer.appendBuffer(data)
}
function session(id,kid,type) {
  if(sessions.size>=32)throw new DOMException('Session quota','QuotaExceededError')
  if(ephemeral&&type!=='temporary')throw new DOMException('Private playback','NotSupportedError')
  const s=keys.get(kid).createSession(type)
  sessions.set(id,s)
  s.onmessage=e=>emit('message',id,e.messageType,encode(e.message),s.sessionId)
  s.onkeystatuseschange=()=>{
    const statuses=[]
    s.keyStatuses.forEach((status,k)=>statuses.push([encode(k),status]))
    emit('statuses',id,s.sessionId,String(s.expiration),statuses)
  }
  s.closed.then(()=>{sessions.delete(id);emit('closed',id)})
}
async function receive(raw) {
  const [,op,id,a,b,c]=JSON.parse(raw)
  let result
  try {
    switch(op) {
      case 'access': {
        if(!['org.w3.clearkey','com.widevine.alpha'].includes(a)||access.size>=24)
          throw new DOMException('Key system','NotSupportedError')
        const configs=ephemeral?b.filter(config=>config.persistentState!=='required'
          &&config.distinctiveIdentifier!=='required'
          &&(!config.sessionTypes||config.sessionTypes.every(type=>type==='temporary')))
          .map(config=>({...config,persistentState:'not-allowed',distinctiveIdentifier:'not-allowed',
            sessionTypes:['temporary']})):b
        if(!configs.length)throw new DOMException('Key configuration','NotSupportedError')
        const item=await navigator.requestMediaKeySystemAccess(a,configs)
        access.set(id,item)
        result=item.getConfiguration()
        break
      }
      case 'keys':
        if(keys.size>=16)throw new DOMException('Keys quota','QuotaExceededError')
        keys.set(id,await access.get(a).createMediaKeys())
        break
      case 'session':session(id,a,b);return
      case 'certificate':result=await keys.get(a).setServerCertificate(decode(b));break
      case 'policy':result=await keys.get(a).getStatusForPolicy(b);break
      case 'setKeys':await video.setMediaKeys(a?keys.get(a):null);break
      case 'generate':await sessions.get(a).generateRequest(b,decode(c));result=sessions.get(a)?.sessionId;break
      case 'license':await sessions.get(a).update(decode(b));break
      case 'close':await sessions.get(a)?.close();break
      case 'source':createSource(id);return
      case 'attach':
        if(current)dispose()
        objectURL=URL.createObjectURL(sources.get(id))
        current=id
        video.src=objectURL
        return
      case 'release':if(id===current)dispose();else sources.delete(id);return
      case 'buffer':add(id,a,b);return
      case 'removeBuffer':sources.get(a).removeSourceBuffer(buffers.get(id).buffer);buffers.delete(id);return
      case 'append':append(buffers.get(id),a,b);return
      case 'remove':buffers.get(id).buffer.remove(a,b);return
      case 'abort':{
        const entry=buffers.get(id)
        entry.parts=[]
        entry.length=0
        entry.buffer.abort()
        return
      }
      case 'change':buffers.get(id).buffer.changeType(a);return
      case 'option':
        if(['timestampOffset','mode','appendWindowStart','appendWindowEnd'].includes(a))
          buffers.get(id).buffer[a]=a==='mode'?b:Number(b)
        return
      case 'end':if(a)sources.get(id).endOfStream(a);else sources.get(id).endOfStream();return
      case 'duration':sources.get(id).duration=Number(a);return
      case 'live':sources.get(id).setLiveSeekableRange(a,b);return
      case 'clearLive':sources.get(id).clearLiveSeekableRange();return
      case 'play':
        if(current!==a||!visible)throw new DOMException('Inactive player','AbortError')
        wanted=true
        await video.play()
        break
      case 'pause':if(current===id){wanted=false;video.pause()}return
      case 'property':
        if(current!==id)return
        if(a==='muted'){muted=b;video.muted=silent||muted}
        else if(a==='currentTime'){
          if(!video.paused||Math.abs(video.currentTime-b)>0.000002)video.currentTime=b
        } else if(['volume','playbackRate','loop'].includes(a))video[a]=b
        return
      default:return
    }
    emit('resolve',id,result??null)
  } catch(e) {
    if(['buffer','append','remove','abort','option','change'].includes(op))emit('buffer',id,'error',[],'NaN',0,e.name)
    else error(id,e)
  }
}
Channel.emit('ready')
