package vium.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import com.cefrium.*;
import java.nio.ByteBuffer;

final class Engine extends View implements CefriumRenderHandler, CefriumNavigationClient, CefriumChromeClient, CefriumDownloadClient {
    private final PageTools tools;
    private final FormsWorld forms;
    private final LocationBridge location;
    private final java.util.Map<CefriumPermissionRequest,Integer> permissions = new java.util.IdentityHashMap<>();
    private record Transfer(java.io.File file,String name) {}
    private final java.util.Map<Integer,Transfer> downloads = new java.util.HashMap<>();

    @Override public boolean onShowFileChooser(CefriumBrowser b, CefriumFileChooserParams params,
            CefriumFileChooserCallback callback) {
        if (params.getMode() != CefriumFileChooserParams.Mode.OPEN
                && params.getMode() != CefriumFileChooserParams.Mode.OPEN_MULTIPLE) {
            callback.cancel();
            return true;
        }
        String[] types = params.getAcceptTypes().toArray(new String[0]);
        if (types.length == 0 || (types.length == 1 && (types[0].isEmpty() || "*/*".equals(types[0])))) {
            int document = slot.document;
            var answered = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.function.Consumer<String> answer = value -> {
                if (answered.getAndSet(true) || closed) return;
                if (document != slot.document || !slot.visible) {
                    callback.cancel();
                    return;
                }
                String[] accepted = types;
                if (value != null && value.length() < 4096) {
                    try {
                        Object raw = new org.json.JSONTokener(value).nextValue();
                        if (raw instanceof String accept && !accept.trim().isEmpty())
                            accepted = accept.trim().split("\\s*,\\s*");
                    } catch (org.json.JSONException ignored) {}
                }
                choose(params,callback,accepted);
            };
            postDelayed(() -> answer.accept(null),700);
            b.evaluateJavaScript("""
                    (() => {
                      const input=document.activeElement;
                      return input instanceof HTMLInputElement && input.type==='file' ? input.accept : '';
                    })()
                    ""","vium.forms",answer::accept);
        } else choose(params,callback,types);
        return true;
    }

    private void choose(CefriumFileChooserParams params,CefriumFileChooserCallback callback,String[] types) {
        slot.files(params.getMode() == CefriumFileChooserParams.Mode.OPEN_MULTIPLE,
                params.isCaptureEnabled(),types,files -> {
                    if (files == null) { callback.cancel(); return; }
                    String[] paths = new String[files.length];
                    for (int i=0; i<files.length; ++i) paths[i] = files[i].getAbsolutePath();
                    callback.select(paths);
                });
    }

    @Override public void onPermissionRequest(CefriumBrowser b,CefriumPermissionRequest request) {
        var kinds = new java.util.ArrayList<String>();
        for (var permission : request.getPermissions()) {
            switch (permission) {
                case CAMERA: kinds.add("CAMERA"); break;
                case MICROPHONE: kinds.add("MICROPHONE"); break;
                case GEOLOCATION: kinds.add("LOCATION"); break;
                default: request.deny(); return;
            }
        }
        int id = slot.permission(request.getOrigin(),kinds.toArray(new String[0]),allowed -> {
            permissions.remove(request);
            if (allowed) request.grant(); else request.deny();
        });
        if (id != 0) permissions.put(request,id);
    }
    @Override public void onPermissionRequestCanceled(CefriumBrowser b,CefriumPermissionRequest request) {
        var id = permissions.remove(request);
        if (id != null) slot.withdraw(id);
    }
    @Override public boolean onJsDialog(CefriumBrowser b,CefriumJsDialogType type,String message,
            String initial,CefriumBrowser.JsDialogCallback callback) {
        slot.dialog(type.name(),b.getUrl(),message,initial,r -> callback.continueDialog(r != null,r));
        return true;
    }
    @Override public void onBeforeDownload(CefriumBrowser b,CefriumBrowser.DownloadItem item,
            CefriumBrowser.BeforeDownloadCallback decision) {
        if (!slot.visible || !EngineService.web(item.getUrl()) || downloads.size() >= 4) {
            decision.cancel();
            return;
        }
        var target = new java.io.File(getContext().getCacheDir(),"engine-"+java.util.UUID.randomUUID());
        downloads.put(item.getId(),new Transfer(target,item.getSuggestedName()));
        slot.transfer(true);
        decision.allow(target.getAbsolutePath());
    }

