use dpi::PhysicalSize;
use euclid::Scale;
use jni::EnvUnowned;
use jni::errors::{Result as JniResult, ThrowRuntimeExAndDefault};
use jni::objects::{JClass, JObject, JString};
use jni::sys::{JNIEnv, jobject, jstring};
use raw_window_handle::{
    AndroidDisplayHandle, AndroidNdkWindowHandle, DisplayHandle, WindowHandle,
};
use serde_json::{Value, json};
use servo::*;
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::ffi::c_void;
use std::io::Write;
use std::path::PathBuf;
use std::ptr::NonNull;
use std::rc::Rc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
use url::Url;

#[link(name = "android")]
unsafe extern "C" {
    fn ANativeWindow_fromSurface(env: *mut JNIEnv, surface: jobject) -> *mut c_void;
    fn ANativeWindow_release(surface: *mut c_void);
}

static CACHE: OnceLock<PathBuf> = OnceLock::new();
static PENDING_EVENTS: Mutex<Vec<Value>> = Mutex::new(Vec::new());
static FILL: Mutex<Option<Value>> = Mutex::new(None);
static NEXT: AtomicU64 = AtomicU64::new(0);

fn vium_save_attachment(url: &str, disposition: &str, mime: &str, data: &[u8]) {
    let Some(cache) = CACHE.get() else { return };
    if PENDING_EVENTS.lock().unwrap().len() >= 4
        || url.len() > 16384
        || disposition.len() > 4096
        || mime.len() > 512
    {
        return;
    }
    let path = cache.join(format!(
        "download-{}-{}",
        std::process::id(),
        NEXT.fetch_add(1, Ordering::Relaxed)
    ));
    if let Ok(mut file) = std::fs::File::create_new(&path) {
        if file.write_all(data).is_err() {
            let _ = std::fs::remove_file(path);
            return;
        }
        PENDING_EVENTS.lock().unwrap().push(json!({"event":"download","path":path,"value":url,"disposition":disposition,"mime":mime}));
    }
}

struct Window(NonNull<c_void>);

impl Window {
    fn handle(&self) -> WindowHandle<'_> {
        unsafe { WindowHandle::borrow_raw(AndroidNdkWindowHandle::new(self.0).into()) }
    }
}

impl Drop for Window {
    fn drop(&mut self) {
        unsafe { ANativeWindow_release(self.0.as_ptr()) }
    }
}

enum Request {
    File(FilePicker),
    Dialog(SimpleDialog),
    Access(PermissionRequest),
    Auth(AuthenticationRequest),
    Position(PositionRequest),
    Watch(PositionWatch),
}

#[derive(Default)]
struct Client {
    events: RefCell<Vec<Value>>,
    next: RefCell<Option<Url>>,
    sequence: Cell<i32>,
    pending: RefCell<HashMap<i32, Request>>,
    keyboard: Cell<Option<EmbedderControlId>>,
    dirty: Cell<bool>,
    active: Cell<bool>,
}

impl Client {
    fn send(&self, event: Value) {
        self.events.borrow_mut().push(event);
    }

    fn ask(&self, request: Request, mut event: Value) {
        if !self.active.get() || self.pending.borrow().len() >= 64 {
            return;
        }
        let id = self.sequence.get().wrapping_add(1);
        self.sequence.set(id);
        self.pending.borrow_mut().insert(id, request);
        event["id"] = id.into();
        self.send(event);
    }

