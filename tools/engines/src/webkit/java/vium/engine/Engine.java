package vium.engine;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import org.wpewebkit.wpeview.*;

final class Engine extends WebViewClient {
    private static final java.util.Map<String,WebContext> privateContexts = new java.util.HashMap<>();
    private static final java.util.Set<Engine> sessions = new java.util.HashSet<>();
    private final WebContext webContext;
    private final WebView page;

    static void listData(Context context,String requested,
            java.util.function.Consumer<java.util.Collection<String>> done) {
        var active = sessions.stream().filter(engine -> !engine.slot.privateMode && !engine.closed).findFirst();
        var regular = active.isPresent() ? active.get().webContext : new WebContext(context,false,false);
        var types = java.util.EnumSet.complementOf(java.util.EnumSet.of(WebsiteDataType.Cache,WebsiteDataType.HSTS));
        regular.listSiteData(types,entries -> {
            if (!active.isPresent()) regular.destroy();
            done.accept(entries);
        });
    }

    static void clearData(Context context,String scope,String host,String requested,java.util.function.Consumer<Boolean> done) {
        if (requested != null && !requested.isEmpty()) {
            done.accept(false);
            return;
        }
        var contexts = new java.util.HashSet<WebContext>();
        for (var engine : sessions) if (!engine.slot.privateMode) contexts.add(engine.webContext);
        WebContext temporary = contexts.isEmpty() ? new WebContext(context,false,false) : null;
        if (temporary != null) contexts.add(temporary);
        var types = "cache".equals(scope) ? java.util.EnumSet.of(WebsiteDataType.Cache)
                : java.util.EnumSet.complementOf(java.util.EnumSet.of(WebsiteDataType.Cache,WebsiteDataType.HSTS));
        int[] pending = {contexts.size()};
        boolean[] success = {true};
        WPECallback<Boolean> complete = cleared -> {
            success[0] &= Boolean.TRUE.equals(cleared);
            if (--pending[0] == 0) {
                if (temporary != null) temporary.destroy();
                done.accept(success[0]);
            }
        };
        for (var target : contexts) {
            if (host != null) target.clearWebsiteDataForSite("https://" + host + "/",types,complete);
            else target.clearWebsiteData(types,complete);
        }
    }
    private final EngineService.Slot slot;
    private final String agent;
    private final java.util.IdentityHashMap<HttpAuthHandler,Integer> authentication = new java.util.IdentityHashMap<>();
    private final PageTools tools;
    private final java.util.IdentityHashMap<WPEPermissionRequest,Integer> requests = new java.util.IdentityHashMap<>();
    private final java.util.HashSet<WPEDownload> downloads = new java.util.HashSet<>();
    private int navigation;
    private boolean closed;
    private String pending;
    private String failed;
    private String committed;