    @Override public void onDownloadUpdated(CefriumBrowser b,CefriumBrowser.DownloadItem item) {
        if (!item.isComplete() && !item.isCanceled() && !item.isInterrupted()) return;
        var transfer = downloads.remove(item.getId());
        if (transfer == null) return;
        var file = transfer.file();
        try {
            if (item.isComplete()) {
                String name = transfer.name();
                String disposition = name == null ? null : "attachment; filename=\""+name.replace("\"","_")+"\"";
                slot.download(item.getUrl(),disposition,item.getMimeType(),file.length(),new java.io.FileInputStream(file),true);
            }
        } catch (java.io.IOException error) {
            slot.event("error",item.getUrl());
        } finally { slot.transfer(false); file.delete(); }
    }

    private static final java.util.Map<String,CefriumProfile> ephemeral = new java.util.HashMap<>();
    private static final java.util.Set<Engine> sessions = new java.util.HashSet<>();
    private volatile boolean thirdParty;
    private final CefriumBrowser browser;
    private final CefriumProfile activeProfile;
    private final EngineService.Slot slot;
    private final float scale;
    private Bitmap latest;
    private boolean loading;
    private boolean editing;
    private volatile boolean closed;
    private String query = "";

    Engine(Context context, EngineService.Slot slot) {
        super(context);
        this.slot = slot;
        setFocusableInTouchMode(true);
        setBackgroundColor(0xffffffff);
        scale = getResources().getDisplayMetrics().density;
        if (!Cefrium.isInitialized() && !Cefrium.initialize(context.getApplicationContext()))
            throw new IllegalStateException();
        CefriumProfile profile;
        if (slot.privateMode) profile = ephemeral.computeIfAbsent(slot.profile,CefriumProfile::ephemeral);
        else if (slot.profile != null) {
            profile = CefriumProfile.get(slot.profile);
            context.getSharedPreferences("vium_profiles",Context.MODE_PRIVATE).edit()
                    .putBoolean(slot.profile,true).apply();
        } else profile = CefriumProfile.getDefault();
        activeProfile = profile;
        browser = new CefriumBrowser(800,1200,scale,profile);
        if (slot.privateMode != browser.isIncognito()) {
            browser.close();
            throw new SecurityException();
        }
        sessions.add(this);
        browser.setResourceInterceptor(new CefriumResourceInterceptor() {
            private boolean allow(String url,String firstParty) {
                if (thirdParty) return true;
                if (!EngineService.web(url) || !EngineService.web(firstParty)) return false;
                return android.net.Uri.parse(url).getHost().equalsIgnoreCase(android.net.Uri.parse(firstParty).getHost());
            }
            @Override public boolean onCanSendCookie(String url,String firstParty,String name,String value) {
                return allow(url,firstParty);
            }
            @Override public boolean onCanSaveCookie(String url,String firstParty,String name,String value) {
                return allow(url,firstParty);
            }
        });
        browser.setCookieFilterEnabled(true);
        browser.setRenderHandler(this);
        browser.setNavigationClient(this);
        browser.setChromeClient(this);
        browser.setDownloadClient(this);
        forms = new FormsWorld(browser);
        tools = new PageTools(slot,forms);
        slot.tools = tools;
        location = new LocationBridge(context,browser,slot);
        browser.setDevToolsEventListener((method,event) -> {
            if (!"Runtime.bindingCalled".equals(method) || event == null || event.length() > 128000) return;
            try {
                var data = new org.json.JSONObject(event);
                if ("__viumLocate".equals(data.optString("name"))) location.wake();
                if (forms.owns(data) && "__viumForm".equals(data.optString("name"))) tools.message(data.optString("payload"));
            } catch (org.json.JSONException ignored) {}
        });
        browser.executeDevToolsMethod("Runtime.enable","{}",(success,reply) -> {});
        browser.executeDevToolsMethod("Runtime.addBinding",
                "{\"name\":\"__viumForm\",\"executionContextName\":\"vium.forms\"}",(success,reply) -> {});
        browser.setOnFindResultListener(slot::result);
        browser.setPageVisible(true);
    }
    View view() { return this; }
    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (w > 0 && h > 0 && !closed) browser.setSize(w, h);
    }
    private final Runnable repaint = () -> requestPaint();
    private void requestPaint() {
        if (closed || getWidth() < 1 || getHeight() < 1) return;
        browser.setSize(getWidth(),getHeight());
        browser.invalidate();
    }
    @Override public synchronized void onPaint(int width, int height, ByteBuffer buffer) {
        if (closed || width <= 0 || height <= 0 || (long)width*height*4 > buffer.remaining()) return;
        if (latest == null || latest.getWidth() != width || latest.getHeight() != height)
            latest = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        latest.copyPixelsFromBuffer(buffer.duplicate());
        if (width != getWidth() || height != getHeight()) {
            removeCallbacks(repaint);
            postDelayed(repaint,100);
        }
        postInvalidateOnAnimation();
    }
    @Override protected synchronized void onDraw(Canvas canvas) {
        if (latest != null) canvas.drawBitmap(latest,null,new android.graphics.Rect(0,0,latest.getWidth(),latest.getHeight()),null);
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (closed) return false;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            requestFocus();
            browser.setFocus(true);
        }
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_UP) location.wake();
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < e.getPointerCount(); i++)
                browser.sendTouchEvent(action,e.getX(i)/scale,e.getY(i)/scale,e.getPointerId(i));
        } else {
            int i = e.getActionIndex();
            if (action == MotionEvent.ACTION_POINTER_DOWN) action = MotionEvent.ACTION_DOWN;
            if (action == MotionEvent.ACTION_POINTER_UP) action = MotionEvent.ACTION_UP;
            browser.sendTouchEvent(action,e.getX(i)/scale,e.getY(i)/scale,e.getPointerId(i));
        }
        return true;
    }
    @Override public boolean onCheckIsTextEditor() { return editing; }
    @Override public void onVirtualKeyboardRequested(int mode) {
        post(() -> {
            if (closed) return;
            editing = mode != CefriumBrowser.TEXT_INPUT_MODE_NONE;
            var imm = getContext().getSystemService(InputMethodManager.class);
            if (editing) {
                requestFocus();
                imm.restartInput(this);
                imm.showSoftInput(this,0);
            } else imm.hideSoftInputFromWindow(getWindowToken(),0);
        });
    }
    @Override public InputConnection onCreateInputConnection(EditorInfo out) {
        if (!editing || closed) return null;
        out.inputType = android.text.InputType.TYPE_CLASS_TEXT;
        out.imeOptions = EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        if (slot.privateMode) out.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        return new BaseInputConnection(this,false) {
            @Override public boolean commitText(CharSequence text, int cursor) {
                if (!closed) browser.imeCommitText(text.toString(),0);
                return true;
            }
            @Override public boolean setComposingText(CharSequence text,int cursor) {
                if (!closed) browser.imeSetComposition(text.toString(),text.length(),text.length());
                return true;
            }
            @Override public boolean finishComposingText() {
                if (!closed) browser.imeFinishComposingText(false);
                return true;
            }
            @Override public boolean sendKeyEvent(KeyEvent key) {
                if (!closed) browser.sendKeyEvent(key);
                return true;
            }
            @Override public boolean deleteSurroundingText(int before,int after) {
                for (int i = 0; i < Math.min(before,100); ++i) sendKey(KeyEvent.KEYCODE_DEL);
                for (int i = 0; i < Math.min(after,100); ++i) sendKey(KeyEvent.KEYCODE_FORWARD_DEL);
                return true;
            }
            private void sendKey(int code) {
                sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            }
        };
    }
    @Override public boolean onBeforeNavigate(CefriumBrowser b,CefriumNavigationRequest request) {
        if (!request.isForMainFrame() || EngineService.web(request.getUrl())) return false;
        if ("GET".equalsIgnoreCase(request.getMethod()))
            slot.external(request.getUrl(),request.hasGesture(),request.isRedirect());
        return true;
    }
    @Override public boolean onCreateWindow(CefriumBrowser opener,CefriumBrowser popup,String url,boolean gesture) {
        slot.openWindow(url,gesture);
        return false;
    }
    @Override public void onHttpAuthRequest(CefriumBrowser b,String host,String realm,int port,boolean proxy,
            CefriumBrowser.HttpAuthCallback callback) {
        if (proxy || closed) {
            callback.cancel();
            return;
        }
        slot.authenticate(host,null,(username,password) -> {
            if (closed || username == null || password == null) callback.cancel();
            else callback.proceed(username,password);
        });
    }
    @Override public void onLoadStart(CefriumBrowser b,String url) {
        forms.reset();
        tools.reset();
        loading = true;
        location.navigate();
        slot.event("start",url);
    }
    @Override public void onFullscreenChanged(CefriumBrowser b,boolean fullscreen) {
        slot.event("fullscreen",Boolean.toString(fullscreen));
    }
    @Override public void onTitleChanged(CefriumBrowser b,String title) { slot.event("title",title); }
    @Override public void onUrlChanged(CefriumBrowser b,String url) { slot.event("commit",url); }
    @Override public void onLoadingStateChanged(CefriumBrowser b,boolean active,boolean back,boolean forward) {
        if (!active && loading) {
            loading = false;
            removeCallbacks(repaint);
            postDelayed(repaint,100);
            location.ready();
            forms.open(b.getUrl(),tools);
            slot.event("finish",b.getUrl());
            byte[][] chain = com.cefrium.PageIdentity.certificate(b,b.getUrl());
            if (chain != null) slot.certificate(b.getUrl(),chain);
        }
    }
    @Override public void onProgressChanged(CefriumBrowser b,int value) { slot.event("progress",String.valueOf(value)); }
    @Override public void onScrollOffsetChanged(double x,double y) { slot.event("scroll",Integer.toString((int)y)); }
    static void listData(Context context,String requested,
            java.util.function.Consumer<java.util.Collection<String>> done) {
        if (!Cefrium.isInitialized() && !Cefrium.initialize(context)) {
            done.accept(null);
            return;
        }
        var profiles = profiles(context,requested);
        var values = new java.util.TreeSet<String>();
        int[] pending = {profiles.size()};
        if (profiles.isEmpty()) done.accept(values);
        for (var profile : profiles) profile.listSiteData(entries -> {
            if (entries != null) for (var entry : entries) values.add(entry.site);
            if (--pending[0] == 0) done.accept(values);
        });
    }

    private static java.util.List<CefriumProfile> profiles(Context context,String requested) {
        var profiles = new java.util.ArrayList<CefriumProfile>();
        if (requested == null || requested.isEmpty()) profiles.add(CefriumProfile.getDefault());
        for (String name : context.getSharedPreferences("vium_profiles",Context.MODE_PRIVATE).getAll().keySet())
            if (name.startsWith("vium-regular-") && (requested == null || requested.equals(name)))
                profiles.add(CefriumProfile.get(name));
        return profiles;
    }

    private static void clearCache(CefriumProfile profile,java.util.function.Consumer<Boolean> done) {
        var active = sessions.stream().filter(engine -> !engine.closed && !engine.slot.privateMode
                && java.util.Objects.equals(engine.activeProfile.getName(),profile.getName())).findFirst();
        var target = active.isPresent() ? active.get().browser : new CefriumBrowser(1,1,1f,profile);
        var handler = new android.os.Handler(android.os.Looper.getMainLooper());
        var completed = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.function.Consumer<Boolean> finish = ok -> {
            if (!completed.compareAndSet(false,true)) return;
            handler.removeCallbacksAndMessages(null);
            if (!active.isPresent()) target.close();
            done.accept(ok);
        };
        handler.postDelayed(() -> finish.accept(false),15000);
        try {
            target.executeDevToolsMethod("Network.clearBrowserCache","{}",(ok,result) ->
                    handler.post(() -> finish.accept(ok)));
        } catch (RuntimeException unavailable) {
            finish.accept(false);
        }
    }

    static void clearData(Context context,String scope,String host,String requested,java.util.function.Consumer<Boolean> done) {
        if (!Cefrium.isInitialized() && !Cefrium.initialize(context)) {
            done.accept(false);
            return;
        }
        var profiles = profiles(context,requested);
        if (profiles.isEmpty()) {
            done.accept(true);
            return;
        }
        int[] remaining = {profiles.size()};
        boolean[] cleared = {true};
        java.util.function.Consumer<Boolean> finished = ok -> {
            cleared[0] &= Boolean.TRUE.equals(ok);
            if (--remaining[0] == 0) done.accept(cleared[0]);
        };
        for (var profile : profiles) {
            if ("cache".equals(scope)) clearCache(profile,finished);
            else if (host != null) profile.clearSiteData(host,() -> finished.accept(true));
            else profile.listSiteData(sites -> {
                if (sites == null) { finished.accept(false); return; }
                Runnable cookies = () -> profile.getCookieManager().removeAllCookies(count ->
                        finished.accept(count != null && count >= 0));
                if (sites.isEmpty()) { cookies.run(); return; }
                int[] pending = {sites.size()};
                for (var site : sites) profile.clearSiteData(site.site,() -> {
                    if (--pending[0] == 0) cookies.run();
                });
            });
        }
    }

    void command(String action, Bundle data) {
        if ("load".equals(action) || "policies".equals(action))
            thirdParty = !slot.privateMode && data.getBoolean("thirdParty",false);
        String value = data.getString("value","");
        switch (action) {
            case "load":
                if (!EngineService.web(value)) return;
                browser.setJavaScriptEnabled(data.getBoolean("js",true));
                browser.setUserAgentOverride(data.getBoolean("desktop") ?
                        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36" : "");
                if (data.containsKey("post")) browser.postUrl(value,data.getByteArray("post"));
                else browser.loadUrl(value);
                break;
            case "policies": browser.setJavaScriptEnabled(data.getBoolean("js",true)); break;
            case "desktop":
                browser.setUserAgentOverride(data.getBoolean("desktop") ?
                        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36" : "");
                break;
            case "back": browser.goBack(); break;
            case "forward": browser.goForward(); break;
            case "reload": browser.reload(); break;
            case "stop": browser.stopLoading(); break;
            case "exit": browser.exitFullscreen(); break;
            case "mute": browser.setAudioMuted(data.getBoolean("muted")); break;
            case "active":
                browser.setPageVisible(slot.visible);
                if (slot.visible) location.wake();
                else location.reset();
                break;
            case "find":
                if (value.isEmpty()) browser.stopFinding(true);
                else browser.find(value, data.getBoolean("forward"),false,value.equals(query));
                query = value;
                break;
            case "script":
                if (data.getString("url","").equals(browser.getUrl()))
                    browser.evaluateJavaScript(value,result -> slot.event("script" + data.getInt("id"),result));
                break;
        }
    }
    void close() {
        closed = true;
        removeCallbacks(repaint);
        location.close();
        forms.reset();
        tools.reset();
        browser.close();
        sessions.remove(this);
        if (slot.privateMode && sessions.stream().noneMatch(engine -> slot.profile.equals(engine.slot.profile)))
            ephemeral.remove(slot.profile);
        for (var transfer : downloads.values()) transfer.file().delete();
        downloads.clear();
        latest = null;
    }
}
