package vium.engine;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import java.util.List;
import org.mozilla.geckoview.*;

final class Engine implements GeckoSession.NavigationDelegate, GeckoSession.ProgressDelegate,
        GeckoSession.ContentDelegate, GeckoSession.ScrollDelegate, GeckoSession.PromptDelegate,
        GeckoSession.PermissionDelegate, WebExtension.MessageDelegate, WebExtension.PortDelegate {
    private static GeckoResult<WebExtension> installed;
    private final java.util.Map<Integer,Evaluation> evaluations = new java.util.HashMap<>();
    private final PageTools tools;
    private int evaluation;
    private WebExtension.Port port;
    private boolean closed;
    private String requested;
    private String loaded;
    private boolean initialized;
    private final java.util.Set<String> androidGranted = new java.util.HashSet<>();

    private void ready(WebExtension extension) {
        if (closed || initialized) return;
        initialized = true;
        if (extension != null) session.getWebExtensionController().setMessageDelegate(extension,this,"vium");
        if (requested != null) session.loadUri(requested);
    }
    private String documentId;
    private boolean connected;

    private record Evaluation(String url, String script, java.util.function.Consumer<String> reply) {}

    private void invalidate() {
        documentId = null;
        connected = false;
        var previous = new java.util.ArrayList<>(evaluations.values());
        evaluations.clear();
        for (var pending : previous) pending.reply().accept("null");
    }

    @Override public void onConnect(WebExtension.Port channel) {
        if (closed || channel.sender.session != session || !channel.sender.isTopLevel()
                || !EngineService.web(channel.sender.url)) {
            channel.disconnect();
            return;
        }
        connected = false;
        port = channel;
        channel.setDelegate(this);
    }

    @Override public void onDisconnect(WebExtension.Port channel) {
        if (channel == port) {
            port = null;
            connected = false;
            tools.reset();
        }
    }

    @Override public void onPortMessage(Object raw, WebExtension.Port channel) {
        if (closed || port != channel || !(raw instanceof org.json.JSONObject data)) return;
        String id = data.optString("documentId");
        if (data.optBoolean("ready")) {
            if (id.isEmpty() || id.length() > 64 || connected) return;
            if (documentId != null && !documentId.equals(id)) invalidate();
            documentId = id;
            connected = true;
            for (int key : new java.util.ArrayList<>(evaluations.keySet())) dispatch(key);
            if (loaded != null && loaded.equals(data.optString("url"))) tools.attach(loaded);
            return;
        }
        if (!connected || !id.equals(documentId) || !data.optString("url").equals(location)) return;
        if (data.has("form")) {
            tools.message(data.optString("form"));
            return;
        }
        int key = data.optInt("id");
        var pending = evaluations.remove(key);
        if (pending == null) return;
        try {
            channel.postMessage(new org.json.JSONObject(java.util.Map.of("ack",key,"documentId",id)));
        } catch (IllegalStateException ignored) {}
        pending.reply().accept(pending.url().equals(location) ? data.optString("value","null") : "null");
    }

    private void dispatch(int id) {
        var pending = evaluations.get(id);
        if (port == null || !connected || pending == null || !pending.url().equals(location)) return;
        try {
            port.postMessage(new org.json.JSONObject(java.util.Map.of("id",id,"documentId",documentId,
                    "url",pending.url(),"script",pending.script())));
        } catch (IllegalStateException failure) {
            var broken = port;
            onDisconnect(broken);
            broken.disconnect();
        }
    }

    private void evaluate(String script,java.util.function.Consumer<String> reply) {
        if (closed || !EngineService.web(location) || evaluations.size() >= 32) {
            reply.accept("null");
            return;
        }
        int id = ++evaluation;
        evaluations.put(id,new Evaluation(location,script,reply));
        dispatch(id);
        page.postDelayed(() -> {
            var pending = evaluations.remove(id);
            if (pending != null) pending.reply().accept("null");
        },4500);
    }

    @Override public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession s,AuthPrompt prompt) {
        var options = prompt.authOptions;
        int unsafe = AuthPrompt.AuthOptions.Flags.PROXY | AuthPrompt.AuthOptions.Flags.CROSS_ORIGIN_SUB_RESOURCE;
        if ((options.flags & unsafe) != 0 || !EngineService.web(options.uri))
            return GeckoResult.fromValue(prompt.dismiss());
        var result = new GeckoResult<PromptResponse>();
        slot.authenticate(android.net.Uri.parse(options.uri).getHost(),options.uri,(user,password) -> {
            if (prompt.isComplete()) return;
            if (user == null || password == null) result.complete(prompt.dismiss());
            else if ((options.flags & AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0)
                result.complete(prompt.confirm(password));
            else result.complete(prompt.confirm(user,password));
        });
        return result;
    }

    @Override public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s,FilePrompt prompt) {
        var answer = new GeckoResult<PromptResponse>();
        slot.files(prompt.type == FilePrompt.Type.MULTIPLE,prompt.capture != FilePrompt.Capture.NONE,
                prompt.mimeTypes,files -> {
                    if (prompt.isComplete()) return;
                    if (files == null) { answer.complete(prompt.dismiss()); return; }
                    var uris = new android.net.Uri[files.length];
                    for (int i=0; i<files.length; ++i) uris[i] = android.net.Uri.fromFile(files[i]);
                    answer.complete(prompt.confirm(page.getContext(),uris));
                });
        return answer;
    }
    @Override public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s,AlertPrompt prompt) {
        var answer = new GeckoResult<PromptResponse>();
        slot.dialog("ALERT",location,prompt.message,null,text -> {
            if (!prompt.isComplete()) answer.complete(prompt.dismiss());
        });
        return answer;
    }
    @Override public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s,ButtonPrompt prompt) {
        var answer = new GeckoResult<PromptResponse>();
        slot.dialog("CONFIRM",location,prompt.message,null,text -> {
            if (!prompt.isComplete()) answer.complete(prompt.confirm(text == null
                    ? ButtonPrompt.Type.NEGATIVE : ButtonPrompt.Type.POSITIVE));
        });
        return answer;
    }
    @Override public GeckoResult<PromptResponse> onTextPrompt(GeckoSession s,TextPrompt prompt) {
        var answer = new GeckoResult<PromptResponse>();
        slot.dialog("PROMPT",location,prompt.message,prompt.defaultValue,text -> {
            if (!prompt.isComplete()) answer.complete(text == null ? prompt.dismiss() : prompt.confirm(text));
        });
        return answer;
    }

    @Override public void onAndroidPermissionsRequest(GeckoSession s,String[] names,Callback callback) {
        var kinds = new java.util.HashSet<String>();
        for (String name : names) {
            switch (name) {
                case android.Manifest.permission.CAMERA: kinds.add("CAMERA"); break;
                case android.Manifest.permission.RECORD_AUDIO: kinds.add("MICROPHONE"); break;
                case android.Manifest.permission.ACCESS_FINE_LOCATION:
                case android.Manifest.permission.ACCESS_COARSE_LOCATION: kinds.add("LOCATION"); break;
                default: callback.reject(); return;
            }
        }
        if (androidGranted.containsAll(kinds)) { callback.grant(); return; }
        slot.permission(location,kinds.toArray(new String[0]),ok -> {
            if (ok) { androidGranted.addAll(kinds); updateLocation(); callback.grant(); } else callback.reject();
        });
    }
    @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s,ContentPermission request) {
        if (request.permission != PERMISSION_GEOLOCATION) return GeckoSession.PermissionDelegate.super.onContentPermissionRequest(s,request);
        var answer = new GeckoResult<Integer>();
        slot.permission(request.uri,new String[]{"LOCATION"},ok -> {
            if (ok) {
                androidGranted.add("LOCATION");
                updateLocation();
                page.postDelayed(this::updateLocation,500);
            }
            answer.complete(ok ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_DENY);
        });
        return answer;
    }
    @Override public void onMediaPermissionRequest(GeckoSession s,String origin,MediaSource[] video,
            MediaSource[] audio,MediaCallback callback) {
        var kinds = new java.util.ArrayList<String>();
        if (video != null) {
            if (video.length == 0 || video[0].source != MediaSource.SOURCE_CAMERA) { callback.reject(); return; }
            kinds.add("CAMERA");
        }
        if (audio != null) {
            if (audio.length == 0 || audio[0].source != MediaSource.SOURCE_MICROPHONE) { callback.reject(); return; }
            kinds.add("MICROPHONE");
        }
        slot.permission(origin,kinds.toArray(new String[0]),ok -> {
            if (ok) callback.grant(video == null ? null : video[0],audio == null ? null : audio[0]);
            else callback.reject();
        });
    }
    @Override public void onExternalResponse(GeckoSession s,WebResponse response) {
        String disposition=null,mime=null,encoding=null;
        long length=-1;
        for (var header : response.headers.entrySet()) {
            String key = header.getKey().toLowerCase(java.util.Locale.ROOT);
            if (key.equals("content-disposition")) disposition=header.getValue();
            if (key.equals("content-type")) mime=header.getValue().split(";")[0];
            if (key.equals("content-encoding")) encoding=header.getValue();
            if (key.equals("content-length")) {
                try { length=Long.parseLong(header.getValue()); } catch (NumberFormatException ignored) {}
            }
        }
        slot.download(response.uri,disposition,mime,encoding == null ? length : -1,response.body);
    }

    private static GeckoRuntime runtime;
    static void listData(Context context,String requested,
            java.util.function.Consumer<java.util.Collection<String>> done) {
        GeckoSites.list(context,requested,done);
    }

    static void clearData(Context context,String scope,String host,String requested,java.util.function.Consumer<Boolean> done) {
        if (runtime == null) runtime = RuntimeNetwork.create(context);
        long flags = "cache".equals(scope) ? StorageController.ClearFlags.ALL_CACHES
                : StorageController.ClearFlags.COOKIES | StorageController.ClearFlags.DOM_STORAGES
                        | StorageController.ClearFlags.AUTH_SESSIONS;
        var storage = runtime.getStorageController();
        var profiles = context.getSharedPreferences("vium_profiles",Context.MODE_PRIVATE);
        if (requested != null && !requested.isEmpty()) {
            if (!profiles.contains(requested)) done.accept(true);
            else if (host != null || "cache".equals(scope)) done.accept(false);
            else {
                storage.clearDataForSessionContext(requested);
                done.accept(true);
            }
            return;
        }
        if (requested != null && !profiles.getAll().isEmpty()) {
            done.accept(false);
            return;
        }
        var result = host == null ? storage.clearData(flags) : storage.clearDataFromBaseDomain(host,flags);
        result.accept(v -> done.accept(true),e -> done.accept(false));
    }
    private static final java.util.Set<Engine> sessions = new java.util.HashSet<>();
    private boolean safe = true;
    private boolean thirdParty;

    private static void applyProtection() {
        boolean safeBrowsing = false;
        boolean allowThirdParty = true;
        for (Engine engine : sessions) {
            safeBrowsing |= engine.safe;
            if (!engine.slot.privateMode) allowThirdParty &= engine.thirdParty;
        }
        var settings = runtime.getSettings().getContentBlocking();
        settings.setSafeBrowsing(safeBrowsing ? ContentBlocking.SafeBrowsing.DEFAULT : ContentBlocking.SafeBrowsing.NONE);
        settings.setCookieBehavior(allowThirdParty
                ? ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
                : ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY);
        settings.setCookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY);
    }

    private void policies(Bundle args) {
        session.getSettings().setAllowJavascript(args.getBoolean("js",true));
        safe = args.getBoolean("safeBrowsing",true);
        thirdParty = args.getBoolean("thirdParty",false);
        applyProtection();
    }

    private static final java.util.Set<Engine> locationClients = new java.util.HashSet<>();
    private android.os.CancellationSignal initialLocation;

    private void startInitialLocation() {
        var context = page.getContext();
        if (context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        var manager = context.getSystemService(android.location.LocationManager.class);
        if (manager == null) return;
        String gps = android.location.LocationManager.GPS_PROVIDER;
        try {
            if (!manager.isProviderEnabled(gps)) return;
            for (String provider : manager.getProviders(true)) {
                var last = manager.getLastKnownLocation(provider);
                if (last != null && android.os.SystemClock.elapsedRealtimeNanos()
                        - last.getElapsedRealtimeNanos() < 30_000_000_000L) return;
            }
            var signal = new android.os.CancellationSignal();
            initialLocation = signal;
            manager.getCurrentLocation(gps,signal,context.getMainExecutor(),value -> {
                if (initialLocation != signal) return;
                initialLocation = null;
                if (value != null && locationClients.contains(this))
                    org.mozilla.gecko.GeckoAppShell.resumeLocation();
            });
            page.postDelayed(() -> {
                if (initialLocation == signal) stopInitialLocation();
            },8000);
        } catch (SecurityException | IllegalArgumentException ignored) {
            stopInitialLocation();
        }
    }

    private void stopInitialLocation() {
        if (initialLocation != null) initialLocation.cancel();
        initialLocation = null;
    }

    private void updateLocation() {
        boolean resume = !closed && slot.visible && androidGranted.contains("LOCATION");
        if (resume) {
            if (locationClients.add(this)) startInitialLocation();
            org.mozilla.gecko.GeckoAppShell.resumeLocation();
        } else {
            stopInitialLocation();
            if (locationClients.remove(this) && locationClients.isEmpty())
                org.mozilla.gecko.GeckoAppShell.pauseLocation();
        }
    }
    private final GeckoSession session;
    private final GeckoView page;
    private final EngineService.Slot slot;
    private String pending;
    private String location;
    private boolean desktop;

    Engine(Context context, EngineService.Slot slot) {
        this.slot = slot;
        if (runtime == null) runtime = RuntimeNetwork.create(context.getApplicationContext());
        var settings = new GeckoSessionSettings.Builder().usePrivateMode(slot.privateMode);
        if (slot.profile != null) {
            settings.contextId(slot.profile);
            if (!slot.privateMode) context.getSharedPreferences("vium_profiles",Context.MODE_PRIVATE)
                    .edit().putBoolean(slot.profile,true).apply();
        }
        session = new GeckoSession(settings.build());
        page = new GeckoView(context);
        page.setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW);
        tools = new PageTools(slot,this::evaluate);
        slot.tools = tools;
        session.setContentDelegate(this);
        session.setPromptDelegate(this);
        session.setPermissionDelegate(this);
        session.setProgressDelegate(this);
        session.setNavigationDelegate(this);
        session.setScrollDelegate(this);
        session.open(runtime);
        sessions.add(this);
        applyProtection();
        page.setSession(session);
        if (installed == null) installed = runtime.getWebExtensionController().ensureBuiltIn(
                "resource://android/assets/viumpage/","page@vium.browser");
        installed.accept(extension -> {
            if (slot.privateMode) {
                runtime.getWebExtensionController().setAllowedInPrivateBrowsing(extension,true)
                        .accept(this::ready,error -> ready(null));
            } else ready(extension);
        }, error -> {
            android.util.Log.e("ViumEngine","Page tools unavailable",error);
            ready(null);
        });
        page.postDelayed(() -> ready(null),8000);
    }
    View view() { return page; }

    @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest request) {
        if (!EngineService.web(request.uri)) {
            slot.external(request.uri,request.hasUserGesture,request.isRedirect);
            return GeckoResult.deny();
        }
        if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
            slot.openWindow(request.uri,request.hasUserGesture);
            return GeckoResult.deny();
        }
        return GeckoResult.allow();
    }
    @Override public void onLocationChange(GeckoSession s, String url,
            List<GeckoSession.PermissionDelegate.ContentPermission> permissions, Boolean gesture) {
        if (!EngineService.web(url)) return;
        location = url;
        slot.event("commit", url);
    }
    @Override public GeckoResult<String> onLoadError(GeckoSession s,String url,WebRequestError error) {
        if (!EngineService.web(url)) return null;
        String reason = switch (error.code) {
            case WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI -> "phishing";
            case WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI,
                    WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI -> "malware";
            case WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI -> "unwanted";
            case WebRequestError.ERROR_SECURITY_BAD_CERT -> "certificate";
            default -> null;
        };
        if (reason != null) {
            Bundle blocked = new Bundle();
            blocked.putString("value",url);
            blocked.putString("reason",reason);
            blocked.putBoolean("certificate","certificate".equals(reason));
            slot.emit("blocked",blocked);
        }
        return null;
    }

    @Override public void onPageStart(GeckoSession s, String url) {
        tools.reset();
        invalidate();
        androidGranted.clear();
        updateLocation();
        loaded = null;
        pending = url;
        slot.event("start",url);
    }
    @Override public void onPageStop(GeckoSession s, boolean success) {
        if (success && location != null) {
            loaded = location;
            tools.attach(location);
        }
        slot.event(success ? "finish" : "error", success && location != null ? location : pending);
    }
    @Override public void onProgressChange(GeckoSession s, int progress) {
        slot.event("progress",String.valueOf(progress));
    }
    @Override public void onSecurityChange(GeckoSession s, SecurityInformation info) {
        boolean secure = info.isSecure && !info.isException;
        slot.event("secure",secure ? info.origin : "");
        if (secure) slot.certificate(info.origin,info.certificate);
    }
    @Override public void onTitleChange(GeckoSession s, String text) { slot.event("title",text); }
    @Override public void onContextMenu(GeckoSession s, int x, int y, ContextElement element) {
        slot.event("link",element.linkUri);
    }
    @Override public void onScrollChanged(GeckoSession s, int x, int y) {
        slot.event("scroll",Integer.toString(y));
    }
    @Override public void onCrash(GeckoSession s) { slot.event("failure",""); }
    @Override public void onKill(GeckoSession s) { slot.event("failure",""); }
    @Override public void onFullScreen(GeckoSession s, boolean show) {
        slot.event("fullscreen",Boolean.toString(show));
    }

    void command(String action, Bundle data) {
        String value = data.getString("value","");
        switch (action) {
            case "load":
                if (EngineService.web(value)) {
                    policies(data);
                    desktop(data.getBoolean("desktop"));
                    requested = value;
                    if (initialized) session.loadUri(value);
                }
                break;
            case "policies": policies(data); break;
            case "script":
                if (data.getString("url","").equals(location))
                    evaluate(value,r -> slot.event("script"+data.getInt("id"),r));
                break;
            case "mute": tools.mute(data.getBoolean("muted")); break;
            case "desktop": desktop(data.getBoolean("desktop")); break;
            case "back": session.goBack(); break;
            case "forward": session.goForward(); break;
            case "stop": session.stop(); break;
            case "reload": session.reload(); break;
            case "exit": session.exitFullScreen(); break;
            case "active": session.setActive(slot.visible); updateLocation(); break;
            case "find":
                if (value.isEmpty()) session.getFinder().clear();
                else session.getFinder().find(value, data.getBoolean("forward")
                        ? GeckoSession.FINDER_FIND_FORWARD : GeckoSession.FINDER_FIND_BACKWARDS)
                        .accept(r -> slot.result(r.current, r.total));
                break;
        }
    }
    private void desktop(boolean enabled) {
        if (desktop == enabled) return;
        desktop = enabled;
        session.getSettings().setUserAgentMode(enabled ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                : GeckoSessionSettings.USER_AGENT_MODE_MOBILE);
        session.getSettings().setViewportMode(enabled ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                : GeckoSessionSettings.VIEWPORT_MODE_MOBILE);
    }
    void close() {
        closed = true;
        updateLocation();
        tools.reset();
        if (port != null) port.disconnect();
        evaluations.clear();
        page.releaseSession();
        if (session.isOpen()) session.close();
        sessions.remove(this);
        if (slot.privateMode && sessions.stream().noneMatch(engine -> slot.profile.equals(engine.slot.profile)))
            runtime.getStorageController().clearDataForSessionContext(slot.profile);
        if (!sessions.isEmpty()) applyProtection();
    }
}