    fn reply(&self, id: i32, value: Value) {
        let Some(request) = self.pending.borrow_mut().remove(&id) else {
            return;
        };
        match request {
            Request::File(mut file) => {
                let Some(files) = value.as_array() else {
                    return;
                };
                let paths: Vec<PathBuf> = files
                    .iter()
                    .filter_map(Value::as_str)
                    .map(PathBuf::from)
                    .collect();
                if !paths.is_empty() && (file.allow_select_multiple() || paths.len() == 1) {
                    file.select(&paths);
                    file.submit();
                }
            }
            Request::Dialog(mut dialog) => {
                if let Some(text) = value.as_str() {
                    if let SimpleDialog::Prompt(prompt) = &mut dialog {
                        prompt.set_current_value(text)
                    }
                    dialog.confirm();
                } else {
                    dialog.dismiss()
                }
            }
            Request::Auth(request) => {
                if let (Some(username), Some(password)) = (value[0].as_str(), value[1].as_str()) {
                    request.authenticate(username.to_owned(), password.to_owned());
                }
            }
            Request::Access(request) => {
                if value == true {
                    request.allow()
                } else {
                    request.deny()
                }
            }
            Request::Position(request) => {
                if let Some(point) = coordinates(&value) {
                    request.success(point)
                } else {
                    request.failure(GeolocationError::position_unavailable("No location"))
                }
            }
            Request::Watch(watch) => {
                if let Some(point) = coordinates(&value) {
                    watch.update(point);
                    self.pending.borrow_mut().insert(id, Request::Watch(watch));
                } else {
                    watch.error(GeolocationError::position_unavailable("No location"))
                }
            }
        }
    }

    fn drain(&self) {
        self.events
            .borrow_mut()
            .append(&mut PENDING_EVENTS.lock().unwrap());
    }

    fn reset(&self) {
        vium_media::viumentry::reset();
        FILL.lock().unwrap().take();
        let pending = self.pending.take();
        for (id, _) in pending {
            self.send(json!({"event":"cancel","id":id}));
        }
    }
}

fn coordinates(data: &Value) -> Option<GeolocationPositionData> {
    Some(GeolocationPositionData::new(
        data[0].as_f64()?,
        data[1].as_f64()?,
        data[2].as_f64()?,
    ))
}

impl GeolocationDelegate for Client {
    fn request_position(&self, _: WebView, request: PositionRequest) {
        self.ask(
            Request::Position(request),
            json!({"event":"location","watch":false}),
        );
    }

    fn start_watch(&self, _: WebView, watch: PositionWatch) {
        self.ask(
            Request::Watch(watch),
            json!({"event":"location","watch":true}),
        );
    }

    fn stop_watch(&self, _: WebView, id: &GeolocationWatchId) {
        self.pending.borrow_mut().retain(|key, request| {
            if matches!(request, Request::Watch(watch) if &watch.id() == id) {
                self.send(json!({"event":"cancel","id":key}));
                false
            } else {
                true
            }
        });
    }
}

impl WebViewDelegate for Client {
    fn request_navigation(&self, _: WebView, request: NavigationRequest) {
        self.drain();
        match request.url.scheme() {
            "http" | "https" => {
                self.next.replace(Some(request.url.clone()));
                request.allow();
            }
            "about" | "blob" | "data" => request.allow(),
            "javascript" if vium_script::VIUM_SCRIPT_ENABLED.load(std::sync::atomic::Ordering::Acquire) => request.allow(),
            _ => request.deny(),
        }
    }

    fn notify_url_changed(&self, _: WebView, url: Url) {
        self.send(json!({"event":"commit","value":url.as_str()}));
    }

    fn notify_page_title_changed(&self, _: WebView, title: Option<String>) {
        self.send(json!({"event":"title","value":title.unwrap_or_default()}));
    }

    fn notify_load_status_changed(&self, view: WebView, state: LoadStatus) {
        let mut url = view.url();
        let name = match state {
            LoadStatus::Started => {
                self.drain();
                url = self.next.take().or(url);
                self.reset();
                "start"
            }
            LoadStatus::Complete => "finish",
            LoadStatus::Stopped => "stopped",
            _ => return,
        };
        self.send(json!({"event":name, "value":url.map(|u|u.to_string()).unwrap_or_default()}));
    }

    fn notify_fullscreen_state_changed(&self, _: WebView, fullscreen: bool) {
        self.send(json!({"event":"fullscreen","value":fullscreen.to_string()}));
    }

    fn notify_new_frame_ready(&self, _: WebView) {
        self.dirty.set(true);
    }

    fn notify_crashed(&self, _: WebView, _: String, _: Option<String>) {
        self.send(json!({"event":"failure"}));
    }

    fn request_authentication(&self, _: WebView, request: AuthenticationRequest) {
        if request.for_proxy() || !matches!(request.url().scheme(), "http" | "https") {
            return;
        }
        let url = request.url().to_string();
        self.ask(Request::Auth(request), json!({"event":"auth","value":url}));
    }

