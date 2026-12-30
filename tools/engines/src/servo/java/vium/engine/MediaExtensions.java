package vium.engine;

import android.content.Context;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

final class MediaExtensions {
    private final Engine host;
    private final ArrayDeque<String> pending = new ArrayDeque<>();
    private WebView player;
    private View full;
    private WebChromeClient.CustomViewCallback dismiss;
    private String token;
    private URI origin;
    private boolean loaded;
    private boolean active = true;
    private boolean muted;
    private boolean allowed;
    private static boolean profile;

    MediaExtensions(Engine host) { this.host = host; }

    static String script(Context context, String name) {
        try (var input = context.getAssets().open(name)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n=input.read(chunk)) >= 0) data.write(chunk,0,n);
            return data.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    void command(String url, String raw) {
        try {
            JSONArray message = new JSONArray(raw);
            String key = message.getString(0);
            if (key.length() > 64 || !key.matches("[a-zA-Z0-9]+")) return;
            URI page = URI.create(url);
            if (page.getHost() == null || page.getRawUserInfo()!=null || !EngineService.web(url)) return;
            if (player == null) {
                if (!active || !(host.getParent() instanceof FrameLayout group)) return;
                token = key;
                origin = page.resolve("/");
                create(group);
            }
            if (!key.equals(token) || !StreamSource.same(origin,page)) return;
            String op = message.getString(1);
            if ("rect".equals(op)) {
                layout(message);
                return;
            }
            if ("access".equals(op) && "com.widevine.alpha".equals(message.getString(3))) {
                int id = message.getInt(2);
                WebView instance = player;
                host.protectedMedia(url, ok -> {
                    if (instance != player) return;
                    if (!ok) {
                        reply(new JSONArray().put("reject").put(id).put("NotAllowedError").toString());
                        return;
                    }
                    allowed = true;
                    dispatch(raw);
                });
                return;
            }
            dispatch(raw);
        } catch (JSONException | RuntimeException e) {
            android.util.Log.w("ViumMedia","Media extension request failed",e);
            reset();
        }
    }

