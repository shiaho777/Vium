use crate::dom::bindings::codegen::Bindings::{
    NavigatorBinding::NavigatorMethods, WindowBinding::WindowMethods,
};
use crate::dom::bindings::error::Error;
use crate::dom::window::Window;
use std::sync::atomic::{AtomicU64, Ordering};

static SEQUENCE: AtomicU64 = AtomicU64::new(1);

impl MediaDevices {
    fn request(
        &self,
        cx: &mut CurrentRealm,
        constraints: &MediaStreamConstraints,
    ) -> RootedPromise {
        let p = Promise::new_in_realm(cx);
        let global = self.global();
        let window = global.as_window();
        let doc = window.Document();
        let audio = convert_constraints(&constraints.audio).is_some();
        let video = convert_constraints(&constraints.video).is_some();
        if !window.is_top_level()
            || !doc.is_fully_active()
            || !global.is_secure_context()
            || !audio && !video
            || self.pending.borrow().is_some()
        {
            p.reject_error(cx, Error::NotAllowed(None));
            return p;
        }
        let id = SEQUENCE.fetch_add(1, Ordering::Relaxed);
        if let Some(request) = crate::VIUM_CAPTURE.get() {
            self.request_id.set(id);
            self.audio.set(audio);
            self.video.set(video);
            *self.pending.borrow_mut() = Some(p.to_traced());
            request(id, doc.url().as_str(), audio, video);
        } else {
            p.reject_error(cx, Error::NotSupported(None));
        }
        p
    }

    pub(crate) fn complete(cx: &mut JSContext, window: &Window, reply: &str) {
        let Some((number, status)) = reply.split_once(':') else {
            return;
        };
        let Ok(id) = number.parse::<u64>() else {
            return;
        };
        let devices = window.Navigator(cx).MediaDevices(cx);
        if devices.request_id.get() != id {
            return;
        }
        rooted!(&in(cx) let promise=devices.pending.borrow_mut().take());
        let Some(ref p) = *promise else { return };
        if status != "1" || !window.Document().is_fully_active() {
            p.reject_error(cx, Error::NotAllowed(None));
            return;
        }
        let Some(register) = crate::VIUM_STREAM.get() else {
            return;
        };
        let stream = MediaStream::new(cx, &devices.global());
        for (requested, ty) in [
            (devices.audio.get(), MediaStreamType::Audio),
            (devices.video.get(), MediaStreamType::Video),
        ] {
            if !requested {
                continue;
            }
            let Some(key) = register(id, ty) else {
                p.reject_error(cx, Error::NotAllowed(None));
                return;
            };
            let track = MediaStreamTrack::new(cx, &devices.global(), key, ty);
            stream.add_track(&track);
        }
        p.resolve_native(cx, &stream);
    }
}
