package vium.engine;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.view.ContextThemeWrapper;
import android.view.SurfaceControlViewHost;


import java.util.HashMap;
import java.util.Map;

public class EngineService extends Service {
    private final Map<IBinder, Slot> pages = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper(), this::receive);
    private final Messenger channel = new Messenger(handler);

    @Override public IBinder onBind(Intent intent) { return channel.getBinder(); }

    protected boolean canAttachPage() { return true; }

    private static byte[] hostCertificate() {
        return android.util.Base64.decode("DxblSRRa2OtPqi1gdmkpTLlaURQRZzKWYWAI5JdfUuE=", 0);
    }

    private boolean receive(Message msg) {
        if (msg.replyTo == null || !"vium.browser".equals(getPackageManager().getNameForUid(msg.sendingUid))
                || !getPackageManager().hasSigningCertificate(msg.sendingUid, hostCertificate(), PackageManager.CERT_INPUT_SHA256)) return true;
        var key = msg.replyTo.getBinder();
        Bundle data = msg.getData();
        String action = data.getString("action", "");
        try {
            if (action.equals("listData")) {
                Messenger receiver = msg.replyTo;
                String profile = data.getString("storageProfile");
                if (profile != null && !profile.isEmpty() && !profile.matches("vium-regular-[0-9a-f-]{36}"))
                    return true;
                java.util.function.Consumer<java.util.Collection<String>> reply = entries -> {
                    Message response = Message.obtain();
                    if (entries != null) {
                        var values = new java.util.ArrayList<String>();
                        int remaining = 96000;
                        for (String entry : entries) {
                            if (entry == null || entry.length() > 512) continue;
                            remaining -= entry.length() + 8;
                            if (remaining < 0) break;
                            values.add(entry);
                        }
                        response.getData().putStringArrayList("sites",values);
                        response.arg1 = 1;
                    }
                    try { receiver.send(response); } catch (RemoteException ignored) {}
                };
                try { Engine.listData(getApplicationContext(),profile,reply); }
                catch (RuntimeException | LinkageError unavailable) { reply.accept(null); }
            } else if (action.equals("clearData")) {
                Messenger receiver = msg.replyTo;
                String scope = data.getString("scope","");
                String host = data.getString("host");
                String profile = data.getString("storageProfile");
                var delivered = new java.util.concurrent.atomic.AtomicBoolean();
                java.util.function.Consumer<Boolean> reply = ok -> {
                    if (!delivered.compareAndSet(false,true)) return;
                    Message response = Message.obtain();
                    response.arg1 = Boolean.TRUE.equals(ok) ? 1 : 0;
                    try { receiver.send(response); } catch (RemoteException ignored) {}
                };
                if (!("cache".equals(scope) || "sites".equals(scope) || "site".equals(scope))
                        || (profile != null && !profile.isEmpty() && !profile.matches("vium-regular-[0-9a-f-]{36}"))
                        || ("site".equals(scope) != (host != null))
                        || (host != null && (host.length() > 253
                                || !host.matches("[a-z0-9-]+([.][a-z0-9-]+)*")))) {
                    reply.accept(false);
                    return true;
                }
                try { Engine.clearData(getApplicationContext(),scope,host,profile,reply); }
                catch (RuntimeException | LinkageError unavailable) { reply.accept(false); }
            } else if (action.equals("close")) close(key);
            else if (action.equals("attach")) {
                Slot slot = pages.get(key);
                if (slot == null) {
                    if (!canAttachPage()) {
                        Message busy = Message.obtain();
                        busy.getData().putString("event","retiring");
                        msg.replyTo.send(busy);
                        return true;
                    }
                    slot = new Slot(msg.replyTo);
                    pages.put(key, slot);
                    key.linkToDeath(slot, 0);
                }
                slot.attach(data);
            } else {
                Slot slot = pages.get(key);
                if (slot != null) slot.handle(action, data);
                else if ("response".equals(action)) Slot.dispose(data);
            }
        } catch (Exception | LinkageError failure) {
            android.util.Log.e("ViumEngine", "Engine command failed", failure);
            var slot = pages.get(key);
            if (slot != null) slot.emit("failure", new Bundle());
            close(key);
        }
        return true;
    }

    private void close(IBinder key) {
        var slot = pages.remove(key);
        if (slot == null) return;
        try { key.unlinkToDeath(slot,0); } catch (java.util.NoSuchElementException ignored) {}
        slot.destroy();
        if (slot.host != null) slot.host.release();
        if (slot.engine != null) slot.engine.close();
        slot.engine = null;
        slot.host = null;
        slot.container = null;
    }

    @Override public void onDestroy() {
        for (var key : pages.keySet().toArray(new IBinder[0])) close(key);
        super.onDestroy();
    }

    final class Slot implements IBinder.DeathRecipient {
        final Messenger client;
        Engine engine;
        SurfaceControlViewHost host;
        IBinder token;
        Slot(Messenger client) { this.client = client; }

        final java.util.Map<Integer,java.util.function.Consumer<Bundle>> pending = new HashMap<>();
        int sequence;
        int document;
        boolean visible = true;
        String profile;
        boolean privateMode;
        java.io.File scratch = getCacheDir();
        boolean isolated;
        void external(String url,boolean gesture,boolean redirect) {
            if (!visible || !gesture || redirect || url == null || url.length() > 8192) return;
            var data = new Bundle();
            data.putString("value",url);
            emit("external",data);
        }
        void openWindow(String url,boolean gesture) {
            if (!visible || !web(url)) return;
            Bundle request = new Bundle();
            request.putString("value",url);
            request.putBoolean("gesture",gesture);
            emit("window",request);
        }
        android.widget.FrameLayout container;
        Runnable thumbnail;
        final java.util.List<java.io.File> uploads = new java.util.ArrayList<>();
        final java.util.Set<android.os.ParcelFileDescriptor> writes = java.util.concurrent.ConcurrentHashMap.newKeySet();
        PageTools tools;
        java.util.function.Consumer<Bundle> nativeFill;
        String autofill;
        String login;

        void handle(String action,Bundle args) {
            if (action.equals("response")) {
                var callback = pending.remove(args.getInt("id"));
                if (callback != null) callback.accept(args);
                else dispose(args);
                return;
            }
            if (action.equals("cancelRequests")) {
                cancelRequests();
                return;
            }
            if (action.equals("load")) {
                autofill = privateMode ? null : args.getString("autofill");
                login = privateMode ? null : args.getString("login");
            }
            if (action.equals("active")) {
                visible = args.getBoolean("active");
                if (!visible && thumbnail != null) handler.removeCallbacks(thumbnail);
            }
            if (privateMode && action.equals("fill")) return;
            if (action.equals("fill") && nativeFill != null) nativeFill.accept(args);
            else if (action.equals("fill") && tools != null) tools.fill(args);
            else engine.command(action,args);
        }

        static void dispose(Bundle args) {
            java.util.ArrayList<android.os.ParcelFileDescriptor> descriptors = args.getParcelableArrayList("files");
            if (descriptors == null) return;
            for (var file : descriptors) try { file.close(); } catch (java.io.IOException ignored) {}
        }

        int request(String type, Bundle data, java.util.function.Consumer<Bundle> reply) {
            if (!visible || pages.get(client.getBinder()) != this) {
                reply.accept(new Bundle());
                return 0;
            }
            int id = ++sequence;
            pending.put(id,reply);
            data.putInt("id",id);
            emit(type,data);
            return id;
        }
        void withdraw(int id) {
            if (pending.remove(id) == null) return;
            var b = new Bundle();
            b.putInt("id",id);
            emit("withdraw",b);
        }
        void cancelRequests() {
            document++;
            var callbacks = new java.util.ArrayList<>(pending.values());
            pending.clear();
            for (var callback : callbacks) callback.accept(new Bundle());
        }
        void destroy() {
            cancelRequests();
            if (thumbnail != null) handler.removeCallbacks(thumbnail);
            for (var file : uploads) deleteUpload(file);
            uploads.clear();
        }
        int permission(String origin, String[] kinds, java.util.function.Consumer<Boolean> reply) {
            var b = new Bundle();
            b.putString("origin",origin);
            b.putStringArray("kinds",kinds);
            return request("permission",b,r -> reply.accept(r.getBoolean("allow")));
        }
        int authenticate(String host,String address,java.util.function.BiConsumer<String,String> callback) {
            var data = new Bundle();
            data.putString("host",host);
            if (address != null) data.putString("address",address);
            return request("auth",data,reply ->
                    callback.accept(reply.getString("username"),reply.getString("password")));
        }
        void dialog(String kind,String origin,String message,String initial,java.util.function.Consumer<String> reply) {
            if ((message != null && message.length() > 32000) || (initial != null && initial.length() > 32000)) {
                reply.accept(null);
                return;
            }
            Bundle b = new Bundle();
            b.putString("kind",kind);
            b.putString("origin",origin);
            b.putString("message",message);
            b.putString("initial",initial);
            request("dialog",b,r -> reply.accept(r.getString("value")));
        }
        void deleteUpload(java.io.File file) {
            file.delete();
            file.getParentFile().delete();
        }
        void files(boolean multiple,boolean capture,String[] types,java.util.function.Consumer<java.io.File[]> reply) {
            Bundle b = new Bundle();
            b.putBoolean("multiple",multiple);
            b.putBoolean("capture",capture);
            if (types != null && types.length <= 64 && java.util.Arrays.toString(types).length() < 4096)
                b.putStringArray("types",types);
            request("files",b,r -> {
                java.util.ArrayList<android.os.ParcelFileDescriptor> descriptors = r.getParcelableArrayList("files");
                var names = r.getStringArrayList("names");
                if (descriptors == null || names == null || descriptors.isEmpty() || descriptors.size()!=names.size()) {
                    dispose(r);
                    reply.accept(null);
                    return;
                }
                int page = document;
                new Thread(() -> {
                    var copied = new java.util.ArrayList<java.io.File>();
                    boolean complete = false;
                    try {
                        for (int i = 0; i < names.size(); i++) {
                            String name = names.get(i).replaceAll("[/\\\\\\p{Cntrl}]", "_");
                            if (name.trim().isEmpty() || name.equals(".") || name.equals("..")) name = "upload";
                            var dir = new java.io.File(scratch,"selection-" + java.util.UUID.randomUUID());
                            if (!dir.mkdir()) throw new java.io.IOException();
                            var file = new java.io.File(dir,name);
                            copied.add(file);
                            try (var in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptors.get(i));
                                    var out = new java.io.FileOutputStream(file)) {
                                byte[] bytes = new byte[65536];
                                int n;
                                while ((n = in.read(bytes)) != -1) {
                                    if (dir.getUsableSpace() < 16777216) throw new java.io.IOException();
                                    out.write(bytes,0,n);
                                }
                            }
                        }
                        complete = true;
                    } catch (RuntimeException | java.io.IOException failure) {
                        android.util.Log.w("ViumEngine","Cannot open selection");
                    } finally { dispose(r); }
                    boolean ok = complete;
                    handler.post(() -> {
                        if (!ok || page != document) {
                            for (var file : copied) deleteUpload(file);
                            if (page == document) reply.accept(null);
                        } else {
                            uploads.addAll(copied);
                            reply.accept(copied.toArray(new java.io.File[0]));
                        }
                    });
                },"ViumSelectedFiles").start();
            });
        }
        private int activeDownloads;

        void transfer(boolean started) {
            activeDownloads = Math.max(0,activeDownloads + (started ? 1 : -1));
            var data = new Bundle();
            data.putInt("count",activeDownloads);
            emit("downloads",data);
        }

        void download(String url,String disposition,String mime,long length,java.io.InputStream input) {
            download(url,disposition,mime,length,input,false);
        }

        void download(String url,String disposition,String mime,long length,java.io.InputStream input,boolean reserved) {
            if (input == null) return;
            try {
                if (!web(url) || (!visible && !(reserved && activeDownloads > 0)) || writes.size() >= 4 || pages.get(client.getBinder()) != this)
                    throw new java.io.IOException();
                var pipe = android.os.ParcelFileDescriptor.createPipe();
                Bundle b = new Bundle();
                b.putString("url",url);
                if (disposition != null && disposition.length() < 4096) b.putString("disposition",disposition);
                if (mime != null && mime.length() < 512) b.putString("mime",mime);
                b.putLong("length",length);
                b.putParcelable("body",pipe[0]);
                b.putBoolean("framed",true);
                b.putBoolean("continuing",reserved && activeDownloads > 0);
                emit("download",b);
                pipe[0].close();
                writes.add(pipe[1]);
                transfer(true);
                new Thread(() -> {
                    try (input; var output = new java.io.DataOutputStream(new java.io.BufferedOutputStream(
                            new android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]),65536))) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = input.read(buf)) != -1) {
                            if (n == 0) continue;
                            output.writeInt(n);
                            output.write(buf,0,n);
                        }
                        output.writeInt(0);
                        output.flush();
                    } catch (RuntimeException | java.io.IOException failure) {
                        android.util.Log.w("ViumEngine","Download stream interrupted");
                    } finally { writes.remove(pipe[1]); handler.post(() -> transfer(false)); }
                },"ViumDownload").start();
            } catch (java.io.IOException failure) {
                try { input.close(); } catch (java.io.IOException ignored) {}
            }
        }
        android.view.View pixels(android.view.View v) {
            if (v instanceof android.view.TextureView || v instanceof android.view.SurfaceView) return v;
            if (v instanceof android.view.ViewGroup group) {
                for (int i=0; i<group.getChildCount(); ++i) {
                    var child = pixels(group.getChildAt(i));
                    if (child != null && child.getWidth() > 0 && child.isShown()) return child;
                }
            }
            return null;
        }
        void snapshot() {
            if (privateMode || !visible || pages.get(client.getBinder()) != this) return;
            if (thumbnail != null) handler.removeCallbacks(thumbnail);
            int page = document;
            thumbnail = () -> {
                if (page != document || !visible || engine == null || container == null) return;
                int width = container.getWidth(), height = container.getHeight();
                if (width <= 0 || height <= 0) return;
                float factor = Math.min(1f,360f/Math.max(width,height));
                var image = android.graphics.Bitmap.createBitmap(Math.max(1,Math.round(width*factor)),
                        Math.max(1,Math.round(height*factor)),android.graphics.Bitmap.Config.ARGB_8888);
                Runnable done = () -> {
                    if (document != page || !visible || privateMode || engine == null) return;
                    var b = new Bundle();
                    b.putParcelable("bitmap",image);
                    emit("thumbnail",b);
                };
                try {
                    var target = pixels(container);
                    if (target instanceof android.view.SurfaceView v) {
                        android.view.PixelCopy.request(v,image,result -> {
                            if (result == android.view.PixelCopy.SUCCESS) done.run();
                        },handler);
                    } else if (target instanceof android.view.TextureView v) {
                        if (v.isAvailable() && v.getBitmap(image) != null) done.run();
                    } else {
                        var canvas = new android.graphics.Canvas(image);
                        canvas.scale(factor,factor);
                        container.draw(canvas);
                        done.run();
                    }
                } catch (RuntimeException unavailable) { return; }
            };
            handler.postDelayed(thumbnail,450);
        }

        void attach(Bundle data) {
            String requested = data.getString("profile");
            boolean incognito = data.getBoolean("private");
            if (engine == null) {
                profile = requested;
                privateMode = incognito;
                boolean supported = getPackageName().equals("vium.engine.gecko")
                        || getPackageName().equals("vium.engine.chromium")
                        || (incognito && (getPackageName().equals("vium.engine.webkit")
                                || getPackageName().equals("vium.engine.servo")));
                if (profile != null && (!supported
                        || profile.isEmpty() || profile.length() > 256)) throw new SecurityException();
                if (incognito && (profile == null || !profile.matches("vium-private-[0-9a-f-]{36}")))
                    throw new SecurityException();
                if (!incognito && profile != null && !profile.matches("vium-regular-[0-9a-f-]{36}"))
                    throw new SecurityException();
                isolated = profile != null;
            } else if (!java.util.Objects.equals(requested,profile) || incognito != privateMode) {
                throw new SecurityException();
            }
            var display = getSystemService(android.hardware.display.DisplayManager.class)
                    .getDisplay(data.getInt("display"));
            IBinder next = data.getBinder("token");
            int w = data.getInt("width"), h = data.getInt("height");
            if (next == null || display == null || w < 1 || h < 1 || w > 16384 || h > 16384)
                throw new IllegalArgumentException("Invalid host");
            if (host == null || token != next) {
                if (host != null) host.release();
                token = next;
                Context context = new ContextThemeWrapper(createDisplayContext(display),
                        android.R.style.Theme_Material_Light_NoActionBar);
                if (engine == null) {
                    engine = new Engine(context, this);
                    container = new android.widget.FrameLayout(context) {
                        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) event("touch","");
                            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                                event("settled","");
                                snapshot();
                                if (tools != null) tools.touch();
                            }
                            return super.dispatchTouchEvent(e);
                        }
                    };
                    if (privateMode) {
                        container.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                        container.setImportantForContentCapture(android.view.View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
                        container.setSaveFromParentEnabled(false);
                    }
                    container.addView(engine.view(), -1, -1);
                }
                host = new SurfaceControlViewHost(context, display, next);
                host.setView(container, w, h);
            } else host.relayout(w, h);
            var surface = host.getSurfacePackage();
            Bundle b = new Bundle();
            if (isolated) {
                b.putString("profile",profile);
                b.putBoolean("private",privateMode);
            }
            b.putParcelable("surface", surface);
            emit("surface", b);
            if (surface != null) surface.release();
        }
        @Override public void binderDied() { handler.post(() -> close(client.getBinder())); }
        void emit(String event, Bundle data) {
            if (pages.get(client.getBinder()) != this) return;
            Message msg = Message.obtain();
            data.putString("event",event);
            msg.setData(data);
            try { client.send(msg); } catch (RemoteException failure) { binderDied(); }
        }
        void certificate(String url, java.security.cert.X509Certificate leaf) {
            if (leaf == null) return;
            try {
                certificate(url,new byte[][] {leaf.getEncoded()});
            } catch (java.security.cert.CertificateEncodingException ignored) {}
        }
        void certificate(String url,byte[][] chain) {
            if (url == null || !url.startsWith("https://") || url.length() > 64000
                    || chain.length == 0 || chain.length > 12) return;
            Bundle data = new Bundle();
            data.putString("value",url);
            data.putInt("count",chain.length);
            int size = 0;
            for (int i = 0; i < chain.length; i++) {
                size += chain[i].length;
                if (chain[i].length == 0 || size > 65536) return;
                data.putByteArray("der" + i,chain[i]);
            }
            emit("certificate",data);
        }
        void event(String event, String value) {
            if (value == null || value.length() > 64000) return;
            if ("finish".equals(event) || "scroll".equals(event)) snapshot();
            Bundle b = new Bundle();
            b.putString("value", value);
            emit(event,b);
        }
        void result(int current, int total) {
            Bundle b = new Bundle();
            b.putInt("current",current);
            b.putInt("total",total);
            emit("find",b);
        }
    }

    static boolean web(String url) {
        if (url == null || url.length() > 64000) return false;
        Uri u = Uri.parse(url);
        return ("https".equals(u.getScheme()) || "http".equals(u.getScheme()))
                && u.getHost() != null && u.getUserInfo() == null;
    }
}