    fn request_permission(&self, _: WebView, request: PermissionRequest) {
        let kind = match request.feature() {
            PermissionFeature::Geolocation => "LOCATION",
            PermissionFeature::Camera => "CAMERA",
            PermissionFeature::Microphone => "MICROPHONE",
            _ => {
                request.deny();
                return;
            }
        };
        self.ask(
            Request::Access(request),
            json!({"event":"permission","kind":kind}),
        );
    }

    fn show_embedder_control(&self, _: WebView, control: EmbedderControl) {
        match control {
            EmbedderControl::InputMethod(input) if input.allow_virtual_keyboard() => {
                self.keyboard.set(Some(input.id()));
                self.send(json!({"event":"keyboard","visible":true}));
            }
            EmbedderControl::FilePicker(file) if !file.select_directory() => {
                let types: Vec<_> = file
                    .filter_patterns()
                    .iter()
                    .map(|item| item.0.clone())
                    .collect();
                let multi = file.allow_select_multiple();
                self.ask(
                    Request::File(file),
                    json!({"event":"files","multiple":multi,"types":types}),
                );
            }
            EmbedderControl::SimpleDialog(dialog) => {
                let (kind, initial) = match &dialog {
                    SimpleDialog::Prompt(p) => ("PROMPT", p.current_value()),
                    SimpleDialog::Confirm(_) => ("CONFIRM", ""),
                    SimpleDialog::Alert(_) => ("ALERT", ""),
                };
                let event = json!({"event":"dialog","kind":kind,"value":dialog.message(),"initial":initial});
                self.ask(Request::Dialog(dialog), event);
            }
            _ => {}
        }
    }

    fn hide_embedder_control(&self, _: WebView, id: EmbedderControlId) {
        if self.keyboard.get() == Some(id) {
            self.keyboard.set(None);
            self.send(json!({"event":"keyboard","visible":false}));
        }
        self.pending.borrow_mut().retain(|key, request| {
            if matches!(request, Request::File(f) if f.id()==id) {
                self.send(json!({"event":"cancel","id":key}));
                false
            } else {
                true
            }
        });
    }
}

fn convert(value: JSValue) -> Value {
    match value {
        JSValue::Boolean(val) => Value::Bool(val),
        JSValue::Number(val) => json!(val),
        JSValue::String(val) => Value::String(val),
        JSValue::Array(list) => Value::Array(list.into_iter().map(convert).collect()),
        JSValue::Object(obj) => {
            Value::Object(obj.into_iter().map(|(k, v)| (k, convert(v))).collect())
        }
        _ => Value::Null,
    }
}

struct Session {
    view: WebView,
    client: Rc<Client>,
    runtime: Servo,
    context: Rc<WindowRenderingContext>,
    surface: Option<Window>,
}

