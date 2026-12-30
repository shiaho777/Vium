(()=>{
  'use strict'
  if(window!==top || !/^https?:$/.test(location.protocol) || globalThis.__viumMediaReply)return
  const send=window.viumMediaCommand.bind(window)
  const token=Array.from(crypto.getRandomValues(new Uint32Array(4))).join('')
  const requests=new Map(), objects=new Map(), attached=new WeakMap(), urls=new Map()
  const native=HTMLMediaElement.prototype, out=[]
  let serial=0, queued=0, timer=0, lastRect='', focused
  const fail=name=>new DOMException(name,name)
  const signal=(target,type,properties={})=>{
    const event=Object.assign(new Event(type),properties)
    target.dispatchEvent(event)
    if(typeof target['on'+type]==='function' && !(target instanceof HTMLMediaElement))
      target['on'+type].call(target,event)
  }
  const flush=()=>{
    timer=0
    let count=0
    while(out.length&&count++<6){
      if(!send(out[0]))break
      queued-=out.shift().length
    }
    if(out.length)timer=setTimeout(flush,25)
  }
  function post(...args) {
    const data=JSON.stringify([token,...args])
    if(data.length>190000||queued+data.length>48*1024*1024)throw fail('QuotaExceededError')
    out.push(data)
    queued+=data.length
    if(!timer)timer=setTimeout(flush,0)
  }
  const request=(op,...args)=>{
    const id=++serial
    const promise=new Promise((resolve,reject)=>{
      post(op,id,...args)
      const timeout=setTimeout(()=>{requests.delete(id);reject(fail('TimeoutError'))},45000)
      requests.set(id,{resolve,reject,timeout})
    })
    return {id,promise}
  }
  const call=(...args)=>request(...args).promise
  const register=item=>{objects.set(++serial,item);return serial}
  const bytes=value=>{
    if(ArrayBuffer.isView(value))return new Uint8Array(value.buffer,value.byteOffset,value.byteLength)
    if(value instanceof ArrayBuffer)return new Uint8Array(value)
    throw new TypeError('BufferSource required')
  }
  const encode=value=>{
    const data=bytes(value)
    let text=''
    for(let i=0;i<data.length;i+=8192)text+=String.fromCharCode(...data.subarray(i,i+8192))
    return btoa(text)
  }
  const decode=s=>Uint8Array.from(atob(s),c=>c.charCodeAt(0)).buffer
  const ranges=items=>{
    const at=i=>{if(!items[i])throw fail('IndexSizeError');return items[i]}
    return {length:items.length,start:i=>at(i)[0],end:i=>at(i)[1]}
  }
  class SourceBufferList extends EventTarget {
    constructor(){super();this.length=0}
    *[Symbol.iterator](){for(let i=0;i<this.length;i++)yield this[i]}
    add(buffer){this[this.length++]=buffer;queueMicrotask(()=>signal(this,'addsourcebuffer'))}
    drop(buffer){
      const i=Array.prototype.indexOf.call(this,buffer)
      if(i<0)throw fail('NotFoundError')
      Array.prototype.splice.call(this,i,1)
      queueMicrotask(()=>signal(this,'removesourcebuffer'))
    }
  }
  const supported=type=>{
    const [mime,params='']=String(type).toLowerCase().split(';',2)
    if(!/^(audio|video)\/(mp4|webm)$/.test(mime.trim()))return false
    const codecs=/codecs\s*=\s*"?([^";]+)/.exec(params)
    return !codecs||codecs[1].split(',').every(c=>/^(avc1|avc3|mp4a|vp8|vp9|vp09|av01|opus|vorbis)(\.|$)/.test(c.trim()))
  }
  class SourceBuffer extends EventTarget {
    constructor(source,type){
      super()
      this.source=source
      this.id=register(this)
      this.buffered=ranges([])
      this.updating=false
      this.options={mode:'segments',timestampOffset:0,appendWindowStart:0,appendWindowEnd:Infinity}
      post('buffer',this.id,source.id,type)
    }
    check(){
      if(!this.source||this.updating||this.source.readyState==='closed')throw fail('InvalidStateError')
    }
    begin(){
      this.check()
      this.updating=true
      queueMicrotask(()=>signal(this,'updatestart'))
    }
    appendBuffer(value){
      const data=bytes(value)
      if(data.length>32*1024*1024||queued+data.length*1.34>47*1024*1024)throw fail('QuotaExceededError')
      this.begin()
      for(let i=0;i<data.length;i+=98304)
        post('append',this.id,encode(data.subarray(i,i+98304)),i+98304>=data.length)
      if(!data.length)post('append',this.id,'',true)
    }
    remove(start,end){this.begin();post('remove',this.id,start,end)}
    abort(){
      if(this.source?.readyState!=='open')throw fail('InvalidStateError')
      post('abort',this.id)
      this.updating=false
      this.options.appendWindowStart=0
      this.options.appendWindowEnd=Infinity
    }
    changeType(type){
      this.check()
      if(!supported(type))throw fail('NotSupportedError')
      post('change',this.id,type)
    }
  }
  for(const key of ['timestampOffset','mode','appendWindowStart','appendWindowEnd'])
    Object.defineProperty(SourceBuffer.prototype,key,{
      get(){return this.options[key]},
      set(v){this.check();this.options[key]=v;post('option',this.id,key,String(v))}
    })
  class MediaSource extends EventTarget {
    static isTypeSupported(type){return supported(type)}
    static get canConstructInDedicatedWorker(){return false}
    constructor(){
      super()
      this.id=register(this)
      this.readyState='closed'
      this.sourceBuffers=new SourceBufferList()
      this.activeSourceBuffers=new SourceBufferList()
      this.length=NaN
      post('source',this.id)
    }
    get duration(){return this.length}
    set duration(t){
      this.check()
      if(isNaN(t)||t<0)throw new TypeError()
      this.length=Number(t)
      post('duration',this.id,String(t))
    }
    check(){
      if(this.readyState!=='open'||Array.from(this.sourceBuffers).some(b=>b.updating))throw fail('InvalidStateError')
    }
    addSourceBuffer(type){
      if(this.readyState!=='open')throw fail('InvalidStateError')
      if(!supported(type))throw fail('NotSupportedError')
      const buffer=new SourceBuffer(this,type)
      this.sourceBuffers.add(buffer)
      this.activeSourceBuffers.add(buffer)
      return buffer
    }
    removeSourceBuffer(buffer){
      this.sourceBuffers.drop(buffer)
      this.activeSourceBuffers.drop(buffer)
      buffer.source=null
      objects.delete(buffer.id)
      post('removeBuffer',buffer.id,this.id)
    }
    endOfStream(reason){this.check();post('end',this.id,reason)}
    setLiveSeekableRange(a,b){post('live',this.id,a,b)}
    clearLiveSeekableRange(){post('clearLive',this.id)}
  }
  const originalURL=URL.createObjectURL, revoke=URL.revokeObjectURL
  URL.createObjectURL=function(item){
    if(!(item instanceof MediaSource))return originalURL.call(URL,item)
    const url='blob:'+location.origin+'/'+token+'-'+item.id
    urls.set(url,item)
    return url
  }
  URL.revokeObjectURL=function(url){if(!urls.delete(String(url)))return revoke.call(URL,url)}
  let layoutTimer
  const synchronize=()=>{
    const el=focused
    if(!el)return
    const rect=el.getBoundingClientRect()
    const next=[Math.round(rect.x),Math.round(rect.y),Math.round(rect.width),Math.round(rect.height),innerWidth]
    if(!el.isConnected||getComputedStyle(el).visibility==='hidden'||!rect.width||!rect.height)next.splice(0,4,-4,-4,1,1)
    if(lastRect!==String(next)){lastRect=String(next);post('rect',...next)}
    layoutTimer=setTimeout(synchronize,120)
  }
  function detach(el) {
    const old=attached.get(el)
    if(!old)return
    post('release',old.id)
    old.element=null
    attached.delete(el)
    if(el===focused){focused=null;clearTimeout(layoutTimer)}
  }
  function attach(el,source,url) {
    if(attached.get(el)===source)return
    if(focused)detach(focused)
    source.element=el
    source.url=url
    source.state={currentTime:0,duration:NaN,videoWidth:0,videoHeight:0,readyState:0,networkState:2,
      paused:true,ended:false,seeking:false,buffered:ranges([]),seekable:ranges([]),error:null,frames:0}
    attached.set(el,source)
    post('attach',source.id)
    for(const prop of ['muted','volume','playbackRate','loop'])post('property',source.id,prop,el[prop])
    lastRect=''
    focused=el
    synchronize()
  }
  function wrap(target,name,read,write) {
    const desc=Object.getOwnPropertyDescriptor(target,name)
    if(!desc?.configurable)return
    const props={configurable:true,enumerable:desc.enumerable,get:read(desc.get)}
    if(desc.set)props.set=write?write(desc.set):desc.set
    Object.defineProperty(target,name,props)
  }
  wrap(native,'src',get=>function(){return attached.get(this)?.url??get.call(this)},set=>function(value){
    const source=urls.get(String(value))
    if(source)return attach(this,source,String(value))
    detach(this)
    set.call(this,value)
  })
  wrap(native,'currentSrc',get=>function(){return attached.get(this)?.url??get.call(this)})
  const setAttr=Element.prototype.setAttribute, removeAttr=Element.prototype.removeAttribute
  native.setAttribute=function(key,value){
    if(String(key).toLowerCase()==='src'){this.src=String(value);return}
    setAttr.call(this,key,value)
  }
  native.removeAttribute=function(key){
    if(String(key).toLowerCase()==='src')detach(this)
    removeAttr.call(this,key)
  }
  for(const key of ['currentTime','duration','videoWidth','videoHeight','readyState','networkState','paused',
                     'ended','seeking','buffered','seekable','error']){
    wrap(key.startsWith('video')?HTMLVideoElement.prototype:native,key,get=>function(){
      const source=attached.get(this)
      return source?source.state[key]:get.call(this)
    },set=>function(value){
      const source=attached.get(this)
      if(!source)return set.call(this,value)
      if(!Number.isFinite(Number(value)))throw new TypeError()
      source.state[key]=Number(value)
      post('property',source.id,key,Number(value))
    })
  }
  const originalSettings=Object.getOwnPropertyDescriptors(native)
  for(const key of ['volume','muted','playbackRate','loop'])wrap(native,key,get=>get,set=>function(value){
    set.call(this,value)
    const source=attached.get(this)
    if(source)post('property',source.id,key,this[key])
  })
  const play=native.play, pause=native.pause, load=native.load, quality=HTMLVideoElement.prototype.getVideoPlaybackQuality
  native.play=function(){
    const source=attached.get(this)
    return source?call('play',source.id):play.call(this)
  }
  native.pause=function(){
    const source=attached.get(this)
    if(!source)return pause.call(this)
    post('pause',source.id)
  }
  native.load=function(){if(!attached.has(this))return load.call(this)}
  HTMLVideoElement.prototype.getVideoPlaybackQuality=function(){
    const source=attached.get(this)
    if(!source&&quality)return quality.call(this)
    if(!source)return {creationTime:performance.now(),totalVideoFrames:0,droppedVideoFrames:0,corruptedVideoFrames:0}
    return {creationTime:performance.now(),totalVideoFrames:source.state.frames,droppedVideoFrames:source.state.dropped||0,corruptedVideoFrames:0}
  }
  const assigned=new WeakMap()
  class MediaKeyStatusMap {
    constructor(){this.entriesByKey=new Map()}
    get size(){return this.entriesByKey.size}
    get(key){return this.entriesByKey.get(encode(key))}
    has(key){return this.entriesByKey.has(encode(key))}
    *entries(){for(const [k,v] of this.entriesByKey)yield [decode(k),v]}
    *keys(){for(const [k] of this)yield k}
    values(){return this.entriesByKey.values()}
    forEach(fn,self){for(const [k,v] of this)fn.call(self,v,k,this)}
    [Symbol.iterator](){return this.entries()}
  }
  class MediaKeySession extends EventTarget {
    constructor(id,type){
      super()
      this.id=register(this)
      this.sessionId=''
      this.expiration=NaN
      this.keyStatuses=new MediaKeyStatusMap()
      this.closed=new Promise(done=>{this.done=done})
      post('session',this.id,id,type)
    }
    async generateRequest(type,data){this.sessionId=await call('generate',this.id,type,encode(data))||this.sessionId}
    async update(data){await call('license',this.id,encode(data))}
    async close(){await call('close',this.id)}
    async load(){throw fail('NotSupportedError')}
    async remove(){throw fail('InvalidAccessError')}
  }
  class MediaKeys {
    constructor(id){this.id=id}
    createSession(type='temporary'){
      if(type!=='temporary')throw fail('NotSupportedError')
      return new MediaKeySession(this.id,type)
    }
    setServerCertificate(data){return call('certificate',this.id,encode(data))}
    getStatusForPolicy(policy){return call('policy',this.id,policy)}
  }
  class MediaKeySystemAccess {
    constructor(key,id,config){this.keySystem=key;this.id=id;this.config=config}
    getConfiguration(){return JSON.parse(JSON.stringify(this.config))}
    async createMediaKeys(){
      const req=request('keys',this.id)
      await req.promise
      return new MediaKeys(req.id)
    }
  }
  if(isSecureContext&&location.protocol==='https:'){
    Navigator.prototype.requestMediaKeySystemAccess=async function(key,configs){
      if(!key||!configs?.length)throw new TypeError()
      if(!['org.w3.clearkey','com.widevine.alpha'].includes(key))throw fail('NotSupportedError')
      const options=configs.filter(c=>!c.sessionTypes||c.sessionTypes.every(t=>t==='temporary'))
      if(!options.length)throw fail('NotSupportedError')
      const req=request('access',key,options)
      return new MediaKeySystemAccess(key,req.id,await req.promise)
    }
    Object.defineProperty(native,'mediaKeys',{configurable:true,get(){return assigned.get(this)||null}})
    native.setMediaKeys=async function(keys){
      if(keys!==null&&!(keys instanceof MediaKeys))throw new TypeError()
      await call('setKeys',keys?.id||0)
      assigned.set(this,keys)
    }
    for(const name of ['encrypted','waitingforkey']){
      const listeners=new WeakMap()
      Object.defineProperty(native,'on'+name,{get(){return listeners.get(this)||null},set(fn){
        if(listeners.has(this))this.removeEventListener(name,listeners.get(this))
        listeners.delete(this)
        if(typeof fn==='function'){listeners.set(this,fn);this.addEventListener(name,fn)}
      }})
    }
    Object.assign(globalThis,{MediaKeys,MediaKeySession,MediaKeySystemAccess,MediaKeyStatusMap})
  }
  function receive(key,json){
    if(key!==token)return
    const [op,id,a,b,c,d,e,f,g,h,i,j,k,l,m,n]=JSON.parse(json)
    const item=objects.get(id)
    if(op==='resolve'||op==='reject'){
      const entry=requests.get(id)
      if(!entry)return
      requests.delete(id)
      clearTimeout(entry.timeout)
      if(op==='resolve')entry.resolve(a)
      else entry.reject(fail(a))
      return
    }
    if(op==='gone'){
      for(const req of requests.values()){clearTimeout(req.timeout);req.reject(fail('AbortError'))}
      requests.clear()
      if(focused)signal(focused,'error')
      return
    }
    if(!item)return
    switch(op) {
      case 'source':
        item.readyState=b
        item.length=Number(c)
        signal(item,a)
        if(b==='closed'){
          for(const buffer of item.sourceBuffers)objects.delete(buffer.id)
          objects.delete(id)
        }
        break
      case 'buffer':
        item.buffered=ranges(b)
        if(item.source)item.source.length=Number(c)
        item.options.timestampOffset=d
        if(a!=='update'||e)item.updating=false
        signal(item,a)
        if(e)signal(item,'updateend')
        break
      case 'settings':
        if(item.element)for(const [name,value] of Object.entries({muted:a,volume:b,playbackRate:c})){
          if(item.element[name]!==value)originalSettings[name]?.set?.call(item.element,value)
        }
        break
      case 'video':
        if(!item.element)break
        Object.assign(item.state,{currentTime:b,duration:Number(c),videoWidth:d,videoHeight:e,readyState:f,
          paused:g,seeking:h,ended:i,buffered:ranges(j),seekable:ranges(k),error:l?{code:l}:null,frames:m,dropped:n})
        signal(item.element,a)
        break
      case 'encrypted':if(item.element)signal(item.element,'encrypted',{initDataType:a,initData:decode(b)});break
      case 'message':item.sessionId=c;signal(item,'message',{messageType:a,message:decode(b)});break
      case 'statuses':
        item.sessionId=a
        item.expiration=Number(b)
        item.keyStatuses.entriesByKey=new Map(c)
        signal(item,'keystatuseschange')
        break
      case 'closed':item.done();objects.delete(id);break
    }
  }
  Object.defineProperty(globalThis,'__viumMediaReply',{value:receive})
  Object.assign(globalThis,{MediaSource,SourceBuffer,SourceBufferList})
})()
