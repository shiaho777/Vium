package vium.engine;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.function.Consumer;
import java.util.HashMap;

final class Engine extends SurfaceView implements SurfaceHolder.Callback {
    private final HandlerThread thread = new HandlerThread("ViumServo");
    private final Handler render;
    private final ServoNative servo = new ServoNative(this::events);
    private final PageTools tools;
    private final Positions positions;
    private final HashMap<Integer,Consumer<String>> scripts = new HashMap<>();
    private int sequence;
    private String formToken;
    private boolean locationAllowed;
    private boolean pageLoaded;
    private final java.util.ArrayList<Runnable> afterLoad = new java.util.ArrayList<>();
    private final EngineService.Slot slot;
    final ServoWorkspace workspace;
    private Size size;
    private String pending;
    private String location;
    private boolean started;
    private boolean desktop;
    private boolean scriptsEnabled = true;
    private boolean thirdParty;
    private boolean active = true;
    private boolean editing;
    private MediaCapture devices;
    private final MediaPlayback playback;
    private final MediaExtensions extensions = new MediaExtensions(this);
    private boolean muted;
    private volatile boolean closed;
    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (!active || !started || closed || size == null) return;
            servo.frame(render);
            postDelayed(this,16);
        }
    };

    Engine(Context context, EngineService.Slot slot) {
        super(context);
        this.slot = slot;
        workspace = new ServoWorkspace(context,slot);
        if (slot.privateMode) {
            setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            setImportantForContentCapture(IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
        playback = new MediaPlayback(this,(id,data) -> send(26,id,data));
        positions = new Positions(context,this::answer);
        tools = new PageTools(slot,this::evaluate);
        slot.tools = tools;
        slot.nativeFill = data -> {
            if (!closed && active && formToken != null && formToken.equals(data.getString("token"))
                    && location.equals(data.getString("url"))) send(23,0,data.getString("value"));
        };
        thread.start();
        render = new Handler(thread.getLooper());
        getHolder().addCallback(this);
        setFocusableInTouchMode(true);
    }

    View view() { return this; }
    @Override public void surfaceCreated(SurfaceHolder holder) {}

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        boolean resume = size == null;
        Size next = new Size(w,h);
        size = next;
        if (!started) start();
        else if (resume) {
            Surface surface = holder.getSurface();
            render.post(() -> servo.resumePainting(surface,next));
            frame.run();
            start();
        } else render.post(() -> servo.resize(next));
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        size = null;
        removeCallbacks(frame);
        if (started && !closed) render.post(servo::pausePainting);
    }

    private static JSONObject proxy(Context context) {
        android.net.ConnectivityManager network = context.getSystemService(android.net.ConnectivityManager.class);
        android.net.ProxyInfo config = network == null ? null : network.getDefaultProxy();
        if (config == null || !config.isValid() || !android.net.Uri.EMPTY.equals(config.getPacFileUrl())
                || config.getHost() == null || config.getPort() < 1) return new JSONObject();
        try {
            String proxy = new java.net.URI("http",null,config.getHost(),config.getPort(),null,null,null).toASCIIString();
            var bypass = new java.util.ArrayList<String>(java.util.List.of("localhost","127.0.0.1","::1"));
            for (String host : config.getExclusionList()) {
                if (!host.isEmpty()) bypass.add(host.startsWith("*.") ? host.substring(1) : host);
            }
            return new JSONObject(java.util.Map.of("address",proxy,"exclude",String.join(",",bypass)));
        } catch (java.net.URISyntaxException e) {
            return new JSONObject();
        }
    }

    private void start() {
        if (size == null || pending == null || closed) return;
        String url = pending;
        pending = null;
        if (started) {
            send(2,0,url);
            return;
        }
        started = true;
        Size viewport = size;
        Surface surface = getHolder().getSurface();
        float scale = getResources().getDisplayMetrics().density;
        location = url;
        String profile = workspace.profile();
        boolean initialDesktop = desktop;
        boolean initialScripts = scriptsEnabled;
        boolean initialThirdParty = thirdParty;
        Context context = getContext().getApplicationContext();
        render.post(() -> {
            String options = new JSONObject(java.util.Map.of("url",url,"profile",profile,"private",slot.privateMode,"desktop",initialDesktop,
                    "js",initialScripts,"thirdParty",initialThirdParty,
                    "extensions",MediaExtensions.script(context,"media-api.js")+MediaExtensions.script(context,"mobile-video.js"),"proxy",proxy(context),"cache",slot.scratch.getAbsolutePath(),"roots",AndroidRoots.export(context))).toString();
            if (!closed) servo.open(surface,viewport,scale,options);
        });
        frame.run();
    }

    static void listData(Context context,String requested,
            java.util.function.Consumer<java.util.Collection<String>> done) {
        ServoData.list(context,done);
    }

    static void clearData(Context context,String scope,String host,String requested,Consumer<Boolean> done) {
        if (requested != null && !requested.isEmpty()) {
            done.accept(false);
            return;
        }
        if ("cache".equals(scope)) {
            done.accept(false);
            return;
        }
        ServoData.clear(context,host,done);
    }

    private final java.util.Map<Integer,Consumer<Boolean>> cacheRequests = new HashMap<>();

    private void clearCache(Bundle args) {
        var reply = (android.os.ResultReceiver)args.getParcelable("reply");
        if (reply == null) return;
        extensions.clearCache();
        if (!started) {
            reply.send(1,null);
            return;
        }
        int id = ++sequence;
        cacheRequests.put(id,ok -> reply.send(ok ? 1 : 0,null));
        send(27,id,null);
    }

    void command(String action, Bundle data) {
        String value = data.getString("value","");
        if ("clearCache".equals(action)) {
            clearCache(data);
            return;
        }
        if ("load".equals(action) || "policies".equals(action)) {
            scriptsEnabled = data.getBoolean("js",true);
            thirdParty = !slot.privateMode && data.getBoolean("thirdParty",false);
            if (started) send(28,(scriptsEnabled ? 1 : 0) | (thirdParty ? 2 : 0),null);
        }
        if (action.equals("load") || action.equals("desktop")) {
            desktop = data.getBoolean("desktop");
            if (started) send(22,desktop ? 1 : 0,null);
        }
        if (action.equals("load")) {
            if (!EngineService.web(value)) {
                slot.event("error",value);
                return;
            }
            pending = value;
            start();
        } else if (action.equals("active")) {
            active = data.getBoolean("active");
            playback.status(active,muted);
            extensions.status(active,muted);
            if (!active) { positions.stop(); stopCapture(); }
            if (started) send(16,active ? 1 : 0,null);
            removeCallbacks(frame);
            if (active) frame.run();
        } else if (started) {
            switch (action) {
                case "back": send(3,0,null); break;
                case "forward": send(4,0,null); break;
                case "script":
                    if (data.getString("url","").equals(location))
                        evaluate(value,v -> slot.event("script"+data.getInt("id"),v));
                    break;
                case "zoom": send(21,0,Double.toString(data.getDouble("scale",1))); break;
                case "mute":
                    muted = data.getBoolean("muted");
                    playback.status(active,muted);
                    extensions.status(active,muted);
                    break;
                case "exit": if (!extensions.exitFullscreen()) send(19,0,null); break;
                case "find": tools.find(value,data.getBoolean("forward")); break;
                case "stop": send(6,0,null); break;
                case "reload": send(5,0,null); break;
            }
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!started || closed) return false;
        int i = event.getActionIndex();
        int id = event.getPointerId(i);
        float x = event.getX(i), y = event.getY(i);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                requestFocus();
                render.post(() -> servo.touch(10,x,y,id));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: render.post(() -> servo.touch(12,x,y,id)); break;
            case MotionEvent.ACTION_MOVE: render.post(() -> servo.touch(11,x,y,id)); break;
            case MotionEvent.ACTION_CANCEL: render.post(() -> servo.touch(13,x,y,id)); break;
        }
        return true;
    }

    @Override public boolean onCheckIsTextEditor() { return editing; }
    @Override public InputConnection onCreateInputConnection(EditorInfo info) {
        if (!editing) return null;
        info.inputType = android.text.InputType.TYPE_CLASS_TEXT;
        if (slot.privateMode) info.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        return new BaseInputConnection(this,false);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int key = e.getKeyCode(), code = e.getUnicodeChar();
        if (!editing || key == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) render.post(() -> servo.key(true,key,code));
        else if (e.getAction() == KeyEvent.ACTION_UP) render.post(() -> servo.key(false,key,code));
        return true;
    }
    private void onImeShow() {
        post(() -> {
            editing = true;
            requestFocus();
            var imm = getContext().getSystemService(InputMethodManager.class);
            imm.restartInput(this);
            imm.showSoftInput(this,0);
        });
    }
    private void onImeHide() {
        post(() -> {
            editing = false;
            getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindowToken(),0);
        });
    }

    private void send(int op,int id,String text) {
        if (!closed) render.post(() -> servo.command(op,id,text));
    }

    void evaluate(String script,Consumer<String> reply) {
        if (closed || !started || scripts.size() >= 32) {
            reply.accept("null");
            return;
        }
        int id = ++sequence;
        scripts.put(id,reply);
        send(17,id,script);
        postDelayed(() -> {
            Consumer<String> pending = scripts.remove(id);
            if (pending != null) pending.accept("null");
        },4500);
    }

    private void answer(int id,Object result) {
        send(18,id,result instanceof String text ? JSONObject.quote(text) : String.valueOf(result));
    }

    void mediaFullscreen(boolean active) {
        slot.event("fullscreen",Boolean.toString(active));
    }

    void protectedMedia(String url,Consumer<Boolean> reply) {
        int document = slot.document;
        if (!active || closed || !url.startsWith("https://") || !url.equals(location)) {
            reply.accept(false);
            return;
        }
        if (!pageLoaded) {
            if (afterLoad.size() >= 8) {reply.accept(false);return;}
            afterLoad.add(() -> {
                if (document == slot.document && pageLoaded) protectedMedia(url,reply);
                else reply.accept(false);
            });
            return;
        }
        slot.permission(url,new String[]{"PROTECTED_MEDIA_IDENTIFIER"},granted ->
                reply.accept(granted && active && !closed && document == slot.document && url.equals(location)));
    }

    private void permission(int id,String kind) {
        String origin = location;
        if (!active || !EngineService.web(origin)) {answer(id,false);return;}
        int document = slot.document;
        evaluate("window === top && !frames.length && isSecureContext && location.href === "+JSONObject.quote(origin),safe -> {
            if (slot.document != document || !active || !"true".equals(safe)) {
                answer(id,false);
                return;
            }
            slot.permission(origin,new String[]{kind},allowed -> {
                boolean ok = allowed && active && slot.document == document && origin.equals(location);
                if ("LOCATION".equals(kind)) locationAllowed = ok;
                answer(id,ok);
            });
        });
    }

    private void stopCapture() {
        if (devices == null) return;
        int id = devices.id;
        devices.close();
        devices = null;
        send(24,id,"0");
        send(25,0,null);
    }

    private void capture(int id,JSONObject data) {
        boolean video = data.optBoolean("video");
        boolean audio = data.optBoolean("audio");
        String url = data.optString("url");
        int document = slot.document;
        if (!active || !EngineService.web(url) || !url.equals(location) || devices != null) {
            send(24,id,"0");
            return;
        }
        var kinds = new java.util.ArrayList<String>();
        if (video) kinds.add("CAMERA");
        if (audio) kinds.add("MICROPHONE");
        slot.permission(url,kinds.toArray(new String[0]),allow -> {
            if (closed || document != slot.document) return;
            if (!allow || !active || !url.equals(location) || devices != null) {
                send(24,id,"0");
                return;
            }
            devices = new MediaCapture(id,audio,video,ok -> {
                if (devices == null || devices.id != id) return;
                if (!ok || !active || document != slot.document || !url.equals(location)) {
                    stopCapture();
                } else send(24,id,"1");
            });
            devices.open();
        });
    }

    private void events(String batch) {
        if (closed) return;
        try {
            var list = new JSONArray(batch);
            for (int i=0;i<list.length();i++) event(list.getJSONObject(i));
        } catch (org.json.JSONException invalid) {
            slot.event("failure","");
        }
    }

    private void event(JSONObject data) {
        String value = data.optString("value","");
        int id = data.optInt("id");
        switch (data.optString("event")) {
            case "cacheCleared": {
                var done = cacheRequests.remove(id);
                if (done != null) done.accept(true);
                break;
            }
            case "auth":
                if (!EngineService.web(value)) {
                    answer(id,null);
                    break;
                }
                slot.authenticate(android.net.Uri.parse(value).getHost(),value,(user,password) ->
                        answer(id,user == null || password == null ? null : new JSONArray().put(user).put(password)));
                break;
            case "extensions":
                if (location != null && location.equals(data.optString("url"))) extensions.command(location,value);
                break;
            case "media": playback.command(id,data.optString("action"),value); break;
            case "certificate": {
                var chain = data.optJSONArray("chain");
                if (chain == null || chain.length() > 12) break;
                byte[][] bytes = new byte[chain.length()][];
                for (int i = 0; i < bytes.length; i++) {
                    var der = chain.optJSONArray(i);
                    if (der == null || der.length() > 65536) return;
                    bytes[i] = new byte[der.length()];
                    for (int j = 0; j < der.length(); j++) bytes[i][j] = (byte)der.optInt(j);
                }
                slot.certificate(value,bytes);
                break;
            }
            case "capture": capture(id,data); break;
            case "release":
                if (devices != null && id == devices.id && devices.release(data.optBoolean("video"))) devices = null;
                break;
            case "keyboard":
                if (data.optBoolean("visible")) onImeShow(); else onImeHide();
                break;
            case "script":
                var callback = scripts.remove(id);
                if (callback != null) callback.accept(value);
                break;
            case "form":
                if (!slot.privateMode && formToken != null && active && location.equals(data.optString("url")) && value.length() <= 24576) {
                    Bundle form = new Bundle();
                    form.putString("token",formToken);
                    form.putBoolean("login",data.optBoolean("login"));
                    form.putString("url",location);
                    form.putString("value",value);
                    slot.emit("form",form);
                }
                break;
            case "start":
                pageLoaded = false;
                afterLoad.clear();
                extensions.reset();
                playback.reset();
                stopCapture();
                formToken = null;
                locationAllowed = false;
                positions.stop();
                tools.reset();
                for (var pending : new java.util.ArrayList<>(scripts.values())) pending.accept("null");
                scripts.clear();
                slot.event("start",EngineService.web(value) ? value : location);
                break;
            case "commit":
                if (EngineService.web(value)) {
                    location = value;
                    slot.event("commit",value);
                }
                break;
            case "finish":
                if (EngineService.web(value)) {
                    location = value;
                    slot.event("finish",value);
                    pageLoaded = true;
                    for (Runnable job : afterLoad) job.run();
                    afterLoad.clear();
                    tools.attach(value);
                    formToken = !slot.privateMode && value.startsWith("https://") ? java.util.UUID.randomUUID().toString() : null;
                }
                break;
            case "stopped": slot.event("finish",location); break;
            case "title": slot.event("title",value); break;
            case "failure": slot.event("failure",""); break;
            case "fullscreen": slot.event("fullscreen",value); break;
            case "download":
                var file = new java.io.File(data.optString("path"));
                if (!slot.scratch.equals(file.getParentFile()) || !file.getName().startsWith("download-")) break;
                try {
                    slot.download(value,data.optString("disposition"),data.optString("mime"),file.length(),new java.io.FileInputStream(file));
                } catch (java.io.IOException error) {
                    android.util.Log.w("ViumServo","Cannot open attachment",error);
                } finally {
                    file.delete();
                }
                break;
            case "permission": permission(id,data.optString("kind")); break;
            case "location":
                if (active && locationAllowed) positions.request(id,data.optBoolean("watch"));
                else answer(id,null);
                break;
            case "cancel": positions.cancel(id,false); break;
            case "dialog":
                slot.dialog(data.optString("kind"),"",value,data.optString("initial"),v -> answer(id,v));
                break;
            case "files":
                var types = data.optJSONArray("types");
                var accepted = new java.util.ArrayList<String>();
                if (types != null) for (int i=0;i<types.length();i++) {
                    String type = types.optString(i);
                    if (type.startsWith("*.")) type = type.substring(1);
                    if (!type.contains("/") && !type.startsWith(".")) type = "."+type;
                    accepted.add(type);
                }
                slot.files(data.optBoolean("multiple"),false,accepted.toArray(new String[0]),files -> {
                    if (files == null) {answer(id,null);return;}
                    var paths = new JSONArray();
                    for (var selected : files) paths.put(selected.getAbsolutePath());
                    answer(id,paths);
                });
                break;
        }
    }
    void close() {
        if (closed) return;
        if (workspace.incognito()) {
            try { ServoCleanup.schedule(getContext(),workspace.mediaSuffix()); }
            catch (RuntimeException unavailable) {}
        }
        afterLoad.clear();
        for (var done : cacheRequests.values()) done.accept(false);
        cacheRequests.clear();
        extensions.reset();
        playback.close();
        stopCapture();
        closed = true;
        tools.reset();
        positions.stop();
        scripts.clear();
        removeCallbacks(frame);
        render.post(() -> {
            try {
                if (started) servo.command(20,0,null);
            } finally {
                workspace.close();
                ServoService.finished();
            }
        });
        thread.quitSafely();
    }
}