impl Session {
    fn start(
        surface: Window,
        size: PhysicalSize<u32>,
        density: f32,
        config: &Value,
    ) -> Option<Self> {
        android_logger::init_once(
            android_logger::Config::default()
                .with_tag("ViumServo")
                .with_max_level(log::LevelFilter::Warn),
        );
        std::panic::set_hook(Box::new(|e| {
            log::error!("Servo thread failed at {:?}", e.location())
        }));
        let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
        let url = Url::parse(config["url"].as_str()?).ok()?;
        let display = unsafe { DisplayHandle::borrow_raw(AndroidDisplayHandle::new().into()) };
        let context = Rc::new(WindowRenderingContext::new(display, surface.handle(), size).ok()?);
        context.make_current().ok()?;
        let private = config["private"].as_bool()?;
        vium_script::VIUM_SCRIPT_ENABLED.store(config["js"] == true,std::sync::atomic::Ordering::Release);
        vium_net::VIUM_ALLOW_THIRD_PARTY.store(!private && config["thirdParty"] == true,std::sync::atomic::Ordering::Release);
        if !private {
            let _ = vium_script::VIUM_FORM.set(|login,data| {
                let mut queue=PENDING_EVENTS.lock().unwrap();
                if queue.len()<32 {
                    queue.push(json!({"event":"form","login":login,"value":data.to_string(),"url":data["url"]}));
                }
            });
        }
        let _ = vium_script::VIUM_TAKE.set(|id| {
            let mut slot = FILL.lock().unwrap();
            let data = slot.as_ref()?;
            if data["requestId"] != id && data["id"] != id {
                return None;
            }
            slot.take()
        });
        let _ = vium_script::VIUM_CAPTURE.set(|id, url, audio, video| {
            PENDING_EVENTS
                .lock()
                .unwrap()
                .push(json!({"event":"capture","id":id,"url":url,"audio":audio,"video":video}));
        });
        let _ = vium_script::VIUM_STREAM.set(vium_media::viumentry::open);
        let _ = vium_script::VIUM_TRACK.set(|track, stop| {
            if !stop {
                return vium_media::viumentry::live(track);
            }
            if let Some((id, video)) = vium_media::viumentry::close(track) {
                PENDING_EVENTS
                    .lock()
                    .unwrap()
                    .push(json!({"event":"release","id":id,"video":video}));
            }
            false
        });
        let _ = vium_net::VIUM_DOWNLOAD.set(vium_save_attachment);
        let _ = vium_script::VIUM_PACKET.set(|url, packet| {
            let mut events = PENDING_EVENTS.lock().unwrap();
            if url.len() > 16384 || events.len() >= 32 {
                return false;
            }
            events.push(json!({"event":"extensions","url":url,"value":packet}));
            true
        });
        let _ = vium_script::VIUM_CERTIFICATE.set(|url, chain| {
            if !chain.is_empty() && chain.len() <= 12 && chain.iter().map(Vec::len).sum::<usize>() <= 65536 {
                PENDING_EVENTS.lock().unwrap().push(json!({
                    "event": "certificate", "value": url, "chain": chain
                }));
            }
        });
        let _ = CACHE.set(PathBuf::from(config["cache"].as_str()?));
        let _ = vium_script::VIUM_RESPONSE.set(vium_media::viumentry::response);
        let _ = vium_script::VIUM_RANGE.set(vium_media::viumentry::next_range);
        let _ = vium_media::viumentry::MEDIA.set(|id,action,value| {
            let mut events=PENDING_EVENTS.lock().unwrap();
            if events.len()<256 {
                events.push(json!({"event":"media","id":id,"action":action,"value":value}));
            }
        });
        let mut prefs = Preferences::default();
        if config["desktop"] == true {
            prefs.user_agent = UserAgentPlatform::Desktop.to_user_agent_string();
        }
        prefs.dom_permissions_enabled = true;
        prefs.dom_geolocation_enabled = true;
        prefs.dom_intersection_observer_enabled = true;
        prefs.dom_web_animations_enabled = true;
        prefs.viewport_meta_enabled = true;
        if let Some(proxy) = config["proxy"]["address"].as_str() {
            prefs.network_http_proxy_uri = proxy.to_string();
            prefs.network_https_proxy_uri = proxy.to_string();
            prefs.network_http_no_proxy = config["proxy"]["exclude"].as_str().unwrap_or("").to_string();
        }
        let mut opts = Opts::default();
        opts.certificate_path = config["roots"]
            .as_str()
            .filter(|s| !s.is_empty())
            .map(str::to_owned);
        opts.temporary_storage = private;
        opts.config_dir = if private {
            None
        } else {
            Some(PathBuf::from(config["profile"].as_str()?))
        };
        let runtime = ServoBuilder::default()
            .opts(opts)
            .preferences(prefs)
            .build();
        let client = Rc::new(Client::default());
        client.active.set(true);
        client.dirty.set(true);
        let scripts = Rc::new(UserContentManager::new(&runtime));
        if let Some(script) = config["extensions"].as_str() {
            scripts.add_script(Rc::new(UserScript::new(script.to_owned(), None)));
        }
        let view = WebViewBuilder::new(&runtime, context.clone())
            .user_content_manager(scripts)
            .url(url)
            .hidpi_scale_factor(Scale::new(density))
            .delegate(client.clone())
            .geolocation_delegate(client.clone())
            .build();
        view.show();
        view.set_focused(true);
        Some(Self {
            view,
            client,
            runtime,
            context,
            surface: Some(surface),
        })
    }

    fn pause(&mut self) {
        if self.surface.is_some() && self.context.take_window().is_ok() {
            let _ = self.context.make_current();
            self.surface.take();
        }
    }

