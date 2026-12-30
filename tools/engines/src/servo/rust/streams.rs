pub mod viumentry {
    use super::*;
    use servo_media_player::{PlaybackState, metadata::Metadata};
    use std::collections::{HashMap, VecDeque};
    use std::sync::{LazyLock, Weak};
    use std::time::Instant;

    pub struct Output {
        pub playback: Playback,
        pub(super) callback: GenericCallback<PlayerEvent>,
        renderer: Option<Arc<Mutex<dyn video::VideoFrameRenderer>>>,
        pub running: bool,
        started: Option<Instant>,
    }
    impl Output {
        pub fn new(
            callback: GenericCallback<PlayerEvent>,
            renderer: Option<Arc<Mutex<dyn video::VideoFrameRenderer>>>,
        ) -> Self {
            Self {
                callback,
                renderer,
                running: false,
                started: None,
                playback: Playback::new(),
            }
        }
        fn update(&mut self, frame: &video::VideoFrame) {
            let Some(renderer) = &self.renderer else {
                return;
            };
            let now = Instant::now();
            if self.started.is_none() {
                self.started = Some(now);
                let metadata = Metadata {
                    width: frame.get_width() as u32,
                    height: frame.get_height() as u32,
                    is_live: true,
                    is_seekable: false,
                    duration: None,
                    title: None,
                    format: "video/raw".into(),
                    audio_tracks: vec![],
                    video_tracks: vec!["Camera".into()],
                };
                let _ = self.callback.send(PlayerEvent::MetadataUpdated(metadata));
                let _ = self
                    .callback
                    .send(PlayerEvent::StateChanged(PlaybackState::Playing));
            } else if !self.running {
                return;
            }
            renderer.lock().unwrap().render(frame.clone());
            let _ = self.callback.send(PlayerEvent::VideoFrameUpdated);
            let _ = self.callback.send(PlayerEvent::PositionChanged(
                now.duration_since(self.started.unwrap()).as_secs_f64(),
            ));
        }
    }

    struct Source(MediaStreamType);
    impl MediaStream for Source {
        fn as_any(&self) -> &dyn Any {
            self
        }
        fn as_mut_any(&mut self) -> &mut dyn Any {
            self
        }
        fn set_id(&mut self, _: MediaStreamId) {}
        fn ty(&self) -> MediaStreamType {
            self.0
        }
    }

    #[derive(MallocSizeOf)]
    struct Pixels(#[conditional_malloc_size_of] Arc<Vec<u8>>);
    impl video::Buffer for Pixels {
        fn to_vec(&self) -> Option<video::VideoFrameData> {
            Some(video::VideoFrameData::Raw(self.0.clone()))
        }
    }

    struct Input {
        request: u64,
        kind: MediaStreamType,
        outputs: Vec<Weak<Mutex<Output>>>,
        samples: VecDeque<f32>,
        updated: Instant,
    }
    static INPUTS: LazyLock<Mutex<HashMap<MediaStreamId, Input>>> = LazyLock::new(Default::default);

    pub fn open(request: u64, kind: MediaStreamType) -> Option<MediaStreamId> {
        let mut map = INPUTS.lock().unwrap();
        if map.len() >= 2 {
            return None;
        }
        let id = register_stream(Arc::new(Mutex::new(Source(kind))));
        map.insert(
            id,
            Input {
                request,
                kind,
                outputs: vec![],
                samples: VecDeque::new(),
                updated: Instant::now(),
            },
        );
        Some(id)
    }
    pub fn attach(id: MediaStreamId, sink: &Arc<Mutex<Output>>) {
        if let Some(input) = INPUTS.lock().unwrap().get_mut(&id) {
            input.outputs.push(Arc::downgrade(sink));
        }
    }
    pub fn close(id: MediaStreamId) -> Option<(u64, bool)> {
        let input = INPUTS.lock().unwrap().remove(&id)?;
        unregister_stream(&id);
        Some((input.request, input.kind == MediaStreamType::Video))
    }
    pub fn reset() {
        for id in INPUTS.lock().unwrap().drain().map(|(k, _)| k) {
            unregister_stream(&id);
        }
    }
    pub fn live(id: MediaStreamId) -> bool {
        INPUTS
            .lock()
            .unwrap()
            .get(&id)
            .is_some_and(|i| i.updated.elapsed().as_secs() < 3)
    }
    pub fn deliver(request: u64, width: i32, height: i32, bytes: &[u8]) {
        let kind = if width > 0 {
            MediaStreamType::Video
        } else {
            MediaStreamType::Audio
        };
        let targets = {
            let mut map = INPUTS.lock().unwrap();
            let Some(input) = map
                .values_mut()
                .find(|i| i.request == request && i.kind == kind)
            else {
                return;
            };
            input.updated = Instant::now();
            if width == 0 {
                for pair in bytes.chunks_exact(2) {
                    input
                        .samples
                        .push_back(i16::from_le_bytes([pair[0], pair[1]]) as f32 / 32768.);
                }
                while input.samples.len() > 4800 {
                    input.samples.pop_front();
                }
                return;
            }
            input.outputs.retain(|v| v.strong_count() > 0);
            input.outputs.clone()
        };
        if targets.is_empty() {
            return;
        }
        if let Some(frame) = video_frame(width, height, bytes) {
            for target in targets.iter().filter_map(Weak::upgrade) {
                target.lock().unwrap().update(&frame);
            }
        }
    }
    fn video_frame(width: i32, height: i32, bytes: &[u8]) -> Option<video::VideoFrame> {
        if width < 2
            || height < 2
            || width % 2 != 0
            || height % 2 != 0
            || width > 1920
            || height > 1920
        {
            return None;
        }
        let w = width as usize;
        let n = w * height as usize;
        if bytes.len() < n + n / 2 {
            return None;
        }
        let mut rgb = vec![255; n * 4];
        for i in 0..n {
            let y = (bytes[i] as i32 - 16).max(0) * 298 + 128;
            let uv = n + (i / w / 2) * w + ((i % w) & !1);
            let v = bytes[uv] as i32 - 128;
            let u = bytes[uv + 1] as i32 - 128;
            rgb[i * 4] = ((y + 516 * u) >> 8).clamp(0, 255) as u8;
            rgb[i * 4 + 1] = ((y - 100 * u - 208 * v) >> 8).clamp(0, 255) as u8;
            rgb[i * 4 + 2] = ((y + 409 * v) >> 8).clamp(0, 255) as u8;
        }
        video::VideoFrame::new(width, height, Arc::new(Pixels(Arc::new(rgb))))
    }
    pub struct Reader(pub MediaStreamId);
    impl AudioStreamReader for Reader {
        fn pull(&self) -> Block {
            let mut block = Block::for_channels_explicit(1);
            if let Some(input) = INPUTS.lock().unwrap().get_mut(&self.0) {
                for v in block.data_mut() {
                    *v = input.samples.pop_front().unwrap_or(0.);
                }
            }
            block
        }
        fn start(&self) {}
        fn stop(&self) {}
    }
}