    private void create(FrameLayout group) {
        if (!profile) {
            WebView.setDataDirectorySuffix(host.workspace.mediaSuffix());
            profile = true;
        }
        player = new WebView(host.getContext()) {
            private MotionEvent start;
            private boolean scroll;
            private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();

            private boolean forward(MotionEvent event) {
                MotionEvent copy = MotionEvent.obtain(event);
                copy.offsetLocation(getLeft(),getTop());
                boolean handled = host.dispatchTouchEvent(copy);
                copy.recycle();
                return handled;
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if (start != null) start.recycle();
                    start = MotionEvent.obtain(event);
                    scroll = false;
                } else if (start != null && !scroll && action == MotionEvent.ACTION_MOVE) {
                    float dy = Math.abs(event.getY()-start.getY());
                    if (dy > slop && dy > Math.abs(event.getX()-start.getX())) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        scroll = true;
                        forward(start);
                    }
                }
                if (start != null && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
                    start.recycle();
                    start = null;
                }
                return scroll ? forward(event) : super.dispatchTouchEvent(event);
            }
        };
        WebView instance = player;
        var settings = instance.getSettings();
        if (host.workspace.incognito()) {
            instance.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            instance.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            settings.setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
            settings.setSaveFormData(false);
            android.webkit.CookieManager.getInstance().setAcceptCookie(false);
        }
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setJavaScriptEnabled(true);
        instance.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v,android.webkit.WebResourceRequest req) {
                return true;
            }
            @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail) {
                if (player == view) {
                    reply("[\"gone\"]");
                    reset();
                }
                return true;
            }
        });
        instance.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (player != instance || !active || full != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                full = view;
                dismiss = callback;
                group.addView(view,new FrameLayout.LayoutParams(-1,-1));
                host.mediaFullscreen(true);
            }
            @Override public void onHideCustomView() {
                if (player == instance) exitFullscreen();
            }
            @Override public void onPermissionRequest(PermissionRequest req) {
                String[] names = req.getResources();
                if (instance==player && allowed && active && names.length==1
                        && PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(names[0])
                        && StreamSource.same(origin,URI.create(req.getOrigin().toString()))) req.grant(names);
                else req.deny();
            }
            @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
                if (message.messageLevel()==android.webkit.ConsoleMessage.MessageLevel.ERROR)
                    android.util.Log.w("ViumMedia","Media runtime error at line "+message.lineNumber());
                return true;
            }
        });
        instance.addJavascriptInterface(new Object() {
            @JavascriptInterface public void emit(String json) {
                if (json == null || json.length()>262144) return;
                host.post(() -> {
                    if (player != instance) return;
                    if (json.equals("ready")) {
                        loaded = true;
                        status(active,muted);
                        while (!pending.isEmpty()) dispatch(pending.removeFirst());
                    } else reply(json);
                });
            }
        },"Channel");
        group.addView(instance,new FrameLayout.LayoutParams(1,1));
        String html = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<meta http-equiv=Content-Security-Policy content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src blob:\">"
                + "<style>html,body,video{margin:0;width:100%;height:100%;overflow:hidden;background:black}</style>"
                + "<body data-private='" + host.workspace.incognito() + "'><script>"
                + script(host.getContext(),"media-player.js") + "</script>";
        instance.loadDataWithBaseURL(origin.toString(),html,"text/html","UTF-8",null);
    }

    private void dispatch(String raw) {
        if (player == null) return;
        if (!loaded) {
            if (pending.size()<64) pending.addLast(raw);
            else {reply("[\"gone\"]");reset();}
            return;
        }
        player.evaluateJavascript("receive("+JSONObject.quote(raw)+")",null);
    }

    private void reply(String data) {
        String js = "globalThis.__viumMediaReply?.("+JSONObject.quote(token)+","+JSONObject.quote(data)+")";
        host.evaluate(js,v -> {});
    }

    private void layout(JSONArray a) throws JSONException {
        double scale = host.getWidth()/Math.max(1,a.getDouble(6));
        int width = Math.min(host.getWidth(),Math.max(1,(int)Math.round(a.getDouble(4)*scale)));
        int height = Math.min(host.getHeight(),Math.max(1,(int)Math.round(a.getDouble(5)*scale)));
        int x = (int)Math.round(a.getDouble(2)*scale);
        int y = (int)Math.round(a.getDouble(3)*scale);
        if (x > 0 && x < host.getWidth()) width = Math.min(width,host.getWidth()-x);
        var old = (FrameLayout.LayoutParams)player.getLayoutParams();
        if (old.width == width && old.height == height && old.leftMargin == x && old.topMargin == y) return;
        var params = new FrameLayout.LayoutParams(width,height);
        params.leftMargin = x;
        params.topMargin = y;
        player.setLayoutParams(params);
    }

    void status(boolean visible, boolean silent) {
        active = visible;
        muted = silent;
        if (!visible) exitFullscreen();
        if (player == null || !loaded) return;
        player.evaluateJavascript("visibility("+visible+","+silent+")",null);
    }

    boolean exitFullscreen() {
        if (full == null) return false;
        var callback = dismiss;
        View view = full;
        dismiss = null;
        full = null;
        if (view.getParent() instanceof ViewGroup group) group.removeView(view);
        callback.onCustomViewHidden();
        host.mediaFullscreen(false);
        return true;
    }

    void clearCache() {
        if (player != null) player.clearCache(true);
    }

    void reset() {
        exitFullscreen();
        pending.clear();
        loaded = false;
        allowed = false;
        if (player != null) {
            if (player.getParent() instanceof ViewGroup group) group.removeView(player);
            if (host.workspace.incognito()) {
                player.clearHistory();
                player.clearCache(true);
                android.webkit.WebStorage.getInstance().deleteAllData();
                android.webkit.CookieManager.getInstance().removeAllCookies(null);
            }
            player.removeJavascriptInterface("Channel");
            player.destroy();
            player = null;
        }
        token = null;
        origin = null;
    }
}
