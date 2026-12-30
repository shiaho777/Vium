use std::sync::OnceLock;
use std::sync::atomic::{AtomicI32, Ordering};
use std::time::Duration;

pub static MEDIA: OnceLock<fn(i32,&str,&str)> = OnceLock::new();
static NEXT: AtomicI32 = AtomicI32::new(1);
static PLAYERS: LazyLock<Mutex<HashMap<i32, Weak<Mutex<Output>>>>> =
    LazyLock::new(Default::default);

pub struct Playback {
    pub id: i32,
    opened: bool,
    start: u64,
    bytes: VecDeque<u8>,
    size: Option<u64>,
    done: bool,
    pending: Option<u64>,
    waiting: bool,
    pub duration: f64,
    pub buffered: f64,
    pub position: f64,
    pub muted: bool,
    pub volume: f64,
    pub rate: f64,
}

impl Playback {
    pub fn new() -> Self {
        Self {
            id: NEXT.fetch_add(1, Ordering::Relaxed),
            opened: false,
            start: 0,
            bytes: VecDeque::new(),
            size: None,
            done: false,
            pending: None,
            waiting: false,
            duration: 0.0,
            buffered: 0.0,
            position: 0.0,
            muted: false,
            volume: 1.0,
            rate: 1.0,
        }
    }
    pub fn command(&self, name: &str, value: &str) {
        if self.opened && let Some(command) = MEDIA.get() {
            command(self.id, name, value);
        }
    }
    pub fn level(&self) {
        self.command("volume", &if self.muted { 0.0 } else { self.volume }.to_string());
    }
    pub fn write(&mut self, data: Vec<u8>) -> Result<(), PlayerError> {
        if self.waiting { return Ok(()) }
        if self.bytes.len().saturating_add(data.len()) > 4 * 1024 * 1024 {
            self.done = true;
            return Err(PlayerError::EnoughData);
        }
        self.bytes.extend(data);
        Ok(())
    }
    pub fn finish(&mut self) {
        self.done = true;
        if self.size.is_none() && !self.waiting {
            self.size = Some(self.start + self.bytes.len() as u64);
        }
    }
}

impl Drop for Playback {
    fn drop(&mut self) {
        PLAYERS.lock().unwrap().remove(&self.id);
        self.command("close", "");
    }
}

pub fn register(output: Output) -> Arc<Mutex<Output>> {
    let id = output.playback.id;
    let target = Arc::new(Mutex::new(output));
    PLAYERS.lock().unwrap().insert(id,Arc::downgrade(&target));
    target
}

fn player(id: i32) -> Option<Arc<Mutex<Output>>> {
    PLAYERS.lock().unwrap().get(&id)?.upgrade()
}

pub fn response(id: usize, offset: u64, length: Option<u64>, options: &str) {
    let Some(target) = player(id as i32) else {return};
    let mut out = target.lock().unwrap();
    let running = out.running;
    let p = &mut out.playback;
    p.start = offset;
    p.bytes.clear();
    p.size = length;
    p.done = false;
    p.waiting = false;
    if !p.opened {
        p.opened = true;
        p.command("open", options);
        p.level();
        p.command("rate", &p.rate.to_string());
        if running { p.command("play", ""); }
    }
}

pub fn next_range(id: usize) -> Option<u64> {
    player(id as i32)?.lock().unwrap().playback.pending.take()
}

pub fn read(id: i32, offset: u64, buffer: &mut [u8]) -> i32 {
    let Some(target) = player(id) else {return -2};
    let mut out = target.lock().unwrap();
    let p = &mut out.playback;
    if p.waiting {return 0}
    if p.size.is_some_and(|size|offset>=size) {return -1}
    let end = p.start + p.bytes.len() as u64;
    if offset >= p.start && offset < end {
        let skip = (offset - p.start) as usize;
        let n = buffer.len().min(p.bytes.len()-skip);
        let (left,right) = p.bytes.as_slices();
        let a = n.min(left.len().saturating_sub(skip));
        if a > 0 { buffer[..a].copy_from_slice(&left[skip..skip+a]); }
        if a < n {
            let k = skip.saturating_sub(left.len());
            buffer[a..n].copy_from_slice(&right[k..k+n-a]);
        }
        let drop_bytes = (skip+n).saturating_sub(128*1024);
        p.bytes.drain(..drop_bytes);
        p.start += drop_bytes as u64;
        return n as i32;
    }
    if p.done || offset < p.start || offset > end + 512*1024 {
        p.pending = Some(offset);
        p.waiting = true;
        let _ = out.callback.send(PlayerEvent::NeedData);
    }
    0
}

pub fn feedback(id: i32, kind: &str, ms: i64, w: u32, h: u32, audio: bool, buffered: i64, live: bool) {
    let Some(target) = player(id) else { return };
    let mut output = target.lock().unwrap();
    let time = Duration::from_millis(ms.max(0) as u64);
    if buffered >= 0 { output.playback.buffered = buffered as f64 / 1000.0; }
    if matches!(kind, "time" | "seek" | "pause") { output.playback.position = time.as_secs_f64(); }
    let event = match kind {
        "ready" => {
            output.playback.duration = time.as_secs_f64();
            let metadata = Metadata {
                width: w,
                height: h,
                is_live: live,
                is_seekable: !live,
                duration: (!live && ms >= 0).then_some(time),
                title: None,
                format: "Android".into(),
                audio_tracks: if audio { vec!["Audio".into()] } else { vec![] },
                video_tracks: if w > 0 { vec!["Video".into()] } else { vec![] },
            };
            let _ = output.callback.send(PlayerEvent::MetadataUpdated(metadata));
            PlayerEvent::StateChanged(PlaybackState::Paused)
        }
        "play" => PlayerEvent::StateChanged(PlaybackState::Playing),
        "pause" => PlayerEvent::StateChanged(PlaybackState::Paused),
        "seek" => PlayerEvent::SeekDone(time.as_secs_f64()),
        "time" => PlayerEvent::PositionChanged(time.as_secs_f64()),
        "end" => {
            output.running = false;
            PlayerEvent::EndOfStream
        }
        "error" => PlayerEvent::Error("Android media playback failed".into()),
        _ => return,
    };
    let _ = output.callback.send(event);
}

pub fn frame(id: i32, width: i32, height: i32, bytes: &[u8]) {
    let Some(target) = player(id) else { return };
    if let Some(frame) = video_frame(width, height, bytes) {
        let output = target.lock().unwrap();
        if let Some(renderer) = &output.renderer {
            renderer.lock().unwrap().render(frame);
            let _ = output.callback.send(PlayerEvent::VideoFrameUpdated);
        }
    }
}
