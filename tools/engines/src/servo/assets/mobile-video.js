;(()=>{
  'use strict'
  if(window!==top || location.origin!=='https://m.bilibili.com')return
  let player, card, button, route, pending=false
  function available(){
    const video=document.querySelector('.m-video-player video.gsl-video')
    if(!video || !video.paused || video.controls)return
    try{
      const url=new URL(video.currentSrc||video.src)
      if(url.protocol==='https:' && url.hostname.endsWith('.bilivideo.com') && !url.username && !url.password)
        return url.href
    }catch{}
  }
  function close(){
    if(player){
      const video=player.querySelector('video')
      video.pause()
      video.removeAttribute('src')
      video.load()
      player.remove()
      player=null
    }
    button?.remove()
    button=card=null
  }
  function show(){
    pending=false
    const next=location.pathname+location.search
    if(route!==next || card&&!card.isConnected || player&&!player.isConnected)close()
    route=next
    if(player || !/^\/video\/(?:BV[0-9a-z]+|av\d+)\/?$/i.test(location.pathname))return
    const compact=document.querySelector('.natural-search-main-video .main-cover')
    const box=compact?.getBoundingClientRect().width?compact:document.querySelector('.m-video-player')
    if(!box || !box.getBoundingClientRect().width)return
    if(!available()){
      if(button)close()
      return
    }
    if(card===box&&button?.isConnected)return
    button?.remove()
    card=box
    button=document.createElement('button')
    button.type='button'
    button.setAttribute('aria-label','播放视频')
    button.style.cssText='position:absolute;inset:0;z-index:5;background:transparent;border:0;padding:0;margin:0;display:flex;align-items:center;justify-content:center;width:100%;height:100%'
    if(box!==compact)button.style.cssText+=';inset:50% auto auto 50%;transform:translate(-50%,-50%);width:72px;height:72px;z-index:100'
    button.innerHTML='<span style="display:flex;align-items:center;justify-content:center;border-radius:50%;height:42px;width:42px;background:rgba(0,0,0,.63)"><span style="border:9px solid transparent;border-left:14px solid white;border-right:0;margin-left:4px"></span></span>'
    if(getComputedStyle(card).position==='static')card.style.position='relative'
    card.append(button)
  }
  function refresh(){
    if(pending)return
    pending=true
    setTimeout(show,180)
  }
  function playInPage(container,url){
    const frame=document.createElement('div')
    player=frame
    frame.style.cssText='display:block;width:100%;height:56.25vw;background:black;position:relative;z-index:2;overflow:hidden;color:white;direction:ltr;font:14px sans-serif'
    const add=(parent,tag,style)=>{
      const el=document.createElement(tag)
      el.style.cssText=style
      parent.append(el)
      return el
    }
    const video=add(frame,'video','display:block;width:100%;height:100%;object-fit:contain;background:black')
    video.playsInline=true
    const controls=add(frame,'div','position:absolute;inset:0;z-index:1;color:white;background:linear-gradient(transparent 52%,rgba(0,0,0,.76));transition:opacity .18s')
    const icons={
      play:'M8 5v14l11-7z',
      pause:'M6 5h4v14H6z M14 5h4v14h-4z',
      close:'M6 4.6 12 10.6 18 4.6 19.4 6 13.4 12 19.4 18 18 19.4 12 13.4 6 19.4 4.6 18 10.6 12 4.6 6z',
      full:'M4 4h6v2H6v4H4z M14 4h6v6h-2V6h-4z M4 14h2v4h4v2H4z M18 14h2v6h-6v-2h4z',
      exit:'M4 8h4V4h2v6H4z M14 4h2v4h4v2h-6z M4 14h6v6H8v-4H4z M14 14h6v2h-4v4h-2z',
      sound:'M3 9h4l5-4v14l-5-4H3z M15 8a5 5 0 0 1 0 8z M17 4a9 9 0 0 1 0 16l-1-2a7 7 0 0 0 0-12z',
      mute:'M3 9h4l5-4v14l-5-4H3z M15 8l3 3 3-3 1 1-3 3 3 3-1 1-3-3-3 3-1-1 3-3-3-3z'
    }
    const icon=(el,key,label)=>{
      if(el.getAttribute('aria-label')===label)return
      el.setAttribute('aria-label',label)
      el.innerHTML='<svg width="24" height="24" viewBox="0 0 24 24" aria-hidden="true"><path fill="#fff" d="'+icons[key]+'"/></svg>'
    }
    function control(style,key,label,action){
      const el=add(controls,'button','display:flex;position:absolute;align-items:center;justify-content:center;width:44px;height:44px;border-radius:50%;color:white;background:transparent;border:0;margin:0;padding:0;'+style)
      el.type='button'
      icon(el,key,label)
      el.onclick=event=>{event.stopPropagation();action()}
      return el
    }
    const clock=t=>{
      t=Math.max(0,Math.floor(t))
      const h=Math.floor(t/3600),m=Math.floor(t/60)%60,s=t%60
      return (h?h+':':'')+String(m).padStart(h?2:1,'0')+':'+String(s).padStart(2,'0')
    }
    let timer, dragTimer, position, lastTouch=0
    function hide(){
      if(!video.paused&&position===undefined&&!video.ended){
        controls.style.opacity='0'
        controls.style.pointerEvents='none'
      }
    }
    function showControls(){
      clearTimeout(timer)
      controls.style.opacity='1'
      controls.style.pointerEvents='auto'
      if(!video.paused)timer=setTimeout(hide,3200)
    }
    function toggle(){
      if(video.paused || video.ended)video.play().catch(showControls)
      else video.pause()
      showControls()
    }
    const main=control('top:50%;left:50%;transform:translate(-50%,-50%);background:rgba(0,0,0,.64);width:54px;height:54px','play','播放',toggle)
    const sound=control('bottom:20px;right:48px','sound','静音',()=>{video.muted=!video.muted;showControls()})
    const full=control('bottom:20px;right:4px','full','全屏',()=>{
      if(document.fullscreenElement===frame)document.exitFullscreen().catch(showControls)
      else frame.requestFullscreen().catch(showControls)
      showControls()
    })
    control('right:5px;top:4px;background:rgba(0,0,0,.54)','close','关闭视频',()=>{
      if(document.fullscreenElement===frame)document.exitFullscreen().catch(()=>{})
      close()
      refresh()
    })
    const time=add(controls,'span','position:absolute;left:16px;bottom:34px;font:14px/18px sans-serif;color:white;white-space:nowrap;pointer-events:none')
    time.textContent='正在加载…'
    const slider=add(controls,'div','position:absolute;bottom:0;left:34px;right:34px;height:36px;touch-action:none;user-select:none')
    slider.setAttribute('role','slider')
    slider.setAttribute('aria-label','播放进度')
    slider.tabIndex=0
    const track=add(slider,'div','height:4px;border-radius:2px;background:rgba(255,255,255,.44);position:absolute;top:13px;left:0;right:0')
    const fill=add(track,'div','height:100%;position:relative;background:white;border-radius:2px;width:0')
    add(fill,'div','position:absolute;width:12px;height:12px;background:white;border-radius:50%;right:-6px;top:-4px')
    function draw(t){
      const duration=video.duration
      if(!Number.isFinite(duration)||duration<=0)return
      const label=clock(t)+' / '+clock(duration)
      if(time.textContent!==label)time.textContent=label
      slider.setAttribute('aria-valuenow',Math.round(t*100/duration))
      slider.setAttribute('aria-valuetext',label)
      fill.style.width=Math.min(100,t*100/duration)+'%'
    }
    function commit(){
      clearTimeout(dragTimer)
      if(position===undefined || player!==frame)return
      video.currentTime=position
      position=undefined
      showControls()
    }
    function seek(event){
      event.stopPropagation()
      if(event.cancelable)event.preventDefault()
      if(!Number.isFinite(video.duration)||!video.duration)return
      if(event.type==='click' && lastTouch && performance.now()-lastTouch<550)return
      const point=event.changedTouches?.[0]||event
      const rect=track.getBoundingClientRect()
      if(event.type!=='click')lastTouch=performance.now()
      if(Number.isFinite(point.clientX)&&rect.width>0){
        position=video.duration*Math.min(1,Math.max(0,(point.clientX-rect.left)/rect.width))
        draw(position)
      }
      clearTimeout(dragTimer)
      if(event.type==='click'||event.type==='touchend')commit()
      else dragTimer=setTimeout(commit,550)
      showControls()
    }
    for(const name of ['touchstart','touchmove','touchend','click'])
      slider.addEventListener(name,seek,{passive:false})
    slider.addEventListener('touchcancel',commit)
    slider.onkeydown=event=>{
      if(['ArrowLeft','ArrowRight'].includes(event.key)&&Number.isFinite(video.duration)){
        event.preventDefault()
        video.currentTime=Math.max(0,Math.min(video.duration,video.currentTime+(event.key==='ArrowRight'?5:-5)))
        showControls()
      }
    }
    video.onclick=showControls
    controls.onclick=()=>video.paused?toggle():hide()
    controls.onfocusin=showControls
    video.ontimeupdate=()=>{if(position===undefined)draw(video.currentTime)}
    video.onloadedmetadata=video.ontimeupdate
    video.onplay=()=>{icon(main,'pause','暂停');showControls()}
    video.onpause=video.onended=()=>{icon(main,'play','播放');showControls()}
    video.onvolumechange=()=>video.muted?icon(sound,'mute','取消静音'):icon(sound,'sound','静音')
    frame.addEventListener('fullscreenchange',()=>{
      const big=document.fullscreenElement===frame
      frame.style.height=big?'100vh':'56.25vw'
      controls.style.bottom=big?'32px':'0'
      icon(full,big?'exit':'full',big?'退出全屏':'全屏')
      showControls()
    })
    video.onerror=()=>{
      if(frame!==player)return
      time.textContent='视频加载失败'
      showControls()
    }
    frame.addEventListener('click',event=>event.stopPropagation())
    button.style.display='none'
    if(container===card){
      frame.style.position='absolute'
      frame.style.inset='0'
      frame.style.zIndex='101'
      card.append(frame)
    }else container.before(frame)
    video.src=url
    video.play().catch(showControls)
  }
  window.addEventListener('click',event=>{
    if(!button || !button.contains(event.target) || !event.isTrusted || player || route!==location.pathname+location.search)return
    const url=available()
    const container=card.closest('.natural-search-main-video, .m-video-player')
    if(!url || !container)return
    event.preventDefault()
    event.stopImmediatePropagation()
    playInPage(container,url)
  },true)
  new MutationObserver(refresh).observe(document,{childList:true,subtree:true,attributes:true,attributeFilter:['src']})
  window.addEventListener('popstate',refresh)
  window.addEventListener('pageshow',refresh)
  window.addEventListener('pagehide',close)
  refresh()
})()
