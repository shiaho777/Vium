import shutil
from pathlib import Path


def patch(root, target, metadata, script):
    for name in ['servo-media-dummy','servo-script-bindings']:
        package, = (p for p in metadata['packages'] if p['name']==name and p['version']=='0.9.0')
        shutil.copytree(Path(package['manifest_path']).parent, target/name, dirs_exist_ok=True)
    player=script/'dom/html/embedded_content/htmlmediaelement.rs'
    code=player.read_text()
    guard='} else if is_playing &&'
    if code.count(guard)!=1:
        raise ValueError('Unsupported Servo player state transition')
    code=code.replace('RangeHeader::bytes(offset.unwrap_or(0)..)', 'RangeHeader::bytes(offset.unwrap_or(0)..=offset.unwrap_or(0).saturating_add(1048575))')
    hook='        if let Err(e) = element\n            .player\n            .borrow()'
    index=code.index(hook,code.index('impl FetchResponseListener for HTMLMediaElementFetchListener'))
    code=code[:index]+(root/'response.rs').read_text()+code[index:]
    code=code.replace('PlayerEvent::NeedData => element.playback_need_data(),','''PlayerEvent::NeedData => {
                if let Some(offset) = crate::VIUM_RANGE.get().and_then(|range|range(player_id)) {
                    element.fetch_request(cx,Some(offset),None);
                } else {
                    element.playback_need_data();
                }
            },''')
    player.write_text(code.replace(guard,'} else if is_playing && !self.is_potentially_playing() &&'))
    bindings = target/'servo-script-bindings/webidls'
    interface = bindings/'Window.webidl'
    window = script/'dom/window/window.rs'
    before = '  undefined stop();'
    hook = 'impl WindowMethods<crate::DomTypeHolder> for Window {'
    if interface.read_text().count(before)!=1 or window.read_text().count(hook)!=1:
        raise ValueError('Unsupported Servo window interface')
    interface.write_text(interface.read_text().replace(before, before+'\n  boolean viumMediaCommand(DOMString packet);'))
    window.write_text(window.read_text().replace(hook, hook+"""
    fn ViumMediaCommand(&self, packet: DOMString) -> bool {
        let packet = packet.str();
        if packet.len() > 196608 || !self.is_top_level() || !self.Document().is_fully_active() {
            return false;
        }
        let url = self.get_url();
        matches!(url.scheme(), "http" | "https") &&
            crate::VIUM_PACKET.get().is_some_and(|send| send(url.as_str(), &packet))
    }
"""))
    track = bindings/'MediaStreamTrack.webidl'
    track.write_text(track.read_text().replace('    MediaStreamTrack clone();','''    MediaStreamTrack clone();
    readonly attribute DOMString readyState;
    readonly attribute boolean muted;
    undefined stop();'''))
    devices = bindings/'MediaDevices.webidl'
    devices.write_text(devices.read_text().replace('dom_webrtc_enabled','dom_permissions_enabled'))
    with (script/'lib.rs').open('a') as f:
        f.write("""
pub static VIUM_PACKET: std::sync::OnceLock<fn(&str,&str)->bool> = std::sync::OnceLock::new();
pub static VIUM_RESPONSE: std::sync::OnceLock<fn(usize,u64,Option<u64>,&str)> = std::sync::OnceLock::new();
pub static VIUM_RANGE: std::sync::OnceLock<fn(usize)->Option<u64>> = std::sync::OnceLock::new();
pub static VIUM_CAPTURE: std::sync::OnceLock<fn(u64,&str,bool,bool)> = std::sync::OnceLock::new();
pub static VIUM_STREAM: std::sync::OnceLock<fn(u64,servo_media::streams::MediaStreamType)->Option<servo_media::streams::registry::MediaStreamId>> = std::sync::OnceLock::new();
pub static VIUM_TRACK: std::sync::OnceLock<fn(servo_media::streams::registry::MediaStreamId,bool)->bool> = std::sync::OnceLock::new();
""")
    track=script/'dom/media/mediastreamtrack.rs'
    track.write_text(track.read_text().rstrip()[:-1]+"""
    fn ReadyState(&self)->DOMString {
        if self.Muted(){DOMString::from_static("ended")}else{DOMString::from_static("live")}
    }
    fn Muted(&self)->bool {
        !crate::VIUM_TRACK.get().is_some_and(|track|track(self.id,false))
    }
    fn Stop(&self) {
        if let Some(track)=crate::VIUM_TRACK.get(){track(self.id,true);}
    }
}
""")
    devices=script/'dom/media/mediadevices.rs'
    code=devices.read_text().replace('    eventtarget: EventTarget,','''    eventtarget: EventTarget,
    request_id: std::cell::Cell<u64>,
    audio: std::cell::Cell<bool>,
    video: std::cell::Cell<bool>,
    pending: script_bindings::cell::DomRefCell<Option<crate::dom::TracedPromise>>,''').replace('            eventtarget: EventTarget::new_inherited(),','''            eventtarget: EventTarget::new_inherited(),
            request_id: Default::default(),
            audio: Default::default(),
            video: Default::default(),
            pending: Default::default(),''')
    start=code.index('        let p = Promise::new_in_realm(cx);')
    end=code.index('\n    }',start)
    devices.write_text(code[:start]+'        self.request(cx,constraints)'+code[end:]+'\n'+(root/'devices.rs').read_text())
    thread=script/'event_loop/script_thread.rs'
    hook='let script = if let Some(request) = script.strip_prefix("vium:fill:")'
    thread.write_text(thread.read_text().replace(hook,'''let script = if let Some(reply)=script.strip_prefix("vium:capture:") {
            crate::dom::media::mediadevices::MediaDevices::complete(cx,&window,reply);
            String::from("void 0")
        } else if let Some(request)=script.strip_prefix("vium:fill:")'''))
    backend=target/'servo-media-dummy/lib.rs'
    code=backend.read_text().replace('_: GenericCallback<PlayerEvent>,','callback: GenericCallback<PlayerEvent>,').replace('_: Option<Arc<Mutex<dyn video::VideoFrameRenderer>>>','renderer: Option<Arc<Mutex<dyn video::VideoFrameRenderer>>>')
    code=code.replace('Mutex::new(DummyPlayer)','Mutex::new(DummyPlayer(viumentry::register(viumentry::Output::new(callback,renderer))))')
    code=code.replace('pub struct DummyPlayer;', 'pub struct DummyPlayer(#[ignore_malloc_size_of = "shared"] Arc<Mutex<viumentry::Output>>);')
    code=code.replace('fn set_stream(&self, _: &MediaStreamId, _: bool) -> Result<(), PlayerError> {','''fn set_stream(&self, id: &MediaStreamId, _: bool) -> Result<(), PlayerError> {
        viumentry::attach(*id,&self.0);''')
    code=code.replace('        SupportsMediaType::No','''        match _media_type.split(';').next().unwrap_or("").trim().to_ascii_lowercase().as_str() {
            "application/vnd.apple.mpegurl" | "application/x-mpegurl" | "application/dash+xml" |
            "audio/mp4" | "video/mp4" | "audio/mpeg" | "audio/wav" | "audio/aac" |
            "audio/webm" | "video/webm" | "audio/ogg" | "audio/flac" => SupportsMediaType::Maybe,
            _ => SupportsMediaType::No,
        }''')
    def method(name,args,body):
        nonlocal code
        start=code.index(f'    fn {name}(&self',code.index('impl Player for DummyPlayer {'))
        end=code.index('\n    }',start)
        mutable = 'mut ' if name in ('play','pause','stop','push_data','end_of_stream','set_mute','set_volume','set_playback_rate') else ''
        code=code[:start]+f'    fn {name}(&self{args}'+code[code.index(') -> ',start):code.index(' {',start)]+''' {
        let '''+mutable+'''out = self.0.lock().unwrap();
        '''+body+code[end:]
    for op in ['play','pause','stop']:
        method(op,'',f'out.running = {"true" if op=="play" else "false"}; out.playback.command("{op}",""); Ok(())')
    method('set_seekable',', _: bool','let _ = out.playback.id; Ok(())')
    code=code.replace('fn get_id(&self) -> usize {\n        0', 'fn get_id(&self) -> usize {\n        self.0.lock().unwrap().playback.id as usize')
    method('push_data',', data: Vec<u8>','out.playback.write(data)')
    method('end_of_stream','','out.playback.finish(); Ok(())')
    method('seek',', value: f64','out.playback.command("seek",&value.to_string()); Ok(())')
    method('set_mute',', value: bool','out.playback.muted=value; out.playback.level(); Ok(())')
    method('set_volume',', value: f64','out.playback.volume=value; out.playback.level(); Ok(())')
    method('set_playback_rate',', value: f64','out.playback.rate=value; out.playback.command("rate",&value.to_string()); Ok(())')
    for name,expr in [('muted','out.playback.muted'),('volume','out.playback.volume'),('playback_rate','out.playback.rate'),('paused','!out.running')]:
        method(name,'',expr)
    method('buffered','','let p=&out.playback; if p.buffered>p.position {vec![p.position..p.buffered]} else {vec![]}')
    method('seekable','','if out.playback.duration>0.0 {vec![0.0..out.playback.duration]} else {vec![]}')
    code=code.replace('Ok(Box::new(DummyStreamReader))','Ok(Box::new(viumentry::Reader(_id)))')
    output=(root/'streams.rs').read_text().rstrip()
    backend.write_text(code+'\n'+output[:-1]+(root/'playback.rs').read_text()+'\n}\n')