    Engine(Context context, EngineService.Slot slot) {
        this.slot = slot;
        webContext = slot.privateMode
                ? privateContexts.computeIfAbsent(slot.profile,key -> new WebContext(context,false,true))
                : new WebContext(context,false,false);
        if (slot.privateMode && !webContext.isEphemeralSession()) throw new SecurityException();
        page = new WebView(context,webContext);
        if (slot.privateMode) {
            page.getSettings().setPersonalizedLearningEnabled(false);
            page.getSettings().setAutofillMode(WebSettings.AUTOFILL_OFF);
        }
        sessions.add(this);
        page.setWebChromeClient(new Chrome());
        page.setWebViewClient(this);
        if (page.getPage() != null) page.getPage().setEmbeddedVisible(slot.visible);
        page.getSettings().setAllowFileAccessFromFileURLs(false);
        page.getSettings().setAllowUniversalAccessFromFileURLs(false);
        page.getSettings().setMediaPlaybackRequiresUserGesture(true);
        agent = page.getSettings().getUserAgentString();
        tools = new PageTools(slot,(script,reply) ->
                page.callAsyncJavascriptFunction("return ("+script+"\n)", "vium.forms",reply::accept));
        slot.tools = tools;
        if (page.getPage() != null) page.getPage().setFormListener(tools::message);
        page.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob) -> {
            if (pending != null && r>l && b>t) page.post(this::flush);
        });
    }
    View view() { return page; }
    private android.net.ProxyInfo currentProxy;

    private void updateProxy() {
        var network = page.getContext().getSystemService(android.net.ConnectivityManager.class);
        var proxy = network == null ? null : network.getDefaultProxy();
        if (proxy != null && (!proxy.isValid() || !android.net.Uri.EMPTY.equals(proxy.getPacFileUrl())
                || proxy.getHost() == null || proxy.getPort() < 1)) proxy = null;
        if (java.util.Objects.equals(proxy, currentProxy)) return;
        if (proxy == null) {
            page.setNetworkProxy(null, "");
        } else {
            try {
                var uri = new java.net.URI("http", null, proxy.getHost(), proxy.getPort(), null, null, null);
                var bypass = new java.util.ArrayList<String>(java.util.List.of("localhost", "127.0.0.1", "::1"));
                for (String host : proxy.getExclusionList()) {
                    if (!host.isEmpty()) bypass.add(host);
                }
                page.setNetworkProxy(uri.toASCIIString(), String.join(",", bypass));
            } catch (java.net.URISyntaxException error) {
                page.setNetworkProxy(null, "");
                proxy = null;
            }
        }
        currentProxy = proxy;
    }

    private void flush() {
        if (closed || pending == null || !page.isAttachedToWindow() || page.getWidth() == 0 || page.getHeight() == 0) return;
        String url = pending;
        pending = null;
        updateProxy();
        page.loadUrl(url);
    }
    @Override public boolean shouldOverrideUrlLoading(WebView view,WPEResourceRequest request) {
        if (!request.isForMainFrame()) return false;
        String url = request.getUrl().toString();
        if (EngineService.web(url)) return false;
        if ("GET".equalsIgnoreCase(request.getMethod())) slot.external(url,request.hasGesture(),request.isRedirect());
        return true;
    }
    @Override public void onPageStarted(WebView v, String url) {
        navigation++;
        if (url.equals(failed)) return;
        failed = null;
        page.stopCapture();
        tools.reset();
        committed = null;
        slot.event("start",url);
    }
    @Override public void onReceivedHttpAuthRequest(WebView view,HttpAuthHandler handler,String host,String realm) {
        int id = slot.authenticate(host,null,(username,password) -> {
            authentication.remove(handler);
            if (username == null || password == null || closed) handler.cancel();
            else handler.proceed(username,password);
        });
        if (id != 0) authentication.put(handler,id);
    }

    @Override public void onHttpAuthRequestCanceled(WebView view,HttpAuthHandler handler) {
        Integer id = authentication.remove(handler);
        if (id != null) slot.withdraw(id);
    }

    @Override public void onReceivedError(WebView view,WPEResourceRequest request,WPEResourceError error) {
        if (closed || !request.isForMainFrame()) return;
        navigation++;
        failed = request.getUrl().toString();
        tools.reset();
        slot.event("error",failed);
    }

    @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
        if (closed || view != page || url.equals(failed) || !EngineService.web(url)) return;
        if (url.equals(committed)) return;
        committed = url;
        slot.event("commit", url);
    }

    @Override public void onPageFinished(WebView v, String url) {
        if (url.equals(failed)) return;
        if (!EngineService.web(url) || closed) return;
        int epoch = navigation;
        String nonce = java.util.UUID.randomUUID().toString().replace("-","");
        String script = String.format(java.util.Locale.ROOT,"""
                (() => {
                  const root=document.documentElement;
                  if (!root || location.href !== %s) return;
                  const key = '%s';
                  const paint = () => {
                    if (location.href !== %s) return;
                    root[key]=true;
                  };
                  requestAnimationFrame(paint);
                })()
                """,org.json.JSONObject.quote(url),nonce,org.json.JSONObject.quote(url));
        page.evaluateJavascript(script, ignored -> waitForFrame(url,nonce,epoch,0));
    }
    private void waitForFrame(String url,String nonce,int epoch,int attempts) {
        if (closed || epoch != navigation || !url.equals(page.getUrl())) return;
        page.postDelayed(() -> {
            if (closed || epoch != navigation || !url.equals(page.getUrl())) return;
            page.evaluateJavascript("document.documentElement['"+nonce+"'] === true", painted -> {
                if (closed || epoch != navigation || !url.equals(page.getUrl())) return;
                if (!"true".equals(painted)) {
                    if (attempts < 60) waitForFrame(url,nonce,epoch,attempts+1);
                    else slot.event("error",url);
                    return;
                }
                page.evaluateJavascript("delete document.documentElement['"+nonce+"']", ignored -> {});
                doUpdateVisitedHistory(page, url, false);
                var certificate = page.getCertificate();
                if (certificate != null) slot.certificate(url,certificate.getX509Certificate());
                slot.event("title",page.getTitle());
                tools.attach(url);
                slot.event("finish",url);
                slot.snapshot();
            });
        },60);
    }
    @Override public void onWebProcessTerminated(WebView view,int reason) {
        if (!closed) slot.event("failure","");
    }

    @Override public void onDownloadStart(WebView view,WPEDownload item) {
        String url = item.getUrl().toString();
        if (closed || !slot.visible || downloads.size() >= 4 || !EngineService.web(url)) {
            item.cancel();
            return;
        }
        var file = new java.io.File(page.getContext().getCacheDir(),"download-"+java.util.UUID.randomUUID());
        downloads.add(item);
        slot.transfer(true);
        item.start(file,new WPEDownload.Listener() {
            @Override public void onProgress(WPEDownload item,long received,long total) {}
            @Override public void onFailed(WPEDownload item,int code,String description) {
                if (downloads.remove(item)) slot.transfer(false);
                file.delete();
            }
            @Override public void onFinished(WPEDownload item) {
                if (!downloads.remove(item)) return;
                try {
                    String name = item.getSuggestedFileName().replaceAll("[\\\\/\"\\r\\n]","_");
                    if (!closed) slot.download(url,"attachment; filename=\""+name+"\"",item.getMimeType(),
                            file.length(),new java.io.FileInputStream(file),true);
                } catch (java.io.IOException error) {
                    android.util.Log.w("ViumEngine","Cannot open WebKit download",error);
                } finally {
                    slot.transfer(false);
                    file.delete();
                }
            }
        });
    }

    private final java.util.Set<WebView> popups = new java.util.HashSet<>();

    private void disposePopup(WebView window) {
        if (popups.remove(window)) window.destroy();
    }

    private final class Chrome extends WebChromeClient {
        @Override public WebView onCreateWindow(WebView view,boolean gesture) {
            if (closed || !slot.visible || !gesture || !popups.isEmpty()) return null;
            WebView popup = new WebView(view.getContext(),view);
            popups.add(popup);
            popup.setWebViewClient(new WebViewClient() {
                private boolean handled;
                @Override public boolean shouldOverrideUrlLoading(WebView child,WPEResourceRequest request) {
                    if (!request.isForMainFrame()) return true;
                    if (!handled && !closed && "GET".equalsIgnoreCase(request.getMethod()))
                        slot.openWindow(request.getUrl().toString(),true);
                    handled = true;
                    page.post(() -> disposePopup(child));
                    return true;
                }
            });
            page.postDelayed(() -> disposePopup(popup),5000);
            return popup;
        }
        @Override public void onEnterFullscreen(WebView view) { slot.event("fullscreen","true"); }
        @Override public void onExitFullscreen(WebView view) { slot.event("fullscreen","false"); }

        @Override public void onPermissionRequest(WebView view,WPEPermissionRequest request) {
            var kinds = new java.util.ArrayList<String>();
            for (String resource : request.getResources()) {
                switch (resource) {
                    case WPEPermissionRequest.RESOURCE_LOCATION: kinds.add("LOCATION");break;
                    case WPEPermissionRequest.RESOURCE_VIDEO_CAPTURE: kinds.add("CAMERA");break;
                    case WPEPermissionRequest.RESOURCE_AUDIO_CAPTURE: kinds.add("MICROPHONE");break;
                    default: request.deny();return;
                }
            }
            if (kinds.isEmpty() || !slot.visible || closed) {request.deny();return;}
            int epoch = navigation;
            requests.put(request,0);
            int id = slot.permission(request.getOrigin().toString(),kinds.toArray(new String[0]),allowed -> {
                if (requests.remove(request) == null) return;
                if (allowed && slot.visible && !closed && epoch == navigation) request.grant();
                else request.deny();
            });
            requests.replace(request,id);
        }

        @Override public void onPermissionRequestCanceled(WebView view,WPEPermissionRequest request) {
            Integer id = requests.remove(request);
            if (id != null) slot.withdraw(id);
        }

        @Override public boolean onShowFileChooser(WebView view,FileChooserParams params,WPECallback<String[]> reply) {
            slot.files(params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE,false,params.getAcceptTypes(),files -> {
                if (files == null) {reply.onResult(null);return;}
                String[] paths = new String[files.length];
                for (int i=0;i<files.length;i++) paths[i] = files[i].getAbsolutePath();
                reply.onResult(paths);
            });
            return true;
        }

        @Override public void onReceivedTitle(WebView v, String title) { slot.event("title",title); }
        @Override public void onProgressChanged(WebView v, int value) { slot.event("progress",Integer.toString(value)); }
        private boolean dialog(String kind,String url,String message,String initial,WPEJsResult result) {
            slot.dialog(kind,url,message,initial,r -> {
                if (r == null) result.cancel();
                else if (result instanceof WPEJsPromptResult prompt) prompt.confirm(r);
                else result.confirm();
            });
            return true;
        }
        @Override public boolean onJsAlert(WebView v,String url,String message,WPEJsResult result) {
            return dialog("ALERT",url,message,null,result);
        }
        @Override public boolean onJsConfirm(WebView v,String url,String message,WPEJsResult result) {
            return dialog("CONFIRM",url,message,null,result);
        }
        @Override public boolean onJsPrompt(WebView v,String url,String message,String initial,WPEJsPromptResult result) {
            return dialog("PROMPT",url,message,initial,result);
        }

    }

    void command(String action, Bundle data) {
        String value = data.getString("value","");
        if (action.equals("policies") || action.equals("load")) {
            page.getSettings().setJavaScriptEnabled(data.getBoolean("js",true));
            boolean allow = !slot.privateMode && data.getBoolean("thirdParty",false);
            webContext.getCookieManager().setCookieAcceptPolicy(allow
                    ? CookieManager.CookieAcceptPolicy.AcceptAlways : CookieManager.CookieAcceptPolicy.AcceptNoThirdParty);
        }
        if (action.equals("desktop") || action.equals("load")) {
            page.getSettings().setUserAgentString(data.getBoolean("desktop")
                    ? "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15" : agent);
        }
        switch (action) {
            case "load":
                if (EngineService.web(value)) {
                    failed = null;
                    pending = value;
                    page.post(this::flush);
                } else slot.event("error",value);
                break;
            case "back": page.goBack(); break;
            case "forward": page.goForward(); break;
            case "reload":
                updateProxy();
                failed = null;
                if (data.getBoolean("bypassCache")) page.reloadBypassingCache();
                else page.reload();
                break;
            case "stop": pending = null; page.stopLoading(); break;
            case "find": tools.find(value,data.getBoolean("forward")); break;
            case "active":
                if (page.getPage() != null) page.getPage().setEmbeddedVisible(slot.visible);
                if (!slot.visible) page.stopCapture();
                break;
            case "mute": page.setAudioMuted(data.getBoolean("muted")); break;
            case "exit": page.exitFullscreen(); break;
            case "script":
                if (data.getString("url","").equals(page.getUrl()))
                    page.evaluateJavascript(value, result -> slot.event("script" + data.getInt("id"),result));
                break;
        }
    }
    void close() {
        closed = true;
        tools.reset();
        for (var item : new java.util.ArrayList<>(downloads)) item.cancel();
        for (var request : new java.util.ArrayList<>(requests.keySet())) {
            slot.withdraw(requests.remove(request));
            request.deny();
        }
        for (var popup : new java.util.ArrayList<>(popups)) disposePopup(popup);
        page.stopCapture();
        if (page.getPage() != null) page.getPage().setFormListener(null);
        page.destroy();
        sessions.remove(this);
        if (sessions.stream().noneMatch(engine -> engine.webContext == webContext)) {
            if (slot.privateMode) privateContexts.remove(slot.profile);
            webContext.destroy();
        }
    }
}