    fn command(&mut self, op: i32, value: String, id: i32, x: f32, y: f32, window: Option<Window>) {
        let size = PhysicalSize::new(x as u32, y as u32);
        match op {
            28 => {
                vium_script::VIUM_SCRIPT_ENABLED.store(id & 1 != 0,std::sync::atomic::Ordering::Release);
                vium_net::VIUM_ALLOW_THIRD_PARTY.store(id & 2 != 0,std::sync::atomic::Ordering::Release);
            }
            27 => {
                self.runtime.network_manager().clear_cache();
                self.client.send(json!({"event":"cacheCleared","id":id}));
            }
            1 => {
                self.client.drain();
                self.runtime.spin_event_loop();
                self.client.drain();
                if self.surface.is_some()
                    && self.client.active.get()
                    && self.client.dirty.replace(false)
                {
                    self.view.paint();
                    self.context.present();
                }
            }
            2 => {
                if let Ok(url) = Url::parse(&value) {
                    if ["http", "https"].contains(&url.scheme()) {
                        self.view.load(url);
                    }
                }
            }
            3 => {
                self.view.go_back(1);
            }
            4 => {
                self.view.go_forward(1);
            }
            5 => self.view.reload(),
            6 => self.view.evaluate_javascript("window.stop()", |_| {}),
            7 => {
                self.view.resize(size);
                self.client.dirty.set(true);
            }
            8 => self.pause(),
            9 => {
                if let Some(surface) = window {
                    self.pause();
                    if self
                        .context
                        .set_window(surface.handle(), self.context.size())
                        .is_ok()
                    {
                        self.surface = Some(surface);
                        let _ = self.context.make_current();
                        self.view.resize(size);
                        self.client.dirty.set(true);
                    } else {
                        self.client.send(json!({"event":"failure"}))
                    }
                }
            }
            10..=13 => {
                let phase = match op {
                    10 => TouchEventType::Down,
                    11 => TouchEventType::Move,
                    12 => TouchEventType::Up,
                    _ => TouchEventType::Cancel,
                };
                self.view
                    .notify_input_event(InputEvent::Touch(TouchEvent::new(
                        phase,
                        TouchId(id),
                        DevicePoint::new(x, y).into(),
                        TouchPointerType::Touch,
                    )));
            }
            14 | 15 => {
                let key = match id {
                    67 => Key::Named(NamedKey::Backspace),
                    66 => Key::Named(NamedKey::Enter),
                    61 => Key::Named(NamedKey::Tab),
                    21 => Key::Named(NamedKey::ArrowLeft),
                    22 => Key::Named(NamedKey::ArrowRight),
                    _ if !value.is_empty() => Key::Character(value),
                    _ => return,
                };
                let state = if op == 14 {
                    KeyState::Down
                } else {
                    KeyState::Up
                };
                self.view.notify_input_event(InputEvent::Keyboard(
                    KeyboardEvent::from_state_and_key(state, key),
                ));
            }
            16 => {
                self.client.active.set(id != 0);
                self.view.set_focused(id != 0);
                if id == 0 {
                    self.view.hide()
                } else {
                    self.view.show();
                    self.client.dirty.set(true);
                }
            }
            17 => {
                let client = self.client.clone();
                self.view.evaluate_javascript(value,move |result| {
                    let output=result.map(convert).unwrap_or(Value::Null).to_string();
                    client.send(json!({"event":"script","id":id,"value":if output.len()<=384000 {output.as_str()}else{"null"}}));
                });
            }
            18 => self
                .client
                .reply(id, serde_json::from_str(&value).unwrap_or_default()),
            19 => self.view.exit_fullscreen(),
            21 => {
                if let Ok(scale) = value.parse::<f32>() {
                    if scale.is_finite() && scale > 0.0 {
                        self.view.set_page_zoom(scale);
                    }
                }
            }
            24 => {
                if id > 0 {
                    let answer = if value == "1" && self.client.active.get() {
                        1
                    } else {
                        0
                    };
                    self.view
                        .evaluate_javascript(format!("vium:capture:{id}:{answer}"), |_| {});
                }
            }
            25 => vium_media::viumentry::reset(),
            26 => {
                if let Ok(data)=serde_json::from_str::<Value>(&value) {
                    vium_media::viumentry::feedback(id, data[0].as_str().unwrap_or(""),
                        data[1].as_i64().unwrap_or(0),data[2].as_u64().unwrap_or(0) as u32,
                        data[3].as_u64().unwrap_or(0) as u32,data[4].as_bool().unwrap_or(false),
                        data[5].as_i64().unwrap_or(-1),data[6].as_bool().unwrap_or(false));
                }
            }
            23 => {
                if let Ok(data) = serde_json::from_str::<Value>(&value) {
                    if let Some(id) = data["requestId"].as_str().or(data["id"].as_str()) {
                        if id.len() <= 32 && id.bytes().all(|b| b.is_ascii_digit()) {
                            let command = format!("vium:fill:{id}");
                            *FILL.lock().unwrap() = Some(data);
                            self.view.evaluate_javascript(command, |_| {
                                FILL.lock().unwrap().take();
                            });
                        }
                    }
                }
            }
            22 => {
                let platform = if id == 1 {
                    UserAgentPlatform::Desktop
                } else {
                    UserAgentPlatform::Android
                };
                self.runtime.set_preference(
                    "user_agent",
                    PrefValue::Str(platform.to_user_agent_string()),
                );
            }
            _ => {}
        }
    }
}

