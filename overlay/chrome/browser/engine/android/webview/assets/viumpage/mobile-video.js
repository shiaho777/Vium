(()=>{
  if(window!==top||location.origin!=='https://m.bilibili.com'||document.__viumMobileVideo)return
  document.__viumMobileVideo=true
  let button,box,frame,route,pending=false
  const source=()=>{
    const v=document.querySelector('.m-video-player video.gsl-video')
    if(v&&(!v.paused||v.controls))return
    let src=v&&(v.currentSrc||v.src)
    if(!src){
      const state=window.__INITIAL_STATE__?.video
      const id=location.pathname.split('/')[2]
      if(!state||![state.bvid,'av'+state.avid].includes(id)||
          Number(new URLSearchParams(location.search).get('p')||1)!==Number(state.p||1)||
          state.playUrlInfo?.length!==1)return
      src=state.playUrlInfo[0].url
    }
    try{
      const u=new URL(src)
      if(u.protocol==='https:'&&u.hostname.endsWith('.bilivideo.com')&&!u.port&&!u.username&&!u.password)
        return u.href
    }catch{}
  }
  function close(){
    if(frame){
      const v=frame.querySelector('video')
      if(v){v.pause();v.removeAttribute('src');v.load()}
      frame.remove()
      frame=null
    }
    button?.remove()
    box=button=null
  }
  function make(parent,tag,css,label){
    const el=document.createElement(tag)
    el.style.cssText=css
    if(label){
      el.type='button'
      el.setAttribute('aria-label',label)
    }
    parent.append(el)
    return el
  }
  function play(e){
    if(!e.isTrusted||frame||location.href!==route||!button?.contains(e.target))return
    const url=source()
    const card=box.closest('.natural-search-main-video,.m-video-player')
    if(!url||!card)return
    e.preventDefault()
    e.stopImmediatePropagation()
    button.hidden=true
    button.style.display='none'
    frame=document.createElement('div')
    frame.style.cssText='width:100%;height:56.25vw;display:block;background:black;overflow:hidden;position:relative;z-index:2'
    if(card===box){
      frame.style.cssText+=';position:absolute;inset:0;z-index:102'
      box.append(frame)
    }else card.before(frame)
    frame.onclick=evt=>evt.stopPropagation()
    const v=make(frame,'video','width:100%;height:100%;display:block;object-fit:contain;position:static')
    v.controls=true
    v.playsInline=true
    const x=make(frame,'button','position:absolute;right:6px;top:6px;width:36px;height:36px;z-index:1;background:rgba(0,0,0,.65);border:0;border-radius:50%;color:white;font:24px/36px sans-serif;padding:0','关闭视频')
    x.textContent='×'
    x.onclick=()=>{close();refresh()}
    v.src=url
    v.play().catch(()=>{})
  }
  function sync(){
    pending=false
    if(route!==location.href||box&&!box.isConnected||frame&&!frame.isConnected)close()
    route=location.href
    if(frame||!/^[/]video[/](BV[0-9a-z]+|av[0-9]+)[/]?$/i.test(location.pathname))return
    const small=document.querySelector('.natural-search-main-video .main-cover')
    const target=small?.getBoundingClientRect().width?small:document.querySelector('.m-video-player')
    if(!target?.getBoundingClientRect().width||!source()){
      if(button)close()
      return
    }
    if(box===target&&button?.isConnected)return
    close()
    box=target
    if(getComputedStyle(box).position==='static')box.style.position='relative'
    button=make(box,'button','display:flex;align-items:center;justify-content:center;background:transparent;border:0;margin:0;padding:0;position:absolute;'+(box===small?'inset:0;width:100%;height:100%;z-index:5':'width:72px;height:72px;top:50%;left:50%;transform:translate(-50%,-50%);z-index:101'),'播放视频')
    const circle=make(button,'span','display:flex;align-items:center;justify-content:center;background:rgba(0,0,0,.66);width:42px;height:42px;border-radius:50%')
    make(circle,'span','border:9px solid transparent;border-left:14px solid white;border-right:0;margin-left:4px')
  }
  function refresh(){
    if(pending)return
    pending=true
    setTimeout(sync,150)
  }
  window.addEventListener('click',play,true)
  new MutationObserver(refresh).observe(document,{childList:true,subtree:true,attributes:true,attributeFilter:['src']})
  window.addEventListener('pagehide',close)
  window.addEventListener('pageshow',refresh)
  window.addEventListener('popstate',refresh)
  refresh()
})()