thread_local! {
    static SESSION: RefCell<Option<Session>> = const {RefCell::new(None)};
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_vium_engine_ServoNative_run<'a>(
    mut env: EnvUnowned<'a>,
    _: JClass<'a>,
    op: i32,
    id: i32,
    x: f32,
    y: f32,
    scale: f32,
    surface: JObject<'a>,
    text: JString<'a>,
) -> jstring {
    env.with_env(|env| -> JniResult<jstring> {
        let window = if surface.is_null() {
            None
        } else {
            NonNull::new(unsafe { ANativeWindow_fromSurface(env.get_raw(), surface.as_raw()) })
                .map(Window)
        };
        let value = if text.is_null() {
            String::new()
        } else {
            text.try_to_string(env)?
        };
        let events = SESSION.with_borrow_mut(|slot| {
            if op == 0 && slot.is_none() {
                let config = serde_json::from_str(&value).unwrap_or_default();
                *slot = window.and_then(|w| {
                    Session::start(w, PhysicalSize::new(x as u32, y as u32), scale, &config)
                });
            } else if let Some(session) = slot.as_mut() {
                if op == 20 {
                    session.client.reset();
                    session.pause();
                    slot.take();
                    return Vec::new();
                }
                session.command(op, value, id, x, y, window);
            }
            slot.as_ref()
                .map(|s| s.client.events.take())
                .unwrap_or_else(|| vec![json!({"event":"failure"})])
        });
        if events.is_empty() {
            return Ok(std::ptr::null_mut());
        }
        Ok(env.new_string(Value::Array(events).to_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_vium_engine_ServoNative_sample<'a>(
    mut env: EnvUnowned<'a>,
    _: JClass<'a>,
    id: i32,
    width: i32,
    height: i32,
    data: jni::objects::JByteArray<'a>,
) {
    env.with_env(|env| -> JniResult<()> {
        let bytes = env.convert_byte_array(&data)?;
        if id < 0 {
            vium_media::viumentry::frame(-id,width,height,&bytes);
        } else {
            vium_media::viumentry::deliver(id as u64, width, height, &bytes);
        }
        Ok(())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_vium_engine_ServoNative_readMedia<'a>(
    mut env: EnvUnowned<'a>, _: JClass<'a>, id: i32, offset: i64,
    bytes: jni::objects::JByteArray<'a>, start: i32, length: i32,
) -> i32 {
    env.with_env(|env| -> JniResult<i32> {
        if offset < 0 || length <= 0 || start < 0 { return Ok(-2) }
        let mut data = vec![0; length.min(65536) as usize];
        let n = vium_media::viumentry::read(id,offset as u64,&mut data);
        if n > 0 {
            let slice: Vec<i8> = data[..n as usize].iter().map(|b|*b as i8).collect();
            env.set_byte_array_region(&bytes,start,&slice)?;
        }
        Ok(n)
    }).resolve::<ThrowRuntimeExAndDefault>()
}
